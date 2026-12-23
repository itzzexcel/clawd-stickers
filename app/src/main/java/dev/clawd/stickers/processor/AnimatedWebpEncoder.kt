package dev.clawd.stickers.processor

import android.graphics.Bitmap
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Produces WhatsApp-compliant 512x512 animated WebP stickers (< 500 KB) and 96x96 tray PNGs (< 50 KB).
 * RIFF/VP8X/ANIM/ANMF muxing is pure Kotlin so it can be unit-tested on the JVM without Android APIs.
 */
object AnimatedWebpEncoder {

    const val CANVAS_SIZE = 512
    const val TRAY_SIZE = 96
    const val MAX_WEBP_BYTES = 500_000
    const val MAX_TRAY_BYTES = 50_000
    const val MIN_FRAME_DURATION_MS = 8
    const val MAX_DURATION_MS = 10_000

    data class WebpFrameChunk(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val durationMs: Int,
        val payloadChunks: ByteArray // VP8L or (ALPH + VP8 ) or VP8 chunk(s), already even-padded
    )

    fun encodeSticker(rawFrames: List<DecodedFrame>): ByteArray {
        require(rawFrames.isNotEmpty()) { "Cannot encode empty frame list" }

        val normalized = normalizeTo512(rawFrames)
        val working = if (normalized.size == 1) {
            duplicateAsAnimatedPair(normalized[0], 500)
        } else {
            capDuration(normalized)
        }

        // First try lossless
        val lossless = buildMuxedWebp(working, lossless = true, quality = 100)
        if (lossless.size < MAX_WEBP_BYTES) return lossless

        // Fallback to lossy qualities
        for (q in intArrayOf(85, 70, 55, 40)) {
            val lossy = buildMuxedWebp(working, lossless = false, quality = q)
            if (lossy.size < MAX_WEBP_BYTES) return lossy
        }
        throw IllegalStateException("Animated WebP exceeded $MAX_WEBP_BYTES bytes even after fallback")
    }

    fun createTrayIconPng(frame: DecodedFrame): ByteArray {
        val src = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val bbox = findAlphaBounds(frame.pixels, frame.width, frame.height)
        val cropped = if (bbox != null) {
            Bitmap.createBitmap(src, bbox[0], bbox[1], bbox[2] - bbox[0], bbox[3] - bbox[1])
        } else {
            src
        }
        val maxContent = 80
        val scale = min(maxContent.toFloat() / cropped.width, maxContent.toFloat() / cropped.height)
        val nw = max(1, (cropped.width * scale).roundToInt())
        val nh = max(1, (cropped.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(cropped, nw, nh, false)

        val canvas = Bitmap.createBitmap(TRAY_SIZE, TRAY_SIZE, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(canvas)
        c.drawBitmap(scaled, ((TRAY_SIZE - nw) / 2).toFloat(), ((TRAY_SIZE - nh) / 2).toFloat(), null)

        val out = ByteArrayOutputStream()
        canvas.compress(Bitmap.CompressFormat.PNG, 100, out)
        val bytes = out.toByteArray()

        if (scaled !== cropped) scaled.recycle()
        if (cropped !== src) cropped.recycle()
        src.recycle()
        canvas.recycle()

        if (bytes.size >= MAX_TRAY_BYTES) {
            throw IllegalStateException("Tray icon exceeded $MAX_TRAY_BYTES bytes (${bytes.size} B)")
        }
        return bytes
    }

    fun normalizeTo512(rawFrames: List<DecodedFrame>): List<DecodedFrame> {
        return rawFrames.map { fr ->
            val out = IntArray(CANVAS_SIZE * CANVAS_SIZE)
            if (fr.width == 480 && fr.height == 480) {
                // Exact 16px margin, zero resampling for Clawd 400
                val ox = 16
                val oy = 16
                for (y in 0 until 480) {
                    System.arraycopy(fr.pixels, y * 480, out, (y + oy) * CANVAS_SIZE + ox, 480)
                }
            } else {
                // Nearest-neighbor scale to fit 512x512 (or 480x480 if non-square)
                val target = if (fr.width == fr.height && fr.width <= 256) CANVAS_SIZE else 480
                val scale = min(target.toFloat() / fr.width, target.toFloat() / fr.height)
                val nw = max(1, (fr.width * scale).roundToInt())
                val nh = max(1, (fr.height * scale).roundToInt())
                val ox = (CANVAS_SIZE - nw) / 2
                val oy = (CANVAS_SIZE - nh) / 2
                for (dy in 0 until nh) {
                    val sy = (dy * fr.height) / nh
                    val dstRow = (dy + oy) * CANVAS_SIZE + ox
                    val srcRow = sy * fr.width
                    for (dx in 0 until nw) {
                        val sx = (dx * fr.width) / nw
                        out[dstRow + dx] = fr.pixels[srcRow + sx]
                    }
                }
            }
            DecodedFrame(CANVAS_SIZE, CANVAS_SIZE, out, fr.durationMs.coerceAtLeast(MIN_FRAME_DURATION_MS))
        }
    }

    private fun duplicateAsAnimatedPair(frame: DecodedFrame, delayMs: Int): List<DecodedFrame> {
        val f1 = DecodedFrame(frame.width, frame.height, frame.pixels.copyOf(), delayMs)
        val p2 = frame.pixels.copyOf()
        val px = p2[0]
        val alpha = (px ushr 24) and 0xFF
        p2[0] = if (alpha == 0) {
            0x01000000 // alpha=1, invisible
        } else {
            ((alpha - 1) shl 24) or (px and 0x00FFFFFF)
        }
        val f2 = DecodedFrame(frame.width, frame.height, p2, delayMs)
        return listOf(f1, f2)
    }

    private fun capDuration(frames: List<DecodedFrame>): List<DecodedFrame> {
        val total = frames.sumOf { it.durationMs }
        if (total <= MAX_DURATION_MS) return frames
        val scale = MAX_DURATION_MS.toDouble() / total.toDouble()
        return frames.map {
            it.copy(durationMs = max(MIN_FRAME_DURATION_MS, (it.durationMs * scale).roundToInt()))
        }
    }

    private fun buildMuxedWebp(
        frames: List<DecodedFrame>,
        lossless: Boolean,
        quality: Int
    ): ByteArray {
        val chunks = ArrayList<WebpFrameChunk>(frames.size)
        for (fr in frames) {
            val bbox = findAlphaBounds(fr.pixels, fr.width, fr.height)
            // Even-align frame origin as required by the WebP ANMF spec
            val fx = if (bbox != null) bbox[0] and 1.inv() else 0
            val fy = if (bbox != null) bbox[1] and 1.inv() else 0
            val fw = if (bbox != null) max(1, bbox[2] - fx) else 2
            val fh = if (bbox != null) max(1, bbox[3] - fy) else 2

            val subPixels = IntArray(fw * fh)
            for (y in 0 until fh) {
                System.arraycopy(fr.pixels, (fy + y) * fr.width + fx, subPixels, y * fw, fw)
            }
            val bmp = Bitmap.createBitmap(subPixels, fw, fh, Bitmap.Config.ARGB_8888)
            val singleWebp = compressSingleWebp(bmp, lossless, quality)
            bmp.recycle()

            val payload = extractFramePayloadChunks(singleWebp)
            chunks.add(WebpFrameChunk(fx, fy, fw, fh, fr.durationMs, payload))
        }
        return muxWebpFrames(CANVAS_SIZE, CANVAS_SIZE, chunks, loopCount = 0)
    }

    @Suppress("DEPRECATION")
    private fun compressSingleWebp(bmp: Bitmap, lossless: Boolean, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (lossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        bmp.compress(format, quality, out)
        return out.toByteArray()
    }

    /**
     * Extracts frame bitstream chunks (VP8L or ALPH+VP8 or VP8) from a single-frame RIFF WEBP file.
     */
    fun extractFramePayloadChunks(singleWebp: ByteArray): ByteArray {
        require(
            singleWebp.size >= 12 &&
                singleWebp.ascii(0, 4) == "RIFF" &&
                singleWebp.ascii(8, 4) == "WEBP"
        ) { "Invalid WebP container" }

        val out = ByteArrayOutputStream()
        var pos = 12
        while (pos + 8 <= singleWebp.size) {
            val tag = singleWebp.ascii(pos, 4)
            val size = readU32LE(singleWebp, pos + 4)
            val payloadStart = pos + 8
            val payloadEnd = payloadStart + size
            if (payloadEnd > singleWebp.size) break
            if (tag == "VP8L" || tag == "ALPH" || tag == "VP8 ") {
                out.write(singleWebp, pos, 8 + size)
                if ((size and 1) == 1) out.write(0)
            }
            pos = payloadEnd + (size and 1)
        }
        val result = out.toByteArray()
        require(result.isNotEmpty()) { "No frame bitstream chunk found in WebP" }
        return result
    }

    /**
     * Pure-Kotlin RIFF/VP8X/ANIM/ANMF muxer for animated WebP files.
     */
    fun muxWebpFrames(
        canvasWidth: Int,
        canvasHeight: Int,
        frames: List<WebpFrameChunk>,
        loopCount: Int = 0
    ): ByteArray {
        require(canvasWidth in 1..16777216 && canvasHeight in 1..16777216)
        require(frames.isNotEmpty())

        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))

        // VP8X chunk (10 bytes): alpha (0x10) | animation (0x02) = 0x12
        body.write("VP8X".toByteArray(Charsets.US_ASCII))
        writeU32LE(body, 10)
        body.write(0x12)
        body.write(0); body.write(0); body.write(0)
        writeU24LE(body, canvasWidth - 1)
        writeU24LE(body, canvasHeight - 1)

        // ANIM chunk (6 bytes): transparent bg + loop count (0 = infinite)
        body.write("ANIM".toByteArray(Charsets.US_ASCII))
        writeU32LE(body, 6)
        writeU32LE(body, 0)
        writeU16LE(body, loopCount)

        // ANMF chunks
        for (fr in frames) {
            val anmfSize = 16 + fr.payloadChunks.size
            body.write("ANMF".toByteArray(Charsets.US_ASCII))
            writeU32LE(body, anmfSize)
            writeU24LE(body, fr.x / 2)
            writeU24LE(body, fr.y / 2)
            writeU24LE(body, fr.width - 1)
            writeU24LE(body, fr.height - 1)
            writeU24LE(body, fr.durationMs.coerceAtLeast(MIN_FRAME_DURATION_MS))
            body.write(0x03) // Do not blend (bit 1) + dispose to background (bit 0)
            body.write(fr.payloadChunks)
            if ((anmfSize and 1) == 1) body.write(0)
        }

        val bodyBytes = body.toByteArray()
        val riff = ByteArrayOutputStream(8 + bodyBytes.size)
        riff.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeU32LE(riff, bodyBytes.size)
        riff.write(bodyBytes)
        return riff.toByteArray()
    }

    private fun findAlphaBounds(pixels: IntArray, w: Int, h: Int): IntArray? {
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val a = (pixels[row + x] ushr 24) and 0xFF
                if (a != 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX < minX) null else intArrayOf(minX, minY, maxX + 1, maxY + 1)
    }

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        String(this, offset, length, Charsets.US_ASCII)

    private fun readU32LE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16) or
            ((b[offset + 3].toInt() and 0xFF) shl 24)

    private fun writeU16LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeU24LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
    }

    private fun writeU32LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
}
