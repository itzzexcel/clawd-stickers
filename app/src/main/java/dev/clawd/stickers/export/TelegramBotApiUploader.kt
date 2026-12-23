package dev.clawd.stickers.export

import dev.clawd.stickers.model.StickerEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Locale

/**
 * Direct Telegram Bot API 7.2+ sticker uploader.
 *
 * Uploads animated (.tgs) stickers strictly 1-by-1 sequentially with automatic HTTP 429
 * `retry_after` handling, bypassing the client-side `messages.uploadMedia` parallel burst
 * flood bug present in Telegram / Nekogram for Android.
 */
object TelegramBotApiUploader {

    const val MAX_INITIAL_STICKERS = 50
    private const val API_BASE = "https://api.telegram.org/bot"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val INTER_STICKER_DELAY_MS = 1_200L
    private const val MAX_RATE_LIMIT_RETRIES = 4
    private val rng = SecureRandom()

    data class MultipartFile(
        val fieldName: String,
        val fileName: String,
        val mimeType: String,
        val bytes: ByteArray
    )

    data class BotInfo(
        val id: Long,
        val username: String,
        val firstName: String
    )

    data class DetectedBotSession(
        val bot: BotInfo,
        val detectedUserId: Long?,
        val detectedUserLabel: String?
    )

    data class UploadResult(
        val shortName: String,
        val shareUrl: String,
        val uploadedCount: Int
    )

    data class BotApiError(
        val errorCode: Int,
        val description: String,
        val retryAfterSeconds: Int?
    )

    private data class RawResponse(
        val httpCode: Int,
        val body: String
    )

    /**
     * Builds a valid Telegram sticker set short name ending in `_by_<botUsername>`,
     * containing only `[a-z0-9_]`, starting with a letter, no consecutive underscores,
     * and strictly <= 64 characters.
     */
    fun buildShortName(prefix: String, botUsername: String, suffix: String): String {
        val cleanBot = botUsername.trim().removePrefix("@").lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        val cleanSuffix = suffix.trim().lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .ifBlank { "1" }
        val tail = "_${cleanSuffix}_by_${cleanBot}"
        val maxPrefixLen = (64 - tail.length).coerceAtLeast(1)

        var cleanPrefix = prefix.trim().lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        if (cleanPrefix.isEmpty()) cleanPrefix = "clawd"
        if (!cleanPrefix[0].isLetter()) {
            cleanPrefix = "c_$cleanPrefix"
        }
        if (cleanPrefix.length > maxPrefixLen) {
            cleanPrefix = cleanPrefix.take(maxPrefixLen).trimEnd('_')
        }
        if (cleanPrefix.isEmpty()) cleanPrefix = "c"

        val combined = "$cleanPrefix$tail"
            .replace(Regex("_+"), "_")
        return if (combined.length <= 64) combined else combined.take(64)
    }

    /**
     * Builds a Bot API 7.2+ `InputSticker` JSON object referencing a multipart attachment.
     */
    fun buildInputStickerJson(
        attachKey: String,
        emoji: String,
        format: String = "animated"
    ): JSONObject {
        val safeEmoji = emoji.trim().ifBlank { "🦀" }
        return JSONObject().apply {
            put("sticker", "attach://$attachKey")
            put("format", format)
            put("emoji_list", JSONArray().put(safeEmoji))
        }
    }

    /**
     * Parses a Telegram Bot API error response, extracting `error_code`, `description`,
     * and optional `parameters.retry_after`.
     */
    fun parseApiError(httpCode: Int, rawBody: String): BotApiError {
        return try {
            val obj = JSONObject(rawBody)
            val code = obj.optInt("error_code", httpCode)
            val desc = obj.optString("description", "HTTP $httpCode")
            val retryAfter = obj.optJSONObject("parameters")?.let { params ->
                if (params.has("retry_after")) params.optInt("retry_after") else null
            }
            BotApiError(errorCode = code, description = desc, retryAfterSeconds = retryAfter)
        } catch (_: Exception) {
            BotApiError(
                errorCode = httpCode,
                description = rawBody.take(200).ifBlank { "HTTP $httpCode" },
                retryAfterSeconds = null
            )
        }
    }

    /**
     * Finds the most recent non-bot Telegram user in a `getUpdates` JSON response.
     */
    fun extractLatestUserFromUpdates(rawJson: String): Pair<Long, String>? {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return null
        }
        if (!obj.optBoolean("ok", false)) return null
        val arr = obj.optJSONArray("result") ?: return null
        for (i in arr.length() - 1 downTo 0) {
            val upd = arr.optJSONObject(i) ?: continue
            val from = upd.optJSONObject("message")?.optJSONObject("from")
                ?: upd.optJSONObject("edited_message")?.optJSONObject("from")
                ?: upd.optJSONObject("callback_query")?.optJSONObject("from")
                ?: upd.optJSONObject("my_chat_member")?.optJSONObject("from")
                ?: continue
            if (from.optBoolean("is_bot", false)) continue
            val id = from.optLong("id", 0L)
            if (id <= 0L) continue
            val username = from.optString("username", "").trim()
            val firstName = from.optString("first_name", "").trim()
            val label = when {
                username.isNotEmpty() -> "@$username"
                firstName.isNotEmpty() -> firstName
                else -> id.toString()
            }
            return id to label
        }
        return null
    }

    /**
     * Builds an RFC 7578 `multipart/form-data` payload with text fields and one binary file part.
     */
    fun buildMultipartBody(
        boundary: String,
        fields: Map<String, String>,
        fileFieldName: String,
        fileName: String,
        fileMimeType: String,
        fileBytes: ByteArray
    ): ByteArray = buildMultipartBody(
        boundary = boundary,
        fields = fields,
        files = listOf(MultipartFile(fileFieldName, fileName, fileMimeType, fileBytes))
    )

    /**
     * Builds an RFC 7578 `multipart/form-data` payload with text fields and multiple binary file parts.
     */
    fun buildMultipartBody(
        boundary: String,
        fields: Map<String, String>,
        files: List<MultipartFile>
    ): ByteArray {
        val totalFileBytes = files.sumOf { it.bytes.size }
        val out = ByteArrayOutputStream(totalFileBytes + 1024 + files.size * 160)
        val crlf = "\r\n"
        for ((k, v) in fields) {
            out.write("--$boundary$crlf".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$k\"$crlf$crlf".toByteArray(Charsets.UTF_8))
            out.write(v.toByteArray(Charsets.UTF_8))
            out.write(crlf.toByteArray(Charsets.UTF_8))
        }
        for (file in files) {
            out.write("--$boundary$crlf".toByteArray(Charsets.UTF_8))
            out.write(
                "Content-Disposition: form-data; name=\"${file.fieldName}\"; filename=\"${file.fileName}\"$crlf"
                    .toByteArray(Charsets.UTF_8)
            )
            out.write("Content-Type: ${file.mimeType}$crlf$crlf".toByteArray(Charsets.UTF_8))
            out.write(file.bytes)
            out.write(crlf.toByteArray(Charsets.UTF_8))
        }
        out.write("--$boundary--$crlf".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    /**
     * Validates the Bot API token with `getMe` and attempts to detect the user's numeric ID
     * from recent `getUpdates` messages (non-fatal if `getUpdates` fails or is empty).
     */
    suspend fun validateTokenAndDetectUser(rawToken: String): DetectedBotSession =
        withContext(Dispatchers.IO) {
            val token = rawToken.trim()
            require(token.isNotEmpty()) { "Enter your bot token from @BotFather." }

            val meResp = httpGet("${API_BASE}$token/getMe")
            val meJson = try {
                JSONObject(meResp.body)
            } catch (_: Exception) {
                throw IllegalStateException("Unexpected response from Telegram (HTTP ${meResp.httpCode}).")
            }
            if (!meJson.optBoolean("ok", false)) {
                val err = parseApiError(meResp.httpCode, meResp.body)
                throw IllegalStateException("Invalid bot token: ${err.description}")
            }
            val result = meJson.getJSONObject("result")
            val bot = BotInfo(
                id = result.getLong("id"),
                username = result.getString("username"),
                firstName = result.optString("first_name", result.getString("username"))
            )

            val detected = try {
                val updResp = httpGet("${API_BASE}$token/getUpdates?limit=25")
                extractLatestUserFromUpdates(updResp.body)
            } catch (_: Exception) {
                null
            }

            DetectedBotSession(
                bot = bot,
                detectedUserId = detected?.first,
                detectedUserLabel = detected?.second
            )
        }

    /**
     * Creates a new animated sticker set packing up to [MAX_INITIAL_STICKERS] (50) `.tgs` files
     * into a single `createNewStickerSet` HTTP request (avoiding `addStickerToSet` flood waits),
     * then appends any remaining stickers sequentially with HTTP 429 `retry_after` handling.
     */
    suspend fun uploadAnimatedBatch(
        token: String,
        botUsername: String,
        userId: Long,
        packTitle: String,
        batchSlug: String,
        tgsItems: List<Pair<File, StickerEntry>>,
        onProgress: (done: Int, total: Int, status: String) -> Unit,
        isCancelled: () -> Boolean,
        onPackCreated: ((shortName: String, shareUrl: String) -> Unit)? = null
    ): UploadResult = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        require(cleanToken.isNotEmpty()) { "Bot token is required." }
        require(userId > 0L) { "A valid Telegram User ID is required." }
        require(tgsItems.isNotEmpty()) { "Sticker batch is empty." }

        val safeTitle = packTitle.trim().take(64).ifBlank { "Clawd Stickers" }
        val total = tgsItems.size

        // 1. Pack up to 50 stickers into one createNewStickerSet request (retry once on name collision)
        val initialCount = minOf(tgsItems.size, MAX_INITIAL_STICKERS)
        val stickersArr = JSONArray()
        val initialFiles = ArrayList<MultipartFile>(initialCount)
        for (i in 0 until initialCount) {
            val (tgsFile, entry) = tgsItems[i]
            val key = "s$i"
            stickersArr.put(buildInputStickerJson(key, entry.emoji, "animated"))
            initialFiles.add(
                MultipartFile(
                    fieldName = key,
                    fileName = "$key.tgs",
                    mimeType = "application/x-tgsticker",
                    bytes = tgsFile.readBytes()
                )
            )
        }
        val stickersJson = stickersArr.toString()

        var shortName = buildShortName("clawd_$batchSlug", botUsername, randomHex4())
        var created = false
        for (attempt in 0..1) {
            if (isCancelled()) throw CancellationException("Upload cancelled")
            onProgress(0, total, "Uploading $initialCount/$total stickers in 1 request…")
            val fields = linkedMapOf(
                "user_id" to userId.toString(),
                "name" to shortName,
                "title" to safeTitle,
                "sticker_type" to "regular",
                "stickers" to stickersJson
            )
            val resp = callMultipartWithRetry(
                url = "${API_BASE}$cleanToken/createNewStickerSet",
                fields = fields,
                files = initialFiles,
                doneCount = 0,
                total = total,
                onProgress = onProgress,
                isCancelled = isCancelled
            )
            val json = try {
                JSONObject(resp.body)
            } catch (_: Exception) {
                throw IllegalStateException("Unexpected Telegram response (HTTP ${resp.httpCode}).")
            }
            if (json.optBoolean("ok", false)) {
                created = true
                break
            }
            val err = parseApiError(resp.httpCode, resp.body)
            val descLower = err.description.lowercase(Locale.US)
            if (attempt == 0 && (descLower.contains("occupied") || descLower.contains("stickerset_invalid"))) {
                shortName = buildShortName("clawd_$batchSlug", botUsername, randomHex4())
                continue
            }
            throw translateBotError(err, botUsername)
        }
        if (!created) {
            throw IllegalStateException("Failed to create sticker pack.")
        }

        val shareUrl = "https://t.me/addstickers/$shortName"
        onPackCreated?.invoke(shortName, shareUrl)

        var uploaded = initialCount
        onProgress(uploaded, total, "Uploaded $uploaded/$total")

        // 2. Append any remaining stickers (>50) sequentially one by one
        for (i in initialCount until tgsItems.size) {
            if (isCancelled()) throw CancellationException("Upload cancelled")
            delay(INTER_STICKER_DELAY_MS)
            if (isCancelled()) throw CancellationException("Upload cancelled")

            val (tgsFile, entry) = tgsItems[i]
            val bytes = tgsFile.readBytes()
            onProgress(uploaded, total, "Uploading ${i + 1}/$total…")
            val fields = linkedMapOf(
                "user_id" to userId.toString(),
                "name" to shortName,
                "sticker" to buildInputStickerJson("s0", entry.emoji, "animated").toString()
            )
            val resp = callMultipartWithRetry(
                url = "${API_BASE}$cleanToken/addStickerToSet",
                fields = fields,
                files = listOf(MultipartFile("s0", "sticker.tgs", "application/x-tgsticker", bytes)),
                doneCount = uploaded,
                total = total,
                onProgress = onProgress,
                isCancelled = isCancelled
            )
            val json = try {
                JSONObject(resp.body)
            } catch (_: Exception) {
                throw IllegalStateException("Unexpected Telegram response (HTTP ${resp.httpCode}).")
            }
            if (!json.optBoolean("ok", false)) {
                val err = parseApiError(resp.httpCode, resp.body)
                if (err.description.contains("STICKERS_TOO_MUCH", ignoreCase = true)) {
                    break
                }
                throw translateBotError(err, botUsername)
            }
            uploaded++
            onProgress(uploaded, total, "Uploaded $uploaded/$total")
        }

        UploadResult(
            shortName = shortName,
            shareUrl = shareUrl,
            uploadedCount = uploaded
        )
    }

    private suspend fun callMultipartWithRetry(
        url: String,
        fields: Map<String, String>,
        files: List<MultipartFile>,
        doneCount: Int,
        total: Int,
        onProgress: (done: Int, total: Int, status: String) -> Unit,
        isCancelled: () -> Boolean
    ): RawResponse {
        var attempt = 0
        while (true) {
            if (isCancelled()) throw CancellationException("Upload cancelled")
            val boundary = "----ClawdBoundary${System.nanoTime()}"
            val body = buildMultipartBody(
                boundary = boundary,
                fields = fields,
                files = files
            )
            val resp = httpPostMultipart(url, boundary, body)
            if (resp.httpCode != 429 || attempt >= MAX_RATE_LIMIT_RETRIES) {
                return resp
            }
            val err = parseApiError(resp.httpCode, resp.body)
            val waitSeconds = (err.retryAfterSeconds ?: 5).coerceAtLeast(1) + 1
            for (remaining in waitSeconds downTo 1) {
                if (isCancelled()) throw CancellationException("Upload cancelled")
                onProgress(doneCount, total, "Rate limit · retrying in ${remaining}s…")
                delay(1_000L)
            }
            attempt++
        }
    }

    private fun translateBotError(err: BotApiError, botUsername: String): IllegalStateException {
        val lower = err.description.lowercase(Locale.US)
        if (lower.contains("user_id_invalid") ||
            lower.contains("peer_id_invalid") ||
            lower.contains("bot can't")
        ) {
            return IllegalStateException(
                "Telegram couldn't reach your user ID. Open @$botUsername in Telegram/Nekogram, tap /start, and retry."
            )
        }
        return IllegalStateException("Telegram API error (${err.errorCode}): ${err.description}")
    }

    private fun httpGet(urlStr: String): RawResponse {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = 20_000
            useCaches = false
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            RawResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPostMultipart(urlStr: String, boundary: String, body: ByteArray): RawResponse {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setFixedLengthStreamingMode(body.size)
        }
        return try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            RawResponse(code, respBody)
        } finally {
            conn.disconnect()
        }
    }

    private fun randomHex4(): String = String.format(Locale.US, "%04x", rng.nextInt(0x10000))
}
