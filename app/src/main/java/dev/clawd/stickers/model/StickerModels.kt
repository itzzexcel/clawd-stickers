package dev.clawd.stickers.model

import org.json.JSONArray
import org.json.JSONObject

enum class StickerSource(
    val id: String,
    val displayName: String,
    val repoLabel: String,
    val repoUrl: String,
    val licenseLabel: String,
    val licenseUrl: String,
    val description: String
) {
    CLAWD_400(
        id = "clawd400",
        displayName = "Clawd 400",
        repoLabel = "khiqwq/clawd-400",
        repoUrl = "https://github.com/khiqwq/clawd-400",
        licenseLabel = "CC BY 4.0",
        licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
        description = "400 animated pixel-art GIFs across 8 themes (15 packs)"
    ),
    CLAWDMOJI(
        id = "clawdmoji",
        displayName = "ClawdMoji",
        repoLabel = "afspies/ClawdMoji",
        repoUrl = "https://github.com/afspies/ClawdMoji",
        licenseLabel = "MIT",
        licenseUrl = "https://opensource.org/licenses/MIT",
        description = "Latest tagged release pack of animated Clawd emoji"
    );

    companion object {
        fun fromId(id: String): StickerSource? = entries.firstOrNull { it.id == id }
    }
}

data class StickerEntry(
    val imageFile: String,
    val emoji: String,
    val accessibilityText: String,
    val sourceFilePath: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("image_file", imageFile)
        put("emoji", emoji)
        put("accessibility_text", accessibilityText)
        put("source_file_path", sourceFilePath)
    }

    companion object {
        fun fromJson(obj: JSONObject): StickerEntry = StickerEntry(
            imageFile = obj.getString("image_file"),
            emoji = obj.optString("emoji", "🦀"),
            accessibilityText = obj.optString("accessibility_text", ""),
            sourceFilePath = obj.optString("source_file_path", "")
        )
    }
}

data class StickerPack(
    val identifier: String,
    val name: String,
    val publisher: String,
    val sourceId: String,
    val publisherWebsite: String,
    val licenseUrl: String,
    val trayImageFile: String,
    val imageDataVersion: String = "1",
    val avoidCache: Boolean = false,
    val animatedStickerPack: Boolean = true,
    val stickers: List<StickerEntry>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("identifier", identifier)
        put("name", name)
        put("publisher", publisher)
        put("source_id", sourceId)
        put("publisher_website", publisherWebsite)
        put("license_url", licenseUrl)
        put("tray_image_file", trayImageFile)
        put("image_data_version", imageDataVersion)
        put("avoid_cache", avoidCache)
        put("animated_sticker_pack", animatedStickerPack)
        put("stickers", JSONArray().apply {
            stickers.forEach { put(it.toJson()) }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject): StickerPack {
            val arr = obj.getJSONArray("stickers")
            val list = ArrayList<StickerEntry>(arr.length())
            for (i in 0 until arr.length()) {
                list.add(StickerEntry.fromJson(arr.getJSONObject(i)))
            }
            return StickerPack(
                identifier = obj.getString("identifier"),
                name = obj.getString("name"),
                publisher = obj.getString("publisher"),
                sourceId = obj.optString("source_id", "clawd400"),
                publisherWebsite = obj.optString("publisher_website", ""),
                licenseUrl = obj.optString("license_url", ""),
                trayImageFile = obj.getString("tray_image_file"),
                imageDataVersion = obj.optString("image_data_version", "1"),
                avoidCache = obj.optBoolean("avoid_cache", false),
                animatedStickerPack = obj.optBoolean("animated_sticker_pack", true),
                stickers = list
            )
        }
    }
}

data class PackIndex(
    val generatedAtEpochMs: Long,
    val packs: List<StickerPack>
) {
    fun toJsonString(): String = JSONObject().apply {
        put("generated_at", generatedAtEpochMs)
        put("sticker_packs", JSONArray().apply {
            packs.forEach { put(it.toJson()) }
        })
    }.toString(2)

    companion object {
        fun fromJsonString(raw: String): PackIndex {
            val root = JSONObject(raw)
            val arr = root.getJSONArray("sticker_packs")
            val list = ArrayList<StickerPack>(arr.length())
            for (i in 0 until arr.length()) {
                list.add(StickerPack.fromJson(arr.getJSONObject(i)))
            }
            return PackIndex(
                generatedAtEpochMs = root.optLong("generated_at", 0L),
                packs = list
            )
        }
    }
}

data class ProcessingProgress(
    val stage: String,
    val detail: String,
    val current: Int,
    val total: Int
)
