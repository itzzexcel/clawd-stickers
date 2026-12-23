package dev.clawd.stickers.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.processor.PackBuilder
import dev.clawd.stickers.processor.TgsEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Generates Telegram-compatible vector Lottie animated .tgs stickers on-device
 * and launches Telegram's official CREATE_STICKER_PACK importer intent.
 */
object TelegramExporter {

    private const val ACTION_CREATE_PACK = "org.telegram.messenger.CREATE_STICKER_PACK"
    private const val EXTRA_EMOJIS = "STICKER_EMOJIS"
    private const val EXTRA_IMPORTER = "IMPORTER"
    private const val MIME_TGS = "application/x-tgsticker"

    suspend fun exportPack(
        context: Context,
        pack: StickerPack,
        onStatus: (String) -> Unit
    ): Intent = withContext(Dispatchers.Default) {
        val outDir = File(context.cacheDir, "telegram/${pack.identifier}").apply { mkdirs() }
        val fileAuthority = "${context.packageName}.fileprovider"

        val total = pack.stickers.size
        var done = 0
        val generatedFiles = pack.stickers.mapIndexed { idx, sticker ->
            async {
                val baseName = sticker.imageFile.substringBeforeLast('.')
                val tgsFile = File(outDir, "$baseName.tgs")
                if (!tgsFile.exists() || tgsFile.length() == 0L) {
                    val srcFile = File(sticker.sourceFilePath)
                    require(srcFile.exists()) {
                        "Source file missing for ${sticker.imageFile}. Re-download the pack first."
                    }
                    val frames = PackBuilder.decodeAnyImage(srcFile)
                    val tgsBytes = TgsEncoder.encode(frames)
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
            emojis.add(pack.stickers[i].emoji)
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

        // Explicitly grant URI permissions to every resolved Telegram client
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
