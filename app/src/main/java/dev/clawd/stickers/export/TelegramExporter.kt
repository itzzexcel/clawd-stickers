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
 * Generates Telegram-compatible vector Lottie animated .tgs stickers on-device (C++20 + zlib)
 * and launches Telegram's official CREATE_STICKER_PACK importer intent.
 *
 * Telegram limits animated (.tgs) and video (.webm) sticker packs to 50 stickers each
 * (200 is for Custom Emoji sets; 120 is for static sticker sets).
 */
object TelegramExporter {

    const val MAX_ANIMATED_STICKERS_PER_PACK = 50
    private const val ACTION_CREATE_PACK = "org.telegram.messenger.CREATE_STICKER_PACK"
    private const val EXTRA_EMOJIS = "STICKER_EMOJIS"
    private const val EXTRA_IMPORTER = "IMPORTER"
    private const val MIME_TGS = "application/x-tgsticker"

    data class TelegramBatch(
        val id: String,
        val title: String,
        val subtitle: String,
        val stickers: List<StickerEntry>
    )

    /**
     * Merges all stickers from [packs] sequentially into batches of up to [maxPerPack] (50)
     * so 408 stickers import as 9 Telegram packs instead of 16.
     */
    fun buildBatches(
        packs: List<StickerPack>,
        maxPerPack: Int = MAX_ANIMATED_STICKERS_PER_PACK
    ): List<TelegramBatch> {
        require(maxPerPack > 0) { "maxPerPack must be positive" }
        val flat = ArrayList<Pair<String, StickerEntry>>()
        for (p in packs) {
            val cleanTheme = p.name
                .removePrefix("Clawd - ")
                .replace(Regex("""\s*\d+/\d+"""), "")
                .replace(Regex("""\s*\([^)]*\)"""), "")
                .trim()
                .ifBlank { p.name }
            for (s in p.stickers) {
                flat.add(cleanTheme to s)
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
            TelegramBatch(
                id = String.format(Locale.US, "tg_batch_%02d", idx + 1),
                title = "Telegram Pack ${idx + 1}/${chunks.size}",
                subtitle = "${chunk.size} stickers · $labelSummary",
                stickers = chunk.map { it.second }
            )
        }
    }

    suspend fun exportPack(
        context: Context,
        pack: StickerPack,
        onStatus: (String) -> Unit
    ): Intent = exportStickers(context, pack.identifier, pack.stickers, onStatus)

    suspend fun exportBatch(
        context: Context,
        batch: TelegramBatch,
        onStatus: (String) -> Unit
    ): Intent = exportStickers(context, batch.id, batch.stickers, onStatus)

    suspend fun exportStickers(
        context: Context,
        batchId: String,
        stickers: List<StickerEntry>,
        onStatus: (String) -> Unit
    ): Intent = withContext(Dispatchers.Default) {
        val outDir = File(context.cacheDir, "telegram/$batchId").apply { mkdirs() }
        val fileAuthority = "${context.packageName}.fileprovider"

        val total = stickers.size
        var done = 0
        val generatedFiles = stickers.mapIndexed { idx, sticker ->
            async {
                val stem = sticker.imageFile
                    .substringBeforeLast('.')
                    .replace(Regex("""^\d+_"""), "")
                val tgsName = String.format(Locale.US, "%02d_%s.tgs", idx + 1, stem)
                val tgsFile = File(outDir, tgsName)
                if (!tgsFile.exists() || tgsFile.length() == 0L) {
                    val srcFile = File(sticker.sourceFilePath)
                    require(srcFile.exists()) {
                        "Source file missing for ${sticker.imageFile}. Re-download the pack first."
                    }
                    val tgsBytes = PackBuilder.encodeTgsFast(srcFile)
                    tgsFile.writeBytes(tgsBytes)
                }
                val n = synchronized(outDir) { ++done }
                onStatus("Building Telegram .tgs ($n/$total)…")
                idx to tgsFile
            }
        }.awaitAll().sortedBy { it.first }.map { it.second }

        val uris = ArrayList<Uri>(generatedFiles.size)
        val emojis = ArrayList<String>(generatedFiles.size)
        for (i in generatedFiles.indices) {
            uris.add(FileProvider.getUriForFile(context, fileAuthority, generatedFiles[i]))
            emojis.add(stickers[i].emoji)
        }

        val intent = Intent(ACTION_CREATE_PACK).apply {
            type = MIME_TGS
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putStringArrayListExtra(EXTRA_EMOJIS, emojis)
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

        intent
    }
}
