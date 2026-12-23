package dev.clawd.stickers.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import dev.clawd.stickers.model.PackIndex
import dev.clawd.stickers.model.StickerPack
import java.io.File

/**
 * Dynamic WhatsApp StickerContentProvider backed by on-device processed files in filesDir/packs/.
 * Reloads index.json automatically whenever its modification timestamp changes.
 */
class StickerContentProvider : ContentProvider() {

    companion object {
        const val STICKER_PACK_IDENTIFIER_IN_QUERY = "sticker_pack_identifier"
        const val STICKER_PACK_NAME_IN_QUERY = "sticker_pack_name"
        const val STICKER_PACK_PUBLISHER_IN_QUERY = "sticker_pack_publisher"
        const val STICKER_PACK_ICON_IN_QUERY = "sticker_pack_icon"
        const val ANDROID_APP_DOWNLOAD_LINK_IN_QUERY = "android_play_store_link"
        const val IOS_APP_DOWNLOAD_LINK_IN_QUERY = "ios_app_download_link"
        const val PUBLISHER_EMAIL = "sticker_pack_publisher_email"
        const val PUBLISHER_WEBSITE = "sticker_pack_publisher_website"
        const val PRIVACY_POLICY_WEBSITE = "sticker_pack_privacy_policy_website"
        const val LICENSE_AGREEMENT_WEBSITE = "sticker_pack_license_agreement_website"
        const val IMAGE_DATA_VERSION = "image_data_version"
        const val AVOID_CACHE = "whatsapp_will_not_cache_stickers"
        const val ANIMATED_STICKER_PACK = "animated_sticker_pack"

        const val STICKER_FILE_NAME_IN_QUERY = "sticker_file_name"
        const val STICKER_FILE_EMOJI_IN_QUERY = "sticker_emoji"
        const val STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY = "sticker_accessibility_text"
        const val STICKER_SOUND_FILE_NAME_IN_QUERY = "sticker_sound_file_name"

        private const val METADATA = "metadata"
        private const val STICKERS = "stickers"
        private const val STICKERS_ASSET = "stickers_asset"

        fun authority(packageName: String): String = "$packageName.stickercontentprovider"
    }

    @Volatile
    private var cachedIndex: PackIndex? = null

    @Volatile
    private var cachedLastModified: Long = -1L

    override fun onCreate(): Boolean = true

    private fun packsDir(): File = File(requireNotNull(context).filesDir, "packs")

    private fun loadPacks(): List<StickerPack> {
        val indexFile = File(packsDir(), "index.json")
        if (!indexFile.exists()) return emptyList()
        val mtime = indexFile.lastModified()
        val existing = cachedIndex
        if (existing != null && mtime == cachedLastModified) return existing.packs
        return synchronized(this) {
            val recheck = cachedIndex
            if (recheck != null && indexFile.lastModified() == cachedLastModified) {
                recheck.packs
            } else {
                try {
                    val parsed = PackIndex.fromJsonString(indexFile.readText(Charsets.UTF_8))
                    cachedIndex = parsed
                    cachedLastModified = indexFile.lastModified()
                    parsed.packs
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val segments = uri.pathSegments
        val packs = loadPacks()
        return when {
            segments.size == 1 && segments[0] == METADATA ->
                buildPackCursor(uri, packs)

            segments.size == 2 && segments[0] == METADATA ->
                buildPackCursor(uri, packs.filter { it.identifier == segments[1] })

            segments.size == 2 && segments[0] == STICKERS ->
                buildStickersCursor(uri, packs.firstOrNull { it.identifier == segments[1] })

            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    private fun buildPackCursor(uri: Uri, packs: List<StickerPack>): Cursor {
        val cursor = MatrixCursor(
            arrayOf(
                STICKER_PACK_IDENTIFIER_IN_QUERY,
                STICKER_PACK_NAME_IN_QUERY,
                STICKER_PACK_PUBLISHER_IN_QUERY,
                STICKER_PACK_ICON_IN_QUERY,
                ANDROID_APP_DOWNLOAD_LINK_IN_QUERY,
                IOS_APP_DOWNLOAD_LINK_IN_QUERY,
                PUBLISHER_EMAIL,
                PUBLISHER_WEBSITE,
                PRIVACY_POLICY_WEBSITE,
                LICENSE_AGREEMENT_WEBSITE,
                IMAGE_DATA_VERSION,
                AVOID_CACHE,
                ANIMATED_STICKER_PACK
            )
        )
        for (p in packs) {
            cursor.newRow().apply {
                add(p.identifier)
                add(p.name)
                add(p.publisher)
                add(p.trayImageFile)
                add("")
                add("")
                add("")
                add(p.publisherWebsite)
                add("")
                add(p.licenseUrl)
                add(p.imageDataVersion)
                add(if (p.avoidCache) 1 else 0)
                add(if (p.animatedStickerPack) 1 else 0)
            }
        }
        cursor.setNotificationUri(requireNotNull(context).contentResolver, uri)
        return cursor
    }

    private fun buildStickersCursor(uri: Uri, pack: StickerPack?): Cursor {
        val cursor = MatrixCursor(
            arrayOf(
                STICKER_FILE_NAME_IN_QUERY,
                STICKER_FILE_EMOJI_IN_QUERY,
                STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY,
                STICKER_SOUND_FILE_NAME_IN_QUERY
            )
        )
        if (pack != null) {
            for (s in pack.stickers) {
                cursor.addRow(arrayOf(s.imageFile, s.emoji, s.accessibilityText, null))
            }
        }
        cursor.setNotificationUri(requireNotNull(context).contentResolver, uri)
        return cursor
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        val segments = uri.pathSegments
        if (segments.size != 3 || segments[0] != STICKERS_ASSET) return null
        val packId = segments[1]
        val fileName = segments[2]

        val pack = loadPacks().firstOrNull { it.identifier == packId } ?: return null
        val allowed = fileName == pack.trayImageFile || pack.stickers.any { it.imageFile == fileName }
        if (!allowed) return null

        val root = packsDir()
        val file = File(File(root, packId), fileName)
        val canonicalRoot = root.canonicalPath + File.separator
        if (!file.exists() || !file.canonicalPath.startsWith(canonicalRoot)) return null

        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun getType(uri: Uri): String {
        val auth = authority(requireNotNull(context).packageName)
        val segments = uri.pathSegments
        return when {
            segments.size == 1 && segments[0] == METADATA ->
                "vnd.android.cursor.dir/vnd.$auth.$METADATA"
            segments.size == 2 && segments[0] == METADATA ->
                "vnd.android.cursor.item/vnd.$auth.$METADATA"
            segments.size == 2 && segments[0] == STICKERS ->
                "vnd.android.cursor.dir/vnd.$auth.$STICKERS"
            segments.size == 3 && segments[0] == STICKERS_ASSET && segments[2].endsWith(".png", true) ->
                "image/png"
            segments.size == 3 && segments[0] == STICKERS_ASSET ->
                "image/webp"
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Read-only provider")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read-only provider")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException("Read-only provider")
}
