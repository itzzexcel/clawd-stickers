package dev.clawd.stickers.processor

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

data class DecodedFrame(
    val width: Int,
    val height: Int,
    val pixels: IntArray, // ARGB_8888
    val durationMs: Int
)

/**
 * Self-contained pure-Kotlin GIF87a/GIF89a decoder supporting global/local color tables,
 * LZW decoding (2..12 bit codes), interlacing, transparency, and disposal methods 0..3.
 */
object GifDecoder {

    private const val MAX_STACK = 4096
    private const val DEFAULT_DELAY_MS = 100

    fun decodeFile(file: File): List<DecodedFrame> = decode(file.readBytes())

    fun decode(data: ByteArray): List<DecodedFrame> {
        val reader = ByteReader(data)
        if (data.size < 13) throw IOException("GIF too short")

        val header = buildString(6) {
            repeat(6) { append(reader.readU8().toChar()) }
        }
        if (header != "GIF87a" && header != "GIF89a") {
            throw IOException("Unsupported GIF header: $header")
        }

        val screenW = reader.readU16LE()
        val screenH = reader.readU16LE()
        val packed = reader.readU8()
        reader.readU8() // bgColorIndex
        reader.readU8() // pixelAspectRatio

        val hasGct = (packed and 0x80) != 0
        val gctSize = if (hasGct) 1 shl ((packed and 0x07) + 1) else 0
        val globalColorTable = if (hasGct) readColorTable(reader, gctSize) else IntArray(0)

        val canvas = IntArray(screenW * screenH)
        var prevCanvas: IntArray? = null

        var disposalMethod = 0
        var hasTransparency = false
        var transparentIndex = 0
        var delayCs = 0

        val frames = ArrayList<DecodedFrame>()

        while (!reader.isAtEnd()) {
            when (val blockId = reader.readU8()) {
                0x21 -> { // Extension block
                    val label = reader.readU8()
                    if (label == 0xF9) { // Graphic Control Extension
                        val blockSize = reader.readU8()
                        if (blockSize == 4) {
                            val gcePacked = reader.readU8()
                            disposalMethod = (gcePacked shr 2) and 0x07
                            hasTransparency = (gcePacked and 0x01) != 0
                            delayCs = reader.readU16LE()
                            transparentIndex = reader.readU8()
                            reader.readU8() // terminator
                        } else {
                            repeat(blockSize) { reader.readU8() }
                            skipSubBlocks(reader)
                        }
                    } else {
                        skipSubBlocks(reader)
                    }
                }

                0x2C -> { // Image Descriptor
                    val ix = reader.readU16LE()
                    val iy = reader.readU16LE()
                    val iw = reader.readU16LE()
                    val ih = reader.readU16LE()
                    val imgPacked = reader.readU8()
                    val hasLct = (imgPacked and 0x80) != 0
                    val interlaced = (imgPacked and 0x40) != 0
                    val colorTable = if (hasLct) {
                        val lctSize = 1 shl ((imgPacked and 0x07) + 1)
                        readColorTable(reader, lctSize)
                    } else {
                        globalColorTable
                    }

                    val minCodeSize = reader.readU8()
                    val compressed = readSubBlocks(reader)
                    val indices = decodeLzw(compressed, minCodeSize, iw * ih)

                    if (disposalMethod == 3) {
                        prevCanvas = canvas.copyOf()
                    }

                    paintFrame(
                        canvas = canvas,
                        canvasW = screenW,
                        canvasH = screenH,
                        ix = ix,
                        iy = iy,
                        iw = iw,
                        ih = ih,
                        indices = indices,
                        colorTable = colorTable,
                        interlaced = interlaced,
                        hasTransparency = hasTransparency,
                        transparentIndex = transparentIndex
                    )

                    val durationMs = if (delayCs <= 0) DEFAULT_DELAY_MS else delayCs * 10
                    frames.add(
                        DecodedFrame(
                            width = screenW,
                            height = screenH,
                            pixels = canvas.copyOf(),
                            durationMs = durationMs
                        )
                    )

                    // Apply disposal method for subsequent frame
                    when (disposalMethod) {
                        2 -> { // Restore to background (transparent)
                            val yEnd = (iy + ih).coerceAtMost(screenH)
                            val xEnd = (ix + iw).coerceAtMost(screenW)
                            for (y in iy.coerceAtLeast(0) until yEnd) {
                                val row = y * screenW
                                for (x in ix.coerceAtLeast(0) until xEnd) {
                                    canvas[row + x] = 0
                                }
                            }
                        }
                        3 -> { // Restore to previous
                            val saved = prevCanvas
                            if (saved != null) {
                                System.arraycopy(saved, 0, canvas, 0, canvas.size)
                            }
                        }
                    }

                    // Reset GCE state
                    disposalMethod = 0
                    hasTransparency = false
                    transparentIndex = 0
                    delayCs = 0
                    prevCanvas = null
                }

                0x3B -> break // Trailer
                0x00 -> continue // Padding
                else -> break
            }
        }

        return frames
    }

    private fun readColorTable(reader: ByteReader, size: Int): IntArray {
        val table = IntArray(size)
        for (i in 0 until size) {
            val r = reader.readU8()
            val g = reader.readU8()
            val b = reader.readU8()
            table[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return table
    }

    private fun skipSubBlocks(reader: ByteReader) {
        while (!reader.isAtEnd()) {
            val len = reader.readU8()
            if (len == 0) return
            reader.skip(len)
        }
    }

    private fun readSubBlocks(reader: ByteReader): ByteArray {
        val out = ByteArrayOutputStream()
        while (!reader.isAtEnd()) {
            val len = reader.readU8()
            if (len == 0) break
            val chunk = reader.readBytes(len)
            out.write(chunk)
        }
        return out.toByteArray()
    }

    private fun paintFrame(
        canvas: IntArray,
        canvasW: Int,
        canvasH: Int,
        ix: Int,
        iy: Int,
        iw: Int,
        ih: Int,
        indices: ByteArray,
        colorTable: IntArray,
        interlaced: Boolean,
        hasTransparency: Boolean,
        transparentIndex: Int
    ) {
        var pass = 1
        var inc = 8
        var iline = 0
        for (row in 0 until ih) {
            var line = row
            if (interlaced) {
                if (iline >= ih) {
                    pass++
                    when (pass) {
                        2 -> iline = 4
                        3 -> {
                            iline = 2
                            inc = 4
                        }
                        4 -> {
                            iline = 1
                            inc = 2
                        }
                    }
                }
                line = iline
                iline += inc
            }
            val dy = iy + line
            if (dy < 0 || dy >= canvasH) continue
            val dstRow = dy * canvasW
            val srcRow = row * iw
            for (col in 0 until iw) {
                val dx = ix + col
                if (dx < 0 || dx >= canvasW) continue
                val colorIdx = indices[srcRow + col].toInt() and 0xFF
                if (hasTransparency && colorIdx == transparentIndex) continue
                if (colorIdx < colorTable.size) {
                    canvas[dstRow + dx] = colorTable[colorIdx]
                }
            }
        }
    }

    private fun decodeLzw(data: ByteArray, minCodeSize: Int, pixelCount: Int): ByteArray {
        val out = ByteArray(pixelCount)
        if (pixelCount == 0 || minCodeSize !in 2..11) return out

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        var available = eoiCode + 1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1

        val prefix = IntArray(MAX_STACK)
        val suffix = IntArray(MAX_STACK)
        val pixelStack = IntArray(MAX_STACK + 1)

        for (code in 0 until clearCode) {
            prefix[code] = 0
            suffix[code] = code
        }

        var bitPos = 0
        val totalBits = data.size * 8

        fun readCode(): Int {
            if (bitPos + codeSize > totalBits) return eoiCode
            var value = 0
            for (b in 0 until codeSize) {
                val byteIdx = (bitPos + b) ushr 3
                val bitIdx = (bitPos + b) and 7
                val bit = (data[byteIdx].toInt() ushr bitIdx) and 1
                value = value or (bit shl b)
            }
            bitPos += codeSize
            return value
        }

        var oldCode = -1
        var first = 0
        var top = 0
        var outPos = 0

        while (outPos < pixelCount) {
            if (top == 0) {
                var code = readCode()
                if (code == eoiCode) break
                if (code == clearCode) {
                    codeSize = minCodeSize + 1
                    codeMask = (1 shl codeSize) - 1
                    available = eoiCode + 1
                    oldCode = -1
                    continue
                }
                if (oldCode == -1) {
                    if (code >= available) break
                    pixelStack[top++] = suffix[code]
                    oldCode = code
                    first = code
                } else {
                    val inCode = code
                    if (code == available) {
                        pixelStack[top++] = first
                        code = oldCode
                    } else if (code > available) {
                        break
                    }
                    while (code >= clearCode) {
                        if (top >= pixelStack.size) break
                        pixelStack[top++] = suffix[code]
                        code = prefix[code]
                    }
                    first = suffix[code] and 0xFF
                    if (top < pixelStack.size) {
                        pixelStack[top++] = first
                    }
                    if (available < MAX_STACK) {
                        prefix[available] = oldCode
                        suffix[available] = first
                        available++
                        if (available > codeMask && codeSize < 12) {
                            codeSize++
                            codeMask = (1 shl codeSize) - 1
                        }
                    }
                    oldCode = inCode
                }
            }
            top--
            out[outPos++] = pixelStack[top].toByte()
        }

        return out
    }

    private class ByteReader(private val data: ByteArray) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= data.size

        fun readU8(): Int {
            if (pos >= data.size) return 0
            return data[pos++].toInt() and 0xFF
        }

        fun readU16LE(): Int {
            val lo = readU8()
            val hi = readU8()
            return lo or (hi shl 8)
        }

        fun skip(count: Int) {
            pos = (pos + count).coerceAtMost(data.size)
        }

        fun readBytes(count: Int): ByteArray {
            val actual = count.coerceAtMost((data.size - pos).coerceAtLeast(0))
            val out = data.copyOfRange(pos, pos + actual)
            pos += actual
            return out
        }
    }
}
