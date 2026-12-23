package dev.clawd.stickers.processor

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin vector pixel-art encoder for Telegram animated .tgs (gzipped Lottie JSON) stickers.
 * Specs: 512x512, 60 fps, <= 3 seconds (op <= 180), strictly < 64 KB compressed.
 * Uses 2D greedy rectangle merging per RGBA color and adaptive grid/frame fallback.
 */
object TgsEncoder {

    const val CANVAS_SIZE = 512
    const val FPS = 60
    const val MAX_FRAMES_OP = 180 // 3.0 seconds @ 60 fps
    const val TARGET_MAX_BYTES = 64_000

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int)

    fun encode(rawFrames: List<DecodedFrame>): ByteArray {
        require(rawFrames.isNotEmpty()) { "Cannot encode empty frame list to TGS" }

        val detectedGrid = detectGridDivisor(rawFrames[0])
        val nativeW = rawFrames[0].width / detectedGrid
        val nativeH = rawFrames[0].height / detectedGrid

        // Try native pixel grid first, then progressively smaller grids / frame strides if > 64 KB
        val gridCandidates = listOf(max(nativeW, nativeH), 48, 40, 32, 24, 16)
            .filter { it <= max(nativeW, nativeH) }
            .distinct()
        val strides = intArrayOf(1, 2, 3)

        var lastBytes = ByteArray(0)
        for (stride in strides) {
            val sampled = subsampleFrames(rawFrames, stride)
            for (maxDim in gridCandidates) {
                val targetW: Int
                val targetH: Int
                if (nativeW >= nativeH) {
                    targetW = maxDim
                    targetH = max(1, (nativeH * maxDim.toFloat() / nativeW).roundToInt())
                } else {
                    targetH = maxDim
                    targetW = max(1, (nativeW * maxDim.toFloat() / nativeH).roundToInt())
                }
                val json = buildLottieJson(sampled, targetW, targetH)
                val gz = gzipBest(json.toByteArray(Charsets.UTF_8))
                lastBytes = gz
                if (gz.size < TARGET_MAX_BYTES) return gz
            }
        }
        return lastBytes
    }

    fun detectGridDivisor(frame: DecodedFrame): Int {
        for (g in intArrayOf(12, 8, 4, 2)) {
            if (frame.width % g == 0 && frame.height % g == 0 && isExactBlockGrid(frame, g)) {
                return g
            }
        }
        return 1
    }

    private fun isExactBlockGrid(frame: DecodedFrame, block: Int): Boolean {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        var by = 0
        while (by < h) {
            var bx = 0
            while (bx < w) {
                val ref = px[by * w + bx]
                for (dy in 0 until block) {
                    val row = (by + dy) * w + bx
                    for (dx in 0 until block) {
                        if (px[row + dx] != ref) return false
                    }
                }
                bx += block
            }
            by += block
        }
        return true
    }

    private fun subsampleFrames(frames: List<DecodedFrame>, stride: Int): List<DecodedFrame> {
        if (stride <= 1 || frames.size <= 2) return frames
        val result = ArrayList<DecodedFrame>((frames.size + stride - 1) / stride)
        var i = 0
        while (i < frames.size) {
            var combinedDur = 0
            val end = min(frames.size, i + stride)
            for (j in i until end) {
                combinedDur += frames[j].durationMs
            }
            result.add(frames[i].copy(durationMs = combinedDur))
            i += stride
        }
        return result
    }

    private fun buildLottieJson(frames: List<DecodedFrame>, gw: Int, gh: Int): String {
        val is480 = frames[0].width == 480 && frames[0].height == 480
        val usable = if (is480) 480.0 else 512.0
        val scale = min(usable / gw, usable / gh)
        val offsetX = (CANVAS_SIZE - gw * scale) / 2.0
        val offsetY = (CANVAS_SIZE - gh * scale) / 2.0

        val totalMs = frames.sumOf { it.durationMs.coerceAtLeast(16) }
        val timeScale = min(1.0, 2950.0 / totalMs.toDouble())

        // Compute integer frame spans so total op <= 180
        val spans = IntArray(frames.size) { idx ->
            max(1, (frames[idx].durationMs * timeScale * FPS / 1000.0).roundToInt())
        }
        var sumSpans = spans.sum()
        if (sumSpans > MAX_FRAMES_OP) {
            val shrink = MAX_FRAMES_OP.toDouble() / sumSpans.toDouble()
            for (i in spans.indices) {
                spans[i] = max(1, (spans[i] * shrink).toInt())
            }
            sumSpans = spans.sum()
        }

        val sb = StringBuilder(32_768)
        sb.append("{\"tgs\":1,\"v\":\"5.5.2\",\"fr\":").append(FPS)
        sb.append(",\"ip\":0,\"op\":").append(max(2, sumSpans.coerceAtMost(MAX_FRAMES_OP)))
        sb.append(",\"w\":").append(CANVAS_SIZE).append(",\"h\":").append(CANVAS_SIZE)
        sb.append(",\"nm\":\"s\",\"ddd\":0,\"assets\":[],\"layers\":[")

        var curFrame = 0
        var layerCount = 0
        for (fi in frames.indices) {
            if (curFrame >= MAX_FRAMES_OP) break
            val span = spans[fi].coerceAtMost(MAX_FRAMES_OP - curFrame)
            if (span <= 0) continue

            val small = downsampleNearest(frames[fi], gw, gh)
            val rectsByColor = greedyMergeRects(small, gw, gh)

            if (layerCount > 0) sb.append(',')
            layerCount++

            sb.append("{\"ddd\":0,\"ind\":").append(layerCount)
            sb.append(",\"ty\":4,\"nm\":\"f").append(fi).append("\",\"sr\":1")
            sb.append(",\"ks\":{\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":0,\"k\":0},")
            sb.append("\"p\":{\"a\":0,\"k\":[0,0,0]},\"a\":{\"a\":0,\"k\":[0,0,0]},")
            sb.append("\"s\":{\"a\":0,\"k\":[100,100,100]}},\"ao\":0,\"shapes\":[")

            var firstGroup = true
            for ((argb, rects) in rectsByColor) {
                if (!firstGroup) sb.append(',')
                firstGroup = false
                val a = (argb ushr 24) and 0xFF
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF

                sb.append("{\"ty\":\"gr\",\"it\":[")
                for (rect in rects) {
                    val rw = fmt(rect.w * scale)
                    val rh = fmt(rect.h * scale)
                    val cx = fmt(offsetX + (rect.x + rect.w * 0.5) * scale)
                    val cy = fmt(offsetY + (rect.y + rect.h * 0.5) * scale)
                    sb.append("{\"ty\":\"rc\",\"d\":1,\"s\":{\"a\":0,\"k\":[").append(rw).append(',').append(rh)
                    sb.append("]},\"p\":{\"a\":0,\"k\":[").append(cx).append(',').append(cy)
                    sb.append("]},\"r\":{\"a\":0,\"k\":0}},")
                }
                sb.append("{\"ty\":\"fl\",\"c\":{\"a\":0,\"k\":[")
                sb.append(fmt3(r / 255.0)).append(',')
                sb.append(fmt3(g / 255.0)).append(',')
                sb.append(fmt3(b / 255.0)).append(",1]},\"o\":{\"a\":0,\"k\":")
                sb.append(fmt(a * 100.0 / 255.0)).append("},\"r\":1},")
                sb.append("{\"ty\":\"tr\",\"p\":{\"a\":0,\"k\":[0,0]},\"a\":{\"a\":0,\"k\":[0,0]},")
                sb.append("\"s\":{\"a\":0,\"k\":[100,100]},\"r\":{\"a\":0,\"k\":0},\"o\":{\"a\":0,\"k\":100}}]}")
            }

            sb.append("],\"ip\":").append(curFrame)
            sb.append(",\"op\":").append(curFrame + span)
            sb.append(",\"st\":0}")
            curFrame += span
        }

        sb.append("]}")
        return sb.toString()
    }

    private fun downsampleNearest(frame: DecodedFrame, gw: Int, gh: Int): IntArray {
        val out = IntArray(gw * gh)
        for (y in 0 until gh) {
            val sy = (y * frame.height) / gh
            val srcRow = sy * frame.width
            val dstRow = y * gw
            for (x in 0 until gw) {
                val sx = (x * frame.width) / gw
                out[dstRow + x] = frame.pixels[srcRow + sx]
            }
        }
        return out
    }

    private fun greedyMergeRects(pixels: IntArray, w: Int, h: Int): LinkedHashMap<Int, MutableList<Rect>> {
        val visited = BooleanArray(w * h)
        val byColor = LinkedHashMap<Int, MutableList<Rect>>()

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val idx = rowOff + x
                if (visited[idx]) continue
                val color = pixels[idx]
                if ((color ushr 24) and 0xFF == 0) continue

                // Expand right
                var rw = 1
                while (x + rw < w && !visited[rowOff + x + rw] && pixels[rowOff + x + rw] == color) {
                    rw++
                }

                // Expand down while entire span matches
                var rh = 1
                outer@ while (y + rh < h) {
                    val nextRow = (y + rh) * w
                    for (dx in 0 until rw) {
                        val ni = nextRow + x + dx
                        if (visited[ni] || pixels[ni] != color) break@outer
                    }
                    rh++
                }

                for (dy in 0 until rh) {
                    val rOff = (y + dy) * w
                    for (dx in 0 until rw) {
                        visited[rOff + x + dx] = true
                    }
                }

                byColor.getOrPut(color) { ArrayList() }.add(Rect(x, y, rw, rh))
            }
        }
        return byColor
    }

    private fun gzipBest(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        object : GZIPOutputStream(out) {
            init {
                def.setLevel(Deflater.BEST_COMPRESSION)
            }
        }.use { gz ->
            gz.write(bytes)
        }
        return out.toByteArray()
    }

    private fun fmt(v: Double): String {
        val rounded = (v * 10.0).roundToInt() / 10.0
        return if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }

    private fun fmt3(v: Double): String {
        val rounded = (v * 100.0).roundToInt() / 100.0
        return if (rounded == 0.0 || rounded == 1.0) {
            rounded.toInt().toString()
        } else {
            String.format(Locale.US, "%.2f", rounded)
        }
    }
}
