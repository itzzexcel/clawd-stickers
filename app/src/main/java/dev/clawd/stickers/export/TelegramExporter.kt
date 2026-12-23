package dev.clawd.stickers.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import dev.clawd.stickers.model.StickerEntry
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.processor.PackBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Generates Telegram-compatible animated vector Lottie `.tgs` stickers on-device (C++20 + zlib):
 * - Bot API 7.2+ single-request `createNewStickerSet` uploads (up to 50 per pack, eliminating
 *   `addStickerToSet` flood waits).
 * - Small direct intents (<= 8 per send to avoid Telegram/Nekogram's `uploadMedia` burst bug).
 */
object TelegramExporter {

    const val MAX_BOT_API_STICKERS_PER_PACK = 50
    const val SAFE_NATIVE_ANIMATED_PER_PACK = 8
    const val MAX_ANIMATED_STICKERS_PER_PACK = 50

    data class OfficialTelegramPack(
        val id: String,
        val title: String,
        val subtitle: String,
        val count: Int,
        val url: String
    )

    val OFFICIAL_TELEGRAM_PACKS: List<OfficialTelegramPack> = listOf(
        OfficialTelegramPack(
            id = "official_tg_1",
            title = "Clawd 400 · 1/4",
            subtitle = "120 animated · Video loops, Summer, Feelings",
            count = 120,
            url = "https://t.me/addstickers/clawd_400_1_by_Clawd_stickers_exc_bot"
        ),
        OfficialTelegramPack(
            id = "official_tg_2",
            title = "Clawd 400 · 2/4",
            subtitle = "120 animated · Daily life, Coding, Sports",
            count = 120,
            url = "https://t.me/addstickers/clawd_400_2_by_Clawd_stickers_exc_bot"
        ),
        OfficialTelegramPack(
            id = "official_tg_3",
            title = "Clawd 400 · 3/4",
            subtitle = "120 animated · Sports, Costumes, Seasons",
            count = 120,
            url = "https://t.me/addstickers/clawd_400_3_by_Clawd_stickers_exc_bot"
        ),
        OfficialTelegramPack(
            id = "official_tg_4",
            title = "Clawd 400 · 4/4 + ClawdMoji",
            subtitle = "48 animated · Seasons & ClawdMoji",
            count = 48,
            url = "https://t.me/addstickers/clawd_400_4_by_Clawd_stickers_exc_bot"
        )
    )

    private const val ACTION_CREATE_PACK = "org.telegram.messenger.CREATE_STICKER_PACK"
    private const val EXTRA_EMOJIS = "STICKER_EMOJIS"
    private const val EXTRA_IMPORTER = "IMPORTER"
    private const val MIME_TGS = "application/x-tgsticker"

    data class TelegramBatchItem(
        val packId: String,
        val sticker: StickerEntry
    )

    data class TelegramBatch(
        val id: String,
        val title: String,
        val subtitle: String,
        val stickers: List<StickerEntry>,
        val items: List<TelegramBatchItem> = emptyList()
    )

    /**
     * Merges all stickers from [packs] sequentially into batches of up to [maxPerPack].
     */
    fun buildBatches(
        packs: List<StickerPack>,
        maxPerPack: Int = MAX_BOT_API_STICKERS_PER_PACK,
        idPrefix: String = "tg_batch",
        titlePrefix: String = "Telegram Pack"
    ): List<TelegramBatch> {
        require(maxPerPack > 0) { "maxPerPack must be positive" }
        val flat = ArrayList<Pair<String, TelegramBatchItem>>()
        for (p in packs) {
            val cleanTheme = p.name
                .removePrefix("Clawd - ")
                .replace(Regex("""\s*\d+/\d+"""), "")
                .replace(Regex("""\s*\([^)]*\)"""), "")
                .trim()
                .ifBlank { p.name }
            for (s in p.stickers) {
                flat.add(cleanTheme to TelegramBatchItem(p.identifier, s))
            }
        }
        if (flat.isEmpty()) return emptyList()

        val chunks = flat.chunked(maxPerPack)
        return chunks.mapIndexed { idx, chunk ->
            val labels = chunk.map { it.first }.distinct()
            val labelSummary = if (labels.size <= 3) {
                labels.joinToString(", ")
            } else {
                labels.take(3).joinToString(", ") + " +${labels.size - 3}"
            }
            val batchItems = chunk.map { it.second }
            TelegramBatch(
                id = String.format(Locale.US, "%s_%02d", idPrefix, idx + 1),
                title = "$titlePrefix ${idx + 1}/${chunks.size}",
                subtitle = "${chunk.size} stickers · $labelSummary",
                stickers = batchItems.map { it.sticker },
                items = batchItems
            )
        }
    }

    /**
     * Splits a single pack into safe native `.tgs` chunks (<= 8 stickers each) to avoid
     * Telegram / Nekogram's `messages.uploadMedia` parallel burst limit.
     */
    fun buildSinglePackChunks(
        pack: StickerPack,
        maxPerPack: Int = SAFE_NATIVE_ANIMATED_PER_PACK
    ): List<TelegramBatch> {
        require(maxPerPack > 0) { "maxPerPack must be positive" }
        val chunks = pack.stickers.chunked(maxPerPack)
        return chunks.mapIndexed { idx, chunk ->
            val items = chunk.map { TelegramBatchItem(pack.identifier, it) }
            TelegramBatch(
                id = "${pack.identifier}_small_${String.format(Locale.US, "%02d", idx + 1)}",
                title = "Part ${idx + 1}/${chunks.size}",
                subtitle = "${chunk.size} animated stickers",
                stickers = chunk,
                items = items
            )
        }
    }

    /**
     * Ensures vector `.tgs` files exist in a shared cache directory (`cache/telegram/tgs_shared`)
     * so Bot API and Direct modes reuse the exact same C++20 encoded files.
     */
    suspend fun ensureTgsFiles(
        context: Context,
        items: List<TelegramBatchItem>,
        onStatus: (String) -> Unit
    ): List<Pair<File, StickerEntry>> = withContext(Dispatchers.Default) {
        val outDir = File(context.cacheDir, "telegram/tgs_shared").apply { mkdirs() }
        val total = items.size
        var done = 0
        items.mapIndexed { idx, item ->
            async {
                val stem = safeStem(item.sticker.imageFile)
                val tgsName = "${safeStem(item.packId)}_${stem}.tgs"
                val tgsFile = File(outDir, tgsName)
                if (!tgsFile.exists() || tgsFile.length() == 0L) {
                    val srcFile = File(item.sticker.sourceFilePath)
                    require(srcFile.exists()) {
                        "Source file missing for ${item.sticker.imageFile}. Re-download the pack first."
                    }
                    val tgsBytes = PackBuilder.encodeTgsFast(srcFile)
                    tgsFile.writeBytes(tgsBytes)
                }
                val n = synchronized(outDir) { ++done }
                onStatus("Building Telegram .tgs ($n/$total)…")
                idx to (tgsFile to item.sticker)
            }
        }.awaitAll().sortedBy { it.first }.map { it.second }
    }

    suspend fun exportPack(
        context: Context,
        pack: StickerPack,
        onStatus: (String) -> Unit
    ): Intent {
        val items = pack.stickers.map { TelegramBatchItem(pack.identifier, it) }
        return exportTgsItems(context, items, onStatus)
    }

    suspend fun exportBatch(
        context: Context,
        batch: TelegramBatch,
        onStatus: (String) -> Unit
    ): Intent {
        val items = batch.items.ifEmpty {
            batch.stickers.map { TelegramBatchItem(batch.id, it) }
        }
        return exportTgsItems(context, items, onStatus)
    }

    suspend fun exportStickers(
        context: Context,
        batchId: String,
        stickers: List<StickerEntry>,
        onStatus: (String) -> Unit
    ): Intent {
        val items = stickers.map { TelegramBatchItem(batchId, it) }
        return exportTgsItems(context, items, onStatus)
    }

    private suspend fun exportTgsItems(
        context: Context,
        items: List<TelegramBatchItem>,
        onStatus: (String) -> Unit
    ): Intent {
        val pairs = ensureTgsFiles(context, items, onStatus)
        return buildCreatePackIntent(
            context = context,
            files = pairs.map { it.first },
            emojis = pairs.map { it.second.emoji },
            mimeType = MIME_TGS
        )
    }

    private fun buildCreatePackIntent(
        context: Context,
        files: List<File>,
        emojis: List<String>,
        mimeType: String
    ): Intent {
        val fileAuthority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(files.size)
        val emojiList = ArrayList<String>(emojis.size)
        for (i in files.indices) {
            uris.add(FileProvider.getUriForFile(context, fileAuthority, files[i]))
            emojiList.add(emojis.getOrNull(i)?.ifBlank { "🦀" } ?: "🦀")
        }

        val intent = Intent(ACTION_CREATE_PACK).apply {
            type = mimeType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putStringArrayListExtra(EXTRA_EMOJIS, emojiList)
            putExtra(EXTRA_IMPORTER, context.packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.isNotEmpty()) {
                val clip = ClipData.newUri(context.contentResolver, "Stickers", uris[0])
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                clipData = clip
            }
        }

        val handlers = context.packageManager.queryIntentActivities(
            intent,
            PackageManager.MATCH_DEFAULT_ONLY
        )
        for (info in handlers) {
            val targetPkg = info.activityInfo.packageName
            for (uri in uris) {
                context.grantUriPermission(targetPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return intent
    }

    private fun safeStem(raw: String): String =
        raw.substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .trim('_')
            .ifBlank { "sticker" }
}
