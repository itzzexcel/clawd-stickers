package dev.clawd.stickers

import dev.clawd.stickers.export.TelegramBotApiUploader
import dev.clawd.stickers.export.TelegramExporter
import dev.clawd.stickers.model.StickerEntry
import dev.clawd.stickers.model.StickerPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramExportAndBotApiTest {

    private fun fakePacks(count: Int): List<StickerPack> {
        val entries = (1..count).map { i ->
            StickerEntry(
                imageFile = "${i.toString().padStart(3, '0')}_s.webp",
                emoji = "🦀",
                accessibilityText = "Sticker $i",
                sourceFilePath = "/tmp/s$i.gif"
            )
        }
        return entries.chunked(30).mapIndexed { idx, chunk ->
            StickerPack(
                identifier = "clawd_${(idx + 1).toString().padStart(2, '0')}",
                name = "Clawd - Theme ${idx + 1}/14 (主题)",
                publisher = "test",
                sourceId = "clawd400",
                publisherWebsite = "",
                licenseUrl = "",
                trayImageFile = "tray.png",
                stickers = chunk
            )
        }
    }

    @Test
    fun buildBatches50Splits408Into9PacksAndKeepsPackIds() {
        val batches = TelegramExporter.buildBatches(
            fakePacks(408),
            maxPerPack = TelegramExporter.MAX_BOT_API_STICKERS_PER_PACK,
            idPrefix = "tg_bot",
            titlePrefix = "Clawd Animated"
        )
        assertEquals(9, batches.size)
        assertEquals(listOf(50, 50, 50, 50, 50, 50, 50, 50, 8), batches.map { it.stickers.size })
        assertEquals("tg_bot_01", batches[0].id)
        assertEquals("Clawd Animated 1/9", batches[0].title)
        assertEquals(50, batches[0].items.size)
        assertEquals("clawd_01", batches[0].items[0].packId)
        assertEquals("clawd_02", batches[0].items[30].packId)
    }

    @Test
    fun buildBatches8Splits408Into51SafeChunks() {
        val batches = TelegramExporter.buildBatches(
            fakePacks(408),
            maxPerPack = TelegramExporter.SAFE_NATIVE_ANIMATED_PER_PACK,
            idPrefix = "tg_small",
            titlePrefix = "Small Pack"
        )
        assertEquals(51, batches.size)
        assertTrue(batches.all { it.stickers.size in 1..8 })
        assertEquals(408, batches.sumOf { it.stickers.size })
    }

    @Test
    fun buildShortNameSanitizesAndEnforcesTelegramRules() {
        val name1 = TelegramBotApiUploader.buildShortName(
            "123--Clawd__Pack!!",
            "@MyAwesome_Bot",
            "01"
        )
        assertTrue(name1.first().isLetter())
        assertTrue(name1.endsWith("_01_by_myawesome_bot"))
        assertTrue(!name1.contains("__"))
        assertTrue(name1.length <= 64)
        assertTrue(name1.matches(Regex("^[a-z][a-z0-9_]*$")))

        val longName = TelegramBotApiUploader.buildShortName(
            "a_very_long_prefix_that_keeps_going_and_going_and_going_forever",
            "super_long_test_sticker_bot",
            "abcd"
        )
        assertTrue(longName.length <= 64)
        assertTrue(longName.endsWith("_abcd_by_super_long_test_sticker_bot"))
    }

    @Test
    fun buildInputStickerJsonMatchesBotApi72Schema() {
        val obj = TelegramBotApiUploader.buildInputStickerJson("s0", "🔥", "animated")
        assertEquals("attach://s0", obj.getString("sticker"))
        assertEquals("animated", obj.getString("format"))
        assertEquals("🔥", obj.getJSONArray("emoji_list").getString(0))

        val fallback = TelegramBotApiUploader.buildInputStickerJson("s1", "  ")
        assertEquals("animated", fallback.getString("format"))
        assertEquals("🦀", fallback.getJSONArray("emoji_list").getString(0))
    }

    @Test
    fun parseApiErrorExtracts429RetryAfter() {
        val raw = """{"ok":false,"error_code":429,"description":"Too Many Requests: retry after 12","parameters":{"retry_after":12}}"""
        val err = TelegramBotApiUploader.parseApiError(429, raw)
        assertEquals(429, err.errorCode)
        assertEquals(12, err.retryAfterSeconds)
        assertTrue(err.description.contains("retry after 12"))

        val nonJson = TelegramBotApiUploader.parseApiError(502, "Bad Gateway")
        assertEquals(502, nonJson.errorCode)
        assertNull(nonJson.retryAfterSeconds)
    }

    @Test
    fun extractLatestUserFromUpdatesSkipsBots() {
        val raw = """
            {
              "ok": true,
              "result": [
                {"update_id": 1, "message": {"from": {"id": 111, "is_bot": false, "username": "alice"}}},
                {"update_id": 2, "my_chat_member": {"from": {"id": 222, "is_bot": false, "first_name": "Bob"}}},
                {"update_id": 3, "message": {"from": {"id": 999, "is_bot": true, "username": "somebot"}}}
              ]
            }
        """.trimIndent()
        val user = TelegramBotApiUploader.extractLatestUserFromUpdates(raw)
        assertNotNull(user)
        assertEquals(222L, user!!.first)
        assertEquals("Bob", user.second)

        val empty = """{"ok":true,"result":[]}"""
        assertNull(TelegramBotApiUploader.extractLatestUserFromUpdates(empty))
    }

    @Test
    fun buildMultipartBodyIncludesFieldsAndBinaryFile() {
        val bytes = byteArrayOf(0x1f, 0x8b.toByte(), 0x08, 0x00, 0x42)
        val body = TelegramBotApiUploader.buildMultipartBody(
            boundary = "----TestBoundary",
            fields = linkedMapOf("user_id" to "123", "name" to "clawd_by_bot"),
            fileFieldName = "s0",
            fileName = "sticker.tgs",
            fileMimeType = "application/x-tgsticker",
            fileBytes = bytes
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"user_id\"\r\n\r\n123\r\n"))
        assertTrue(text.contains("name=\"name\"\r\n\r\nclawd_by_bot\r\n"))
        assertTrue(text.contains("name=\"s0\"; filename=\"sticker.tgs\""))
        assertTrue(text.contains("Content-Type: application/x-tgsticker"))
        assertTrue(text.endsWith("------TestBoundary--\r\n"))
    }

    @Test
    fun buildMultipartBodySupportsMultipleAttachments() {
        val files = listOf(
            TelegramBotApiUploader.MultipartFile("s0", "s0.tgs", "application/x-tgsticker", byteArrayOf(0x1f, 0x8b.toByte(), 0x01)),
            TelegramBotApiUploader.MultipartFile("s1", "s1.tgs", "application/x-tgsticker", byteArrayOf(0x1f, 0x8b.toByte(), 0x02)),
            TelegramBotApiUploader.MultipartFile("s2", "s2.tgs", "application/x-tgsticker", byteArrayOf(0x1f, 0x8b.toByte(), 0x03))
        )
        val body = TelegramBotApiUploader.buildMultipartBody(
            boundary = "----MultiBoundary",
            fields = linkedMapOf("user_id" to "42", "stickers" to "[]"),
            files = files
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"user_id\"\r\n\r\n42\r\n"))
        assertTrue(text.contains("name=\"s0\"; filename=\"s0.tgs\""))
        assertTrue(text.contains("name=\"s1\"; filename=\"s1.tgs\""))
        assertTrue(text.contains("name=\"s2\"; filename=\"s2.tgs\""))
        assertTrue(text.endsWith("------MultiBoundary--\r\n"))
    }

    @Test
    fun officialTelegramPacksCoverAll408Stickers() {
        val packs = TelegramExporter.OFFICIAL_TELEGRAM_PACKS
        assertEquals(4, packs.size)
        assertEquals(listOf(120, 120, 120, 48), packs.map { it.count })
        assertEquals(408, packs.sumOf { it.count })
        assertTrue(packs.all { it.url.startsWith("https://t.me/addstickers/") })
    }
}
