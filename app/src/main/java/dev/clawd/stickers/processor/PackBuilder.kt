package dev.clawd.stickers.processor

import android.graphics.BitmapFactory
import dev.clawd.stickers.model.PackIndex
import dev.clawd.stickers.model.ProcessingProgress
import dev.clawd.stickers.model.StickerEntry
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.model.StickerSource
import dev.clawd.stickers.source.OfficialSourceDownloader
import org.json.JSONArray
import java.io.File
import java.util.Locale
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

        val arr = JSONArray(manifestFile.readText(Charsets.UTF_8))
        data class RawItem(
            val slug: String,
            val enName: String,
            val themeId: String,
            val themeEn: String,
            val themeZh: String,
            val file: File
        )

        val themeOrder = ArrayList<String>()
        val byTheme = LinkedHashMap<String, MutableList<RawItem>>()

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val theme = obj.getJSONObject("theme")
            val themeId = theme.getString("id")
            val relFile = obj.getString("file")
            val file = File(sourceDir, relFile)
            if (!file.exists()) continue

            if (!byTheme.containsKey(themeId)) {
                themeOrder.add(themeId)
                byTheme[themeId] = ArrayList()
            }
            byTheme.getValue(themeId).add(
                RawItem(
                    slug = obj.getString("slug"),
                    enName = obj.getJSONObject("name").optString("en", obj.getString("slug")),
                    themeId = themeId,
                    themeEn = theme.getString("en"),
                    themeZh = theme.getString("zh"),
                    file = file
                )
            )
        }

        val totalStickers = byTheme.values.sumOf { it.size }
        var processed = 0
        var packSeq = startPackSeq
        val packs = ArrayList<StickerPack>()

        for (themeId in themeOrder) {
            val items = byTheme.getValue(themeId)
            val numParts = ceil(items.size.toDouble() / MAX_STICKERS_PER_PACK).toInt()
            val baseSize = items.size / numParts
            val remainder = items.size % numParts
            val emoji = THEME_EMOJIS[themeId] ?: "😊"

            var offset = 0
            for (partIdx in 0 until numParts) {
                val chunkSize = baseSize + if (partIdx < remainder) 1 else 0
                val chunk = items.subList(offset, offset + chunkSize)
                offset += chunkSize
                val partNum = partIdx + 1

                val packId = if (numParts == 1) {
                    String.format(Locale.US, "clawd_%02d_%s", packSeq, safeSlug(themeId))
                } else {
                    String.format(Locale.US, "clawd_%02d_%s_%d", packSeq, safeSlug(themeId), partNum)
                }
                val title = if (numParts == 1) {
                    "Clawd - ${chunk[0].themeEn} (${chunk[0].themeZh})"
                } else {
                    "Clawd - ${chunk[0].themeEn} $partNum/$numParts (${chunk[0].themeZh})"
                }

                val packDir = File(packsDir, packId).apply { mkdirs() }
                val entries = ArrayList<StickerEntry>(chunk.size)
                var traySaved = false

                chunk.forEachIndexed { idx, item ->
                    processed++
                    onProgress(
                        ProcessingProgress(
                            stage = "Processing Clawd 400",
                            detail = "${item.enName} ($processed/$totalStickers)",
                            current = processed,
                            total = totalStickers
                        )
                    )
                    val frames = decodeAnyImage(item.file)
                    if (!traySaved) {
                        val best = frames.maxByOrNull { countOpaque(it) } ?: frames[0]
                        File(packDir, "tray.png").writeBytes(AnimatedWebpEncoder.createTrayIconPng(best))
                        traySaved = true
                    }
                    val webpName = String.format(Locale.US, "%02d_%s.webp", idx + 1, safeSlug(item.slug))
                    File(packDir, webpName).writeBytes(AnimatedWebpEncoder.encodeSticker(frames))
                    entries.add(
                        StickerEntry(
                            imageFile = webpName,
                            emoji = emoji,
                            accessibilityText = item.enName.take(255),
                            sourceFilePath = item.file.absolutePath
                        )
                    )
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

            val frames = decodeAnyImage(file)
            if (!traySaved) {
                val best = frames.maxByOrNull { countOpaque(it) } ?: frames[0]
                File(packDir, "tray.png").writeBytes(AnimatedWebpEncoder.createTrayIconPng(best))
                traySaved = true
            }
            val webpName = String.format(Locale.US, "%02d_%s.webp", idx + 1, safeSlug(slug))
            File(packDir, webpName).writeBytes(AnimatedWebpEncoder.encodeSticker(frames))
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
