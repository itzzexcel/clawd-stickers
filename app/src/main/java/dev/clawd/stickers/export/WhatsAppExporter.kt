package dev.clawd.stickers.export

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import dev.clawd.stickers.model.StickerPack
import dev.clawd.stickers.provider.StickerContentProvider

object WhatsAppExporter {

    private const val ACTION_ENABLE_PACK = "com.whatsapp.intent.action.ENABLE_STICKER_PACK"
    private const val PKG_CONSUMER = "com.whatsapp"
    private const val PKG_BUSINESS = "com.whatsapp.w4b"
    private const val WHITELIST_SUFFIX = ".provider.sticker_whitelist_check"

    fun isInstalled(context: Context): Boolean {
        return isPackageInstalled(context, PKG_CONSUMER) || isPackageInstalled(context, PKG_BUSINESS)
    }

    fun isWhitelisted(context: Context, identifier: String): Boolean {
        val consumerInstalled = isPackageInstalled(context, PKG_CONSUMER)
        val businessInstalled = isPackageInstalled(context, PKG_BUSINESS)
        if (!consumerInstalled && !businessInstalled) return false
        val cOk = if (consumerInstalled) queryWhitelist(context, PKG_CONSUMER, identifier) else true
        val bOk = if (businessInstalled) queryWhitelist(context, PKG_BUSINESS, identifier) else true
        return cOk && bOk
    }

    fun createAddPackIntent(context: Context, pack: StickerPack): Intent {
        val authority = StickerContentProvider.authority(context.packageName)
        val intent = Intent(ACTION_ENABLE_PACK).apply {
            putExtra("sticker_pack_id", pack.identifier)
            putExtra("sticker_pack_authority", authority)
            putExtra("sticker_pack_name", pack.name)
        }
        val consumerInstalled = isPackageInstalled(context, PKG_CONSUMER)
        val businessInstalled = isPackageInstalled(context, PKG_BUSINESS)
        if (consumerInstalled && !queryWhitelist(context, PKG_CONSUMER, pack.identifier)) {
            intent.setPackage(PKG_CONSUMER)
        } else if (businessInstalled && !queryWhitelist(context, PKG_BUSINESS, pack.identifier)) {
            intent.setPackage(PKG_BUSINESS)
        } else if (consumerInstalled) {
            intent.setPackage(PKG_CONSUMER)
        }
        return intent
    }

    private fun queryWhitelist(context: Context, waPkg: String, identifier: String): Boolean {
        return try {
            val authority = waPkg + WHITELIST_SUFFIX
            val appAuthority = StickerContentProvider.authority(context.packageName)
            val uri = Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(authority)
                .appendPath("is_whitelisted")
                .appendQueryParameter("authority", appAuthority)
                .appendQueryParameter("identifier", identifier)
                .build()
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex("result")
                    if (idx >= 0) return cursor.getInt(idx) == 1
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean {
        return try {
            context.packageManager.getApplicationInfo(pkg, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
