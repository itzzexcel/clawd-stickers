package dev.clawd.stickers.processor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.clawd.stickers.model.PackIndex
import dev.clawd.stickers.model.ProcessingProgress
import dev.clawd.stickers.model.StickerEntry
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.model.StickerSource
import dev.clawd.stickers.nativecore.NativeCore
import dev.clawd.stickers.source.OfficialSourceDownloader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

class PackBuilder(private val filesDir: File) {

    private val rawDir = File(filesDir, "raw")
    val packsDir = File(filesDir, "packs")
    val indexFile = File(packsDir, "index.json")

    private val downloader = OfficialSourceDownloader(rawDir)

    companion object {
        private const val MAX_STICKERS_PER_PACK = 30
        private val THEME_EMOJIS = mapOf(
            "video" to "🎬",
            "summer" to "☀️",
            "emotions" to "😊",
            "life" to "🏠",
            "dev" to "💻",
            "sports" to "⚽",
            "costumes" to "🎭",
            "seasons" to "🎉"
        )
        val THEME_LABELS = mapOf(
            "video" to ("Video loops" to "视频重现"),
            "summer" to ("Summer" to "夏日篇"),
            "emotions" to ("Feelings" to "情绪"),
            "life" to ("Daily life" to "日常"),
            "dev" to ("Coding" to "编程"),
            "sports" to ("Sports" to "运动"),
            "costumes" to ("Costumes" to "角色扮演"),
            "seasons" to ("Seasons" to "节日季节")
        )

        data class ManifestEntry(
            val slug: String,
            val enName: String,
            val themeId: String,
            val themeEn: String,
            val themeZh: String,
            val relFile: String
        )

        /**
         * Parses both the flat GitHub main branch manifest schema:
         *   { "file": "gifs/001.gif", "slug": "...", "theme": "video", "en": "...", "zh": "..." }
         * and the nested release manifest schema:
         *   { "file": "...", "slug": "...", "theme": {"id": "video", "en": "...", "zh": "..."}, "name": {"en": "...", "zh": "..."} }
         */
        fun parseManifestJson(rawJson: String): List<ManifestEntry> {
            val arr = JSONArray(rawJson)
            val result = ArrayList<ManifestEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val slug = obj.getString("slug")
                val relFile = obj.getString("file")

                val rawTheme = obj.opt("theme")
                val themeId: String
                val themeEn: String
                val themeZh: String
                if (rawTheme is JSONObject) {
                    themeId = rawTheme.getString("id")
                    val fallback = THEME_LABELS[themeId]
                        ?: (themeId.replaceFirstChar { it.uppercase() } to themeId)
                    themeEn = rawTheme.optString("en", fallback.first)
                    themeZh = rawTheme.optString("zh", fallback.second)
                } else {
                    themeId = obj.optString("theme", "emotions")
                    val fallback = THEME_LABELS[themeId]
                        ?: (themeId.replaceFirstChar { it.uppercase() } to themeId)
                    themeEn = fallback.first
                    themeZh = fallback.second
                }

                val rawName = obj.opt("name")
                val enName = if (rawName is JSONObject) {
                    rawName.optString("en", slug)
                } else {
                    obj.optString("en", slug)
                }

                result.add(
                    ManifestEntry(
                        slug = slug,
                        enName = enName,
                        themeId = themeId,
                        themeEn = themeEn,
                        themeZh = themeZh,
                        relFile = relFile
                    )
                )
            }
            return result
        }
        private val CLAWDMOJI_INFO = mapOf(
            "clawd" to ("Clawd" to "🦀"),
            "clawd-bugcatcher" to ("Bug Claught" to "🦋"),
            "clawd-fine" to ("This is Clawd" to "🔥"),
            "clawd-mariachi" to ("Mariachlawd" to "🪇"),
            "clawd-rain" to ("London Clawd" to "🌧️"),
            "clawd-robinhood" to ("Clawdin Hood" to "🏹"),
            "clawd-surf" to ("Clawd Surfing" to "🏄"),
            "definitely-not-clawd" to ("Definitely Not Clawd" to "🥸")
        )

        fun encodeStickerFast(file: File): Pair<ByteArray, DecodedFrame> {
            // Prefer C++20 clawd-core (Google libwebp WebPAnimEncoder) on device
            if (NativeCore.isAvailable) {
                if (file.name.endsWith(".gif", ignoreCase = true)) {
                    val gifBytes = file.readBytes()
                    val webp = NativeCore.gifToAnimatedWebp(gifBytes)
                    val dims = IntArray(2)
                    val rgba = NativeCore.gifBestFrameRgba(gifBytes, dims)
                    if (webp != null && rgba != null && dims[0] > 0 && dims[1] > 0) {
                        val argb = rgbaBytesToArgb(rgba)
                        return webp to DecodedFrame(dims[0], dims[1], argb, 100)
                    }
                } else {
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) {
                        val rgba = bitmapToRgbaBytes(bmp)
                        val webp = NativeCore.rgbaToAnimatedWebp(rgba, bmp.width, bmp.height)
                        val argb = IntArray(bmp.width * bmp.height)
                        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val frame = DecodedFrame(bmp.width, bmp.height, argb, 500)
                        bmp.recycle()
                        if (webp != null) return webp to frame
                    }
                }
            }
            val frames = decodeAnyImage(file)
            val best = frames.maxByOrNull { countOpaqueStatic(it) } ?: frames[0]
            return AnimatedWebpEncoder.encodeSticker(frames) to best
        }

        fun encodeTgsFast(file: File): ByteArray {
            if (NativeCore.isAvailable) {
                if (file.name.endsWith(".gif", ignoreCase = true)) {
                    NativeCore.gifToTgs(file.readBytes())?.let { return it }
                } else {
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) {
                        val rgba = bitmapToRgbaBytes(bmp)
                        val tgs = NativeCore.rgbaToTgs(rgba, bmp.width, bmp.height)
                        bmp.recycle()
                        if (tgs != null) return tgs
                    }
                }
            }
            return TgsEncoder.encode(decodeAnyImage(file))
        }

        private fun bitmapToRgbaBytes(bmp: Bitmap): ByteArray {
            val argbBmp = if (bmp.config == Bitmap.Config.ARGB_8888) {
                bmp
            } else {
                bmp.copy(Bitmap.Config.ARGB_8888, false)
            }
            val buf = ByteBuffer.allocate(argbBmp.byteCount)
            argbBmp.copyPixelsToBuffer(buf)
            if (argbBmp !== bmp) argbBmp.recycle()
            return buf.array()
        }

        private fun rgbaBytesToArgb(rgba: ByteArray): IntArray {
            val n = rgba.size / 4
            val out = IntArray(n)
            for (i in 0 until n) {
                val r = rgba[i * 4].toInt() and 0xFF
                val g = rgba[i * 4 + 1].toInt() and 0xFF
                val b = rgba[i * 4 + 2].toInt() and 0xFF
                val a = rgba[i * 4 + 3].toInt() and 0xFF
                out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            return out
        }

        private fun countOpaqueStatic(frame: DecodedFrame): Int {
            var count = 0
            val px = frame.pixels
            for (i in px.indices) {
                if ((px[i] ushr 24) and 0xFF > 0) count++
            }
            return count
        }

        fun decodeAnyImage(file: File): List<DecodedFrame> {
            return if (file.name.endsWith(".gif", ignoreCase = true)) {
                GifDecoder.decodeFile(file)
            } else {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    ?: throw IllegalStateException("Failed to decode image ${file.name}")
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val frame = DecodedFrame(bmp.width, bmp.height, pixels, 500)
                bmp.recycle()
                listOf(frame)
            }
        }
    }

    fun loadIndex(): PackIndex? {
        if (!indexFile.exists()) return null
        return try {
            PackIndex.fromJsonString(indexFile.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    fun clearAll() {
        rawDir.deleteRecursively()
        packsDir.deleteRecursively()
    }

    fun downloadAndProcess(
        selectedSources: List<StickerSource>,
        onProgress: (ProcessingProgress) -> Unit
    ): PackIndex {
        require(selectedSources.isNotEmpty()) { "Select at least one source" }

        packsDir.mkdirs()
        val allPacks = ArrayList<StickerPack>()

        val sourceDirs = HashMap<StickerSource, File>()
        selectedSources.forEachIndexed { idx, source ->
            onProgress(
                ProcessingProgress(
                    stage = "Downloading",
                    detail = "Fetching ${source.displayName}…",
                    current = idx,
                    total = selectedSources.size
                )
            )
            val dir = downloader.downloadSource(source) { detail ->
                onProgress(ProcessingProgress("Downloading", detail, idx, selectedSources.size))
            }
            sourceDirs[source] = dir
        }

        // Remove stale pack dirs from previously generated runs
        packsDir.listFiles()?.forEach { child ->
            if (child.isDirectory) child.deleteRecursively()
        }

        var packSeq = 1
        if (sourceDirs.containsKey(StickerSource.CLAWD_400)) {
            val dir = sourceDirs.getValue(StickerSource.CLAWD_400)
            val built = buildClawd400Packs(dir, packSeq, onProgress)
            allPacks.addAll(built)
            packSeq += built.size
        }

        if (sourceDirs.containsKey(StickerSource.CLAWDMOJI)) {
            val dir = sourceDirs.getValue(StickerSource.CLAWDMOJI)
            val built = buildClawdMojiPack(dir, packSeq, onProgress)
            if (built != null) {
                allPacks.add(built)
            }
        }

        val index = PackIndex(
            generatedAtEpochMs = System.currentTimeMillis(),
            packs = allPacks
        )
        indexFile.writeText(index.toJsonString(), Charsets.UTF_8)
        onProgress(
            ProcessingProgress(
                stage = "Done",
                detail = "Ready: ${allPacks.size} packs · ${allPacks.sumOf { it.stickers.size }} stickers",
                current = 1,
                total = 1
            )
        )
        return index
    }

    private fun buildClawd400Packs(
        sourceDir: File,
        startPackSeq: Int,
        onProgress: (ProcessingProgress) -> Unit
    ): List<StickerPack> {
        val manifestFile = File(sourceDir, "manifest.json")
        require(manifestFile.exists()) { "manifest.json missing in Clawd 400 archive" }

        val parsed = parseManifestJson(manifestFile.readText(Charsets.UTF_8))
        data class RawItem(
            val entry: ManifestEntry,
            val file: File
        )

        val themeOrder = ArrayList<String>()
        val byTheme = LinkedHashMap<String, MutableList<RawItem>>()

        for (entry in parsed) {
            val file = File(sourceDir, entry.relFile)
            if (!file.exists()) continue

            if (!byTheme.containsKey(entry.themeId)) {
                themeOrder.add(entry.themeId)
                byTheme[entry.themeId] = ArrayList()
            }
            byTheme.getValue(entry.themeId).add(RawItem(entry, file))
        }

        val totalStickers = byTheme.values.sumOf { it.size }
        require(totalStickers > 0) {
            "No matching GIF files found from Clawd 400 manifest.json (${parsed.size} entries parsed)"
        }

        val processedCounter = AtomicInteger(0)
        val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val executor = Executors.newFixedThreadPool(workerCount)
        var packSeq = startPackSeq
        val packs = ArrayList<StickerPack>()

        try {
            for (themeId in themeOrder) {
                val items = byTheme.getValue(themeId)
                val numParts = ceil(items.size.toDouble() / MAX_STICKERS_PER_PACK).toInt()
                val baseSize = items.size / numParts
                val remainder = items.size % numParts
                val emoji = THEME_EMOJIS[themeId] ?: "😊"

                var offset = 0
                for (partIdx in 0 until numParts) {
                    val chunkSize = baseSize + if (partIdx < remainder) 1 else 0
                    val chunk = items.subList(offset, offset + chunkSize).toList()
                    offset += chunkSize
                    val partNum = partIdx + 1

                    val first = chunk[0].entry
                    val packId = if (numParts == 1) {
                        String.format(Locale.US, "clawd_%02d_%s", packSeq, safeSlug(themeId))
                    } else {
                        String.format(Locale.US, "clawd_%02d_%s_%d", packSeq, safeSlug(themeId), partNum)
                    }
                    val title = if (numParts == 1) {
                        "Clawd - ${first.themeEn} (${first.themeZh})"
                    } else {
                        "Clawd - ${first.themeEn} $partNum/$numParts (${first.themeZh})"
                    }

                    val packDir = File(packsDir, packId).apply { mkdirs() }
                    val futures = ArrayList<Future<Pair<StickerEntry, DecodedFrame?>>>(chunk.size)

                    chunk.forEachIndexed { idx, item ->
                        futures.add(executor.submit<Pair<StickerEntry, DecodedFrame?>> {
                            val (webpBytes, bestFrame) = encodeStickerFast(item.file)
                            val webpName = String.format(
                                Locale.US,
                                "%02d_%s.webp",
                                idx + 1,
                                safeSlug(item.entry.slug)
                            )
                            File(packDir, webpName).writeBytes(webpBytes)
                            val done = processedCounter.incrementAndGet()
                            onProgress(
                                ProcessingProgress(
                                    stage = "Processing Clawd 400",
                                    detail = "${item.entry.enName} ($done/$totalStickers)",
                                    current = done,
                                    total = totalStickers
                                )
                            )
                            StickerEntry(
                                imageFile = webpName,
                                emoji = emoji,
                                accessibilityText = item.entry.enName.take(255),
                                sourceFilePath = item.file.absolutePath
                            ) to (if (idx == 0) bestFrame else null)
                        })
                    }

                    val entries = ArrayList<StickerEntry>(chunk.size)
                    var trayFrame: DecodedFrame? = null
                    for (fut in futures) {
                        val (entry, maybeTray) = fut.get()
                        entries.add(entry)
                        if (maybeTray != null) trayFrame = maybeTray
                    }
                    if (trayFrame != null) {
                        File(packDir, "tray.png").writeBytes(AnimatedWebpEncoder.createTrayIconPng(trayFrame))
                    }

                    packs.add(
                        StickerPack(
                            identifier = packId,
                            name = title.take(128),
                            publisher = "Clawd 400 by 风花叶 — CC BY 4.0",
                            sourceId = StickerSource.CLAWD_400.id,
                            publisherWebsite = StickerSource.CLAWD_400.repoUrl,
                            licenseUrl = StickerSource.CLAWD_400.licenseUrl,
                            trayImageFile = "tray.png",
                            stickers = entries
                        )
                    )
                    packSeq++
                }
            }
        } finally {
            executor.shutdownNow()
        }
        return packs
    }

    private fun buildClawdMojiPack(
        sourceDir: File,
        packSeq: Int,
        onProgress: (ProcessingProgress) -> Unit
    ): StickerPack? {
        val images = sourceDir.walkTopDown()
            .filter {
                it.isFile && (it.name.endsWith(".png", ignoreCase = true) ||
                    it.name.endsWith(".gif", ignoreCase = true))
            }
            .sortedWith(compareBy({ !it.name.equals("clawd.png", ignoreCase = true) }, { it.name }))
            .toList()

        if (images.size < 3) return null

        val packId = String.format(Locale.US, "clawd_%02d_clawdmoji", packSeq)
        val packDir = File(packsDir, packId).apply { mkdirs() }
        val entries = ArrayList<StickerEntry>(images.size)
        var traySaved = false

        images.take(MAX_STICKERS_PER_PACK).forEachIndexed { idx, file ->
            val slug = file.nameWithoutExtension
            val (label, emoji) = CLAWDMOJI_INFO[slug]
                ?: (slug.replace('-', ' ').replaceFirstChar { it.uppercase() } to "🦀")

            onProgress(
                ProcessingProgress(
                    stage = "Processing ClawdMoji",
                    detail = "$label (${idx + 1}/${images.size})",
                    current = idx + 1,
                    total = images.size
                )
            )

            val (webpBytes, bestFrame) = encodeStickerFast(file)
            if (!traySaved) {
                File(packDir, "tray.png").writeBytes(AnimatedWebpEncoder.createTrayIconPng(bestFrame))
                traySaved = true
            }
            val webpName = String.format(Locale.US, "%02d_%s.webp", idx + 1, safeSlug(slug))
            File(packDir, webpName).writeBytes(webpBytes)
            entries.add(
                StickerEntry(
                    imageFile = webpName,
                    emoji = emoji,
                    accessibilityText = label.take(255),
                    sourceFilePath = file.absolutePath
                )
            )
        }

        return StickerPack(
            identifier = packId,
            name = "ClawdMoji",
            publisher = "afspies/ClawdMoji — MIT",
            sourceId = StickerSource.CLAWDMOJI.id,
            publisherWebsite = StickerSource.CLAWDMOJI.repoUrl,
            licenseUrl = StickerSource.CLAWDMOJI.licenseUrl,
            trayImageFile = "tray.png",
            stickers = entries
        )
    }

    private fun countOpaque(frame: DecodedFrame): Int {
        var count = 0
        val px = frame.pixels
        for (i in px.indices) {
            if ((px[i] ushr 24) and 0xFF > 0) count++
        }
        return count
    }

    private fun safeSlug(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
}
