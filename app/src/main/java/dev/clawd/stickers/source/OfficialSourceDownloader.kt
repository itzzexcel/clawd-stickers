package dev.clawd.stickers.source

import dev.clawd.stickers.model.StickerSource
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class OfficialSourceDownloader(private val rawRootDir: File) {

    companion object {
        private const val USER_AGENT = "clawd-stickers-android/1.0"
        private const val CLAWD_400_ZIP_URL =
            "https://github.com/khiqwq/clawd-400/archive/refs/heads/main.zip"
        private const val CLAWDMOJI_LATEST_API_URL =
            "https://api.github.com/repos/afspies/ClawdMoji/releases/latest"
        private const val CLAWDMOJI_FALLBACK_ZIP_URL =
            "https://github.com/afspies/ClawdMoji/releases/download/v1.0.0/clawdmoji-pack.zip"
        private const val MAX_REDIRECTS = 6
    }

    fun sourceDir(source: StickerSource): File = File(rawRootDir, source.id)

    fun downloadSource(
        source: StickerSource,
        onStatus: (String) -> Unit
    ): File {
        val targetDir = sourceDir(source)
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()

        val zipUrl = when (source) {
            StickerSource.CLAWD_400 -> CLAWD_400_ZIP_URL
            StickerSource.CLAWDMOJI -> resolveClawdMojiZipUrl(onStatus)
        }

        val tempZip = File(rawRootDir, "${source.id}.tmp.zip")
        try {
            onStatus("Downloading ${source.displayName}…")
            downloadWithRedirects(zipUrl, tempZip) { downloadedBytes, totalBytes ->
                val kb = downloadedBytes / 1024
                if (totalBytes > 0) {
                    val pct = (downloadedBytes * 100L / totalBytes).coerceIn(0L, 100L)
                    onStatus("Downloading ${source.displayName} ($pct%, ${kb} KB)…")
                } else {
                    onStatus("Downloading ${source.displayName} (${kb} KB)…")
                }
            }

            onStatus("Extracting ${source.displayName}…")
            extractFilteredZip(tempZip, targetDir, source)
        } finally {
            if (tempZip.exists()) {
                tempZip.delete()
            }
        }
        return targetDir
    }

    private fun resolveClawdMojiZipUrl(onStatus: (String) -> Unit): String {
        onStatus("Checking latest ClawdMoji release…")
        return try {
            val jsonText = fetchTextWithRedirects(CLAWDMOJI_LATEST_API_URL)
            val root = JSONObject(jsonText)
            val assets = root.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    if (name.endsWith(".zip", ignoreCase = true)) {
                        val url = asset.optString("browser_download_url", "")
                        if (url.isNotEmpty()) return url
                    }
                }
            }
            CLAWDMOJI_FALLBACK_ZIP_URL
        } catch (_: Exception) {
            CLAWDMOJI_FALLBACK_ZIP_URL
        }
    }

    private fun fetchTextWithRedirects(startUrl: String): String {
        val conn = openFollowingRedirects(startUrl)
        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadWithRedirects(
        startUrl: String,
        dest: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val conn = openFollowingRedirects(startUrl)
        try {
            val total = conn.contentLengthLong
            var readTotal = 0L
            var lastReportedKb = -1L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        readTotal += n
                        val kb = readTotal / (64 * 1024)
                        if (kb != lastReportedKb) {
                            lastReportedKb = kb
                            onProgress(readTotal, total)
                        }
                    }
                }
            }
            onProgress(readTotal, total)
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect ($code) without Location header for $currentUrl")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                val msg = "HTTP $code downloading $currentUrl"
                conn.disconnect()
                throw IOException(msg)
            }
        }
        throw IOException("Too many redirects downloading $startUrl")
    }

    private fun extractFilteredZip(zipFile: File, targetDir: File, source: StickerSource) {
        val canonicalRoot = targetDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }

                // Strip single top-level GitHub archive folder for Clawd 400
                val rawName = entry.name.replace('\\', '/')
                val relPath = when (source) {
                    StickerSource.CLAWD_400 -> {
                        val slash = rawName.indexOf('/')
                        if (slash >= 0) rawName.substring(slash + 1) else rawName
                    }
                    StickerSource.CLAWDMOJI -> rawName
                }

                val keep = when (source) {
                    StickerSource.CLAWD_400 ->
                        relPath == "manifest.json" ||
                            relPath == "LICENSE.txt" ||
                            relPath.endsWith(".gif", ignoreCase = true)
                    StickerSource.CLAWDMOJI ->
                        relPath.endsWith(".gif", ignoreCase = true) ||
                            relPath.endsWith(".png", ignoreCase = true) ||
                            relPath.endsWith("README.txt", ignoreCase = true)
                }
                if (!keep || relPath.isBlank()) {
                    zis.closeEntry()
                    continue
                }

                val outFile = File(targetDir, relPath)
                if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                    zis.closeEntry()
                    throw SecurityException("Blocked zip entry outside target directory: ${entry.name}")
                }
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }
}
