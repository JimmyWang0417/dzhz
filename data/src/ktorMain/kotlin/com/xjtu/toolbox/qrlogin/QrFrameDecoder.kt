package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.platform.qr.QrBitMatrix as BitMatrix
import com.xjtu.toolbox.platform.qr.QrDecoder
import com.xjtu.toolbox.platform.qr.QrDetector
import com.xjtu.toolbox.platform.qr.QrFinderPattern as FinderPattern
import com.xjtu.toolbox.platform.qr.QrFinderPatternFinder
import com.xjtu.toolbox.platform.qr.QrHybridBinarizer
import com.xjtu.toolbox.platform.qr.QrNotFoundException
import com.xjtu.toolbox.platform.qr.QrPlanarYuvLuminanceSource
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 一帧灰度图 → 二维码文本。复用共享的 Kotlin ZXing 移植和移动端定位块修复。
 */
object QrFrameDecoder {

    const val REPAIR_INTERVAL_MS = 300L

    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int, repair: Boolean = true): String? {
        if (width <= 0 || height <= 0 || rowStride < width ||
            (height - 1L) * rowStride + width > luma.size) return null
        val source = QrPlanarYuvLuminanceSource(luma, rowStride, height, 0, 0, width, height)
        val matrix = try {
            QrHybridBinarizer(source).blackMatrix()
        } catch (_: QrNotFoundException) {
            return null
        }
        decodeMatrix(matrix)?.let { return it }
        return if (repair) decodeWithRepairedFinder(matrix) else null
    }

    /** 同一路相机串行送帧。只在画幅变化时重建两块缓冲，连续出现的同一码只交付一次。 */
    internal class FrameReader {
        private var pixels = IntArray(0)
        private var luma = ByteArray(0)
        private var previous: String? = null

        fun read(width: Int, height: Int, repair: Boolean, fill: (IntArray) -> Unit): String? {
            val count = width.toLong() * height
            if (width <= 0 || height <= 0 || count > Int.MAX_VALUE) return null
            if (pixels.size != count.toInt()) {
                pixels = IntArray(count.toInt())
                luma = ByteArray(pixels.size)
            }
            fill(pixels)
            val text = decodeArgb(pixels, width, height, repair, luma)
            val fresh = text?.takeUnless { it == previous }
            previous = text
            return fresh
        }
    }

    fun decodeArgb(pixels: IntArray, width: Int, height: Int, repair: Boolean = true): String? {
        if (width <= 0 || height <= 0) return null
        if (pixels.size < width.toLong() * height) return null
        return decodeArgb(pixels, width, height, repair, ByteArray(width * height))
    }

    private fun decodeArgb(pixels: IntArray, width: Int, height: Int, repair: Boolean, luma: ByteArray): String? {
        return try {
            for (i in luma.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xff
                val g = (p shr 8) and 0xff
                val b = p and 0xff
                luma[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
            }
            decode(luma, width, width, height, repair)
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeMatrix(matrix: BitMatrix): String? = try {
        QrDecoder().decode(QrDetector(matrix).detect(tryHarder = true).bits)
    } catch (_: Exception) {
        null
    }

    private fun decodeWithRepairedFinder(matrix: BitMatrix): String? {
        val candidates = QrFinderPatternFinder(matrix).candidates()
        if (candidates.size < 2) return null
        val sorted = candidates.sortedByDescending { it.count }.take(MAX_CANDIDATES)
        var tries = 0
        for (i in sorted.indices) for (j in i + 1 until sorted.size) {
            val a = sorted[i]
            val b = sorted[j]
            val m = (a.estimatedModuleSize + b.estimatedModuleSize) / 2f
            if (abs(a.estimatedModuleSize - b.estimatedModuleSize) > m * 0.4f) continue
            val dist = hypot(b.x - a.x, b.y - a.y)
            if (dist < m * 12f) continue
            for (third in thirdCorners(a, b)) {
                if (tries++ >= MAX_TRIES) return null
                val patched = matrix.copy()
                if (!paintFinder(patched, third.first, third.second, m, a, b)) continue
                decodeMatrix(patched)?.let { return it }
            }
        }
        return null
    }

    internal fun thirdCorners(a: FinderPattern, b: FinderPattern): List<Pair<Float, Float>> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val out = mutableListOf<Pair<Float, Float>>()
        out += (a.x - dy) to (a.y + dx)
        out += (a.x + dy) to (a.y - dx)
        out += (b.x - dy) to (b.y + dx)
        out += (b.x + dy) to (b.y - dx)
        val mx = (a.x + b.x) / 2f
        val my = (a.y + b.y) / 2f
        out += (mx - dy / 2f) to (my + dx / 2f)
        out += (mx + dy / 2f) to (my - dx / 2f)
        return out
    }

    private fun paintFinder(matrix: BitMatrix, cx: Float, cy: Float, module: Float, a: FinderPattern, b: FinderPattern): Boolean {
        val half = 4.5f * module
        if (cx - half < 0 || cy - half < 0 || cx + half >= matrix.width || cy + half >= matrix.height) return false
        val len = hypot(b.x - a.x, b.y - a.y)
        var ux = (b.x - a.x) / len
        var uy = (b.y - a.y) / len
        if (isDiagonal(a, b, cx, cy)) {
            val rx = (ux - uy) / SQRT2
            val ry = (ux + uy) / SQRT2
            ux = rx; uy = ry
        }
        val vx = -uy
        val vy = ux
        val (fx, fy) = refineCenter(matrix, cx, cy, module, ux, uy, vx, vy)
        return paintAt(matrix, fx, fy, module, ux, uy, vx, vy)
    }

    private fun refineCenter(
        matrix: BitMatrix, cx: Float, cy: Float, module: Float,
        ux: Float, uy: Float, vx: Float, vy: Float,
    ): Pair<Float, Float> {
        val reach = (3f * module).roundToInt()
        val stepPx = max(1, (module / 4f).roundToInt())
        var best = Float.NEGATIVE_INFINITY
        var bestX = cx
        var bestY = cy
        var oy = -reach
        while (oy <= reach) {
            var ox = -reach
            while (ox <= reach) {
                val px = cx + ox
                val py = cy + oy
                var score = 0f
                for (si in -10..10) for (sj in -10..10) {
                    val du = si / 3f
                    val dv = sj / 3f
                    val ring = max(abs(du), abs(dv))
                    val want = when {
                        ring < 1.5f -> true
                        ring < 2.5f -> false
                        ring < 3.5f -> true
                        else -> continue
                    }
                    val x = (px + (du * ux + dv * vx) * module).toInt()
                    val y = (py + (du * uy + dv * vy) * module).toInt()
                    if (x < 0 || y < 0 || x >= matrix.width || y >= matrix.height) continue
                    if (matrix.get(x, y) == want) score += 1f
                }
                score -= (abs(ox) + abs(oy)) / (module * 8f)
                if (score > best) {
                    best = score
                    bestX = px
                    bestY = py
                }
                ox += stepPx
            }
            oy += stepPx
        }
        return bestX to bestY
    }

    private fun paintAt(
        matrix: BitMatrix, cx: Float, cy: Float, module: Float,
        ux: Float, uy: Float, vx: Float, vy: Float,
    ): Boolean {
        val half = 4.5f * module
        if (cx - half < 0 || cy - half < 0 || cx + half >= matrix.width || cy + half >= matrix.height) return false
        val r = (half * SQRT2).toInt() + 1
        for (y in (cy - r).toInt()..(cy + r).toInt()) {
            if (y < 0 || y >= matrix.height) continue
            for (x in (cx - r).toInt()..(cx + r).toInt()) {
                if (x < 0 || x >= matrix.width) continue
                val px = x + 0.5f - cx
                val py = y + 0.5f - cy
                val u = abs(px * ux + py * uy) / module
                val v = abs(px * vx + py * vy) / module
                val ring = max(u, v)
                when {
                    ring < 1.5f -> matrix.set(x, y)
                    ring < 2.5f -> matrix.unset(x, y)
                    ring < 3.5f -> matrix.set(x, y)
                    ring < 4.5f -> matrix.unset(x, y)
                }
            }
        }
        return true
    }

    private fun isDiagonal(a: FinderPattern, b: FinderPattern, cx: Float, cy: Float): Boolean {
        val mx = (a.x + b.x) / 2f
        val my = (a.y + b.y) / 2f
        val half = hypot(b.x - a.x, b.y - a.y) / 2f
        return abs(hypot(cx - mx, cy - my) - half) < half * 0.05f &&
            abs(hypot(cx - a.x, cy - a.y) - hypot(cx - b.x, cy - b.y)) < half * 0.05f
    }

    private const val SQRT2 = 1.4142135f
    private const val MAX_CANDIDATES = 6
    private const val MAX_TRIES = 36
}
