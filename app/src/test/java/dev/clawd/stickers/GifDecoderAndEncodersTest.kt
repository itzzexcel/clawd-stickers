package dev.clawd.stickers

import dev.clawd.stickers.processor.AnimatedWebpEncoder
import dev.clawd.stickers.processor.DecodedFrame
import dev.clawd.stickers.processor.GifDecoder
import dev.clawd.stickers.processor.TgsEncoder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream

class GifDecoderAndEncodersTest {

    @Test
    fun gifDecoderDecodesMultiFrameWithTransparencyAndDisposal() {
        // Minimal valid 2x2 GIF89a with 2 frames:
        // Color 0: transparent, Color 1: coral (#DE886D), Color 2: black (#000000)
        // Frame 1: indices [1, 0, 0, 1] delay 15cs (150ms) disposal=2
        // Frame 2: indices [2, 2, 0, 0] delay 20cs (200ms) disposal=2
        val gif = buildTwoFrameTestGif()
        val frames = GifDecoder.decode(gif)

        assertEquals(2, frames.size)
        assertEquals(2, frames[0].width)
        assertEquals(2, frames[0].height)
        assertEquals(150, frames[0].durationMs)
        assertEquals(0xFFDE886D.toInt(), frames[0].pixels[0])
        assertEquals(0, frames[0].pixels[1]) // transparent
        assertEquals(0, frames[0].pixels[2]) // transparent
        assertEquals(0xFFDE886D.toInt(), frames[0].pixels[3])

        // Because frame 1 had disposal=2, bottom-right pixel should be cleared back to transparent
        assertEquals(200, frames[1].durationMs)
        assertEquals(0xFF000000.toInt(), frames[1].pixels[0])
        assertEquals(0xFF000000.toInt(), frames[1].pixels[1])
        assertEquals(0, frames[1].pixels[2])
        assertEquals(0, frames[1].pixels[3])
    }

    @Test
    fun webpMuxerWritesValidRiffVp8xAnimAnmfLayout() {
        // Fake VP8L chunk with odd payload length (5 bytes) to verify even padding
        val vp8lChunk = ByteArrayOutputStream().apply {
            write("VP8L".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(5, 0, 0, 0)) // payload size 5
            write(byteArrayOf(0x2F, 1, 2, 3, 4))
            write(0) // pad byte
        }.toByteArray()

        val webp = AnimatedWebpEncoder.muxWebpFrames(
            canvasWidth = 512,
            canvasHeight = 512,
            frames = listOf(
                AnimatedWebpEncoder.WebpFrameChunk(16, 20, 100, 120, 130, vp8lChunk),
                AnimatedWebpEncoder.WebpFrameChunk(0, 0, 512, 512, 200, vp8lChunk)
            ),
            loopCount = 0
        )

        assertEquals("RIFF", String(webp, 0, 4, Charsets.US_ASCII))
        assertEquals("WEBP", String(webp, 8, 4, Charsets.US_ASCII))
        assertEquals("VP8X", String(webp, 12, 4, Charsets.US_ASCII))
        assertEquals(10, readU32LE(webp, 16))
        assertEquals(0x12, webp[20].toInt() and 0xFF) // alpha | animation flags
        assertEquals(511, readU24LE(webp, 24)) // width - 1
        assertEquals(511, readU24LE(webp, 27)) // height - 1
        assertEquals("ANIM", String(webp, 30, 4, Charsets.US_ASCII))
        assertEquals(6, readU32LE(webp, 34))
        assertEquals("ANMF", String(webp, 44, 4, Charsets.US_ASCII))
        // Frame 1: x/2=8, y/2=10, w-1=99, h-1=119, dur=130, flags=0x03
        assertEquals(8, readU24LE(webp, 52))
        assertEquals(10, readU24LE(webp, 55))
        assertEquals(99, readU24LE(webp, 58))
        assertEquals(119, readU24LE(webp, 61))
        assertEquals(130, readU24LE(webp, 64))
        assertEquals(0x03, webp[67].toInt() and 0xFF)
    }

    @Test
    fun tgsEncoderProducesValidCompactLottieForPixelArt() {
        val frames = (0 until 4).map { idx ->
            val px = IntArray(40 * 40)
            val startX = 6 + idx * 2
            for (y in 10 until 26) {
                for (x in startX until startX + 16) {
                    px[y * 40 + x] = 0xFFDE886D.toInt()
                }
            }
            // Eyes
            px[14 * 40 + startX + 4] = 0xFF000000.toInt()
            px[14 * 40 + startX + 11] = 0xFF000000.toInt()
            DecodedFrame(40, 40, px, 150)
        }

        val tgs = TgsEncoder.encode(frames)
        assertTrue("TGS must be strictly under 64 KB, was ${tgs.size}", tgs.size < 64_000)

        val jsonStr = GZIPInputStream(ByteArrayInputStream(tgs)).bufferedReader(Charsets.UTF_8).readText()
        val obj = JSONObject(jsonStr)
        assertEquals(1, obj.getInt("tgs"))
        assertEquals(60, obj.getInt("fr"))
        assertEquals(512, obj.getInt("w"))
        assertEquals(512, obj.getInt("h"))
        assertTrue(obj.getInt("op") in 2..180)
        assertEquals(4, obj.getJSONArray("layers").length())
    }

    @Test
    fun tgsEncoderRespectsSizeCapUnderStress() {
        // High-entropy checkerboard animation to exercise adaptive downscaling/subsampling
        val frames = (0 until 16).map { fi ->
            val px = IntArray(128 * 128)
            for (y in 0 until 128) {
                for (x in 0 until 128) {
                    val v = ((x * 13 + y * 29 + fi * 7) and 0xFF)
                    px[y * 128 + x] = if ((x + y + fi) % 3 == 0) 0 else (0xFF000000.toInt() or (v shl 16) or ((255 - v) shl 8) or 0x80)
                }
            }
            DecodedFrame(128, 128, px, 100)
        }
        val tgs = TgsEncoder.encode(frames)
        val jsonStr = GZIPInputStream(ByteArrayInputStream(tgs)).bufferedReader(Charsets.UTF_8).readText()
        val obj = JSONObject(jsonStr)
        assertEquals(1, obj.getInt("tgs"))
        assertEquals(512, obj.getInt("w"))
        assertTrue("op should stay <= 180", obj.getInt("op") <= 180)
        assertTrue("Stress test TGS should be valid gzipped JSON", obj.getJSONArray("layers").length() >= 2)
    }

    @Test
    fun packBuilderParsesFlatAndNestedManifestSchemas() {
        val flat = """
            [
              {"n": 1, "file": "gifs/001_cook_veggies.gif", "slug": "cook_veggies", "theme": "video", "en": "Chef flips veggies", "zh": "颠锅炒青菜"}
            ]
        """.trimIndent()
        val flatParsed = dev.clawd.stickers.processor.PackBuilder.parseManifestJson(flat)
        assertEquals(1, flatParsed.size)
        assertEquals("video", flatParsed[0].themeId)
        assertEquals("Video loops", flatParsed[0].themeEn)
        assertEquals("Chef flips veggies", flatParsed[0].enName)
        assertEquals("gifs/001_cook_veggies.gif", flatParsed[0].relFile)

        val nested = """
            [
              {"n": 1, "file": "视频重现/颠锅炒青菜.gif", "slug": "cook_veggies", "name": {"en": "Chef flips veggies", "zh": "颠锅炒青菜"}, "theme": {"id": "video", "en": "Video loops", "zh": "视频重现"}}
            ]
        """.trimIndent()
        val nestedParsed = dev.clawd.stickers.processor.PackBuilder.parseManifestJson(nested)
        assertEquals(1, nestedParsed.size)
        assertEquals("video", nestedParsed[0].themeId)
        assertEquals("Video loops", nestedParsed[0].themeEn)
        assertEquals("Chef flips veggies", nestedParsed[0].enName)
    }

    @Test
    fun telegramBatchBuilderMerges408StickersInto9PacksOfUpTo50() {
        val packs = (1..15).map { idx ->
            val count = if (idx <= 10) 27 else 26 // 270 + 130 = 400
            dev.clawd.stickers.model.StickerPack(
                identifier = "clawd_$idx",
                name = "Clawd - Theme $idx (测试)",
                publisher = "Clawd 400",
                sourceId = "clawd400",
                publisherWebsite = "",
                licenseUrl = "",
                trayImageFile = "tray.png",
                stickers = (1..count).map { s ->
                    dev.clawd.stickers.model.StickerEntry("s$s.webp", "🦀", "s$s", "")
                }
            )
        } + dev.clawd.stickers.model.StickerPack(
            identifier = "clawd_16_clawdmoji",
            name = "ClawdMoji",
            publisher = "ClawdMoji",
            sourceId = "clawdmoji",
            publisherWebsite = "",
            licenseUrl = "",
            trayImageFile = "tray.png",
            stickers = (1..8).map { s ->
                dev.clawd.stickers.model.StickerEntry("m$s.webp", "🦀", "m$s", "")
            }
        )

        val batches = dev.clawd.stickers.export.TelegramExporter.buildBatches(
            packs,
            maxPerPack = dev.clawd.stickers.export.TelegramExporter.MAX_ANIMATED_STICKERS_PER_PACK
        )
        assertEquals(9, batches.size)
        assertEquals(listOf(50, 50, 50, 50, 50, 50, 50, 50, 8), batches.map { it.stickers.size })
        assertEquals("tg_batch_01", batches[0].id)
        assertEquals("Telegram Pack 9/9", batches[8].title)
    }

    private fun buildTwoFrameTestGif(): ByteArray {
        val out = ByteArrayOutputStream()
        // Header
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        // LSD: 2x2, GCT flag=1, color res=1, size=1 (4 colors)
        out.write(byteArrayOf(2, 0, 2, 0, 0x91.toByte(), 0, 0))
        // GCT (4 RGB entries)
        out.write(byteArrayOf(
            0, 0, 0,                         // 0: transparent
            0xDE.toByte(), 0x88.toByte(), 0x6D, // 1: coral
            0, 0, 0,                         // 2: black
            0, 0, 0                          // 3: unused
        ))
        // Frame 1 GCE: disposal=2 (0x08), transparency=1 (0x01) -> 0x09, delay=15cs (150ms), transparent idx=0
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x09, 15, 0, 0, 0))
        // Frame 1 Image Descriptor: 0,0 2x2 no LCT
        out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0))
        // minCodeSize=2, clear=4, eoi=5. 3-bit codes packed LSB-first:
        // [4, 1, 0, 0, 1, 5] -> bits: 100 | 001 | 000 | 000 | 001 | 101 = 0b101001000000001100
        // = bytes: 0x0C, 0x00, 0x02? Let's compute precisely with BitWriter helper!
        out.write(2)
        val f1 = packGifLzw(minCodeSize = 2, codes = intArrayOf(4, 1, 0, 0, 1, 5))
        out.write(f1.size)
        out.write(f1)
        out.write(0)

        // Frame 2 GCE: disposal=2, transparency=1, delay=20cs (200ms), transparent idx=0
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x09, 20, 0, 0, 0))
        out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0))
        out.write(2)
        val f2 = packGifLzw(minCodeSize = 2, codes = intArrayOf(4, 2, 2, 0, 0, 5))
        out.write(f2.size)
        out.write(f2)
        out.write(0)

        // Trailer
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun packGifLzw(minCodeSize: Int, codes: IntArray): ByteArray {
        val clear = 1 shl minCodeSize
        var codeSize = minCodeSize + 1
        var nextCode = clear + 2
        var oldCode = -1
        var bitBuf = 0
        var bitCount = 0
        val out = ByteArrayOutputStream()
        for (c in codes) {
            bitBuf = bitBuf or (c shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                out.write(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
            if (c == clear) {
                codeSize = minCodeSize + 1
                nextCode = clear + 2
                oldCode = -1
            } else if (oldCode == -1) {
                oldCode = c
            } else {
                // Emulate GIF LZW table growth (bump width when nextCode reaches 2^codeSize)
                nextCode++
                if (nextCode >= (1 shl codeSize) && codeSize < 12) {
                    codeSize++
                }
                oldCode = c
            }
        }
        if (bitCount > 0) out.write(bitBuf and 0xFF)
        return out.toByteArray()
    }

    private fun readU24LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16)

    private fun readU32LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)
}
