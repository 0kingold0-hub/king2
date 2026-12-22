package com.example.reading

import kotlin.math.abs

data class MaskRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isValid: Boolean get() = width > 0 && height > 0
}

data class ChartBackgroundSample(
    val argb: Int,
    val r: Int,
    val g: Int,
    val b: Int,
    val luma: Double,
    val isDarkChart: Boolean
)

/**
 * Pure pixel helper for:
 * 1. Detecting MT5 light vs dark theme automatically.
 * 2. Detecting whether our own floating bubble is inside the MediaProjection frame
 *    (distinguishing single-app MT5 capture vs whole-screen capture).
 * 3. Masking our own overlay pixels out of the analysis array without ever hiding the overlay.
 * 4. Inverting dark-theme OCR strips to black-on-white so ML Kit reads prices accurately.
 */
object OverlayPixelMasker {

    const val DARK_LUMA_THRESHOLD = 105.0

    fun sampleChartBackground(pixels: IntArray, width: Int, height: Int): ChartBackgroundSample? {
        if (width < 40 || height < 40 || pixels.size < width * height) return null

        val rs = ArrayList<Int>(600)
        val gs = ArrayList<Int>(600)
        val bs = ArrayList<Int>(600)

        val sxStart = (width * 0.25f).toInt()
        val sxEnd = (width * 0.72f).toInt()
        val syStart = (height * 0.30f).toInt()
        val syEnd = (height * 0.68f).toInt()
        val stepX = ((sxEnd - sxStart) / 24).coerceAtLeast(1)
        val stepY = ((syEnd - syStart) / 24).coerceAtLeast(1)

        var y = syStart
        while (y < syEnd) {
            val rowOffset = y * width
            var x = sxStart
            while (x < sxEnd) {
                val c = pixels[rowOffset + x]
                rs.add((c shr 16) and 0xFF)
                gs.add((c shr 8) and 0xFF)
                bs.add(c and 0xFF)
                x += stepX
            }
            y += stepY
        }

        if (rs.isEmpty()) return null
        rs.sort()
        gs.sort()
        bs.sort()

        val r = rs[rs.size / 2]
        val g = gs[gs.size / 2]
        val b = bs[bs.size / 2]
        val luma = 0.299 * r + 0.587 * g + 0.114 * b
        val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return ChartBackgroundSample(
            argb = argb,
            r = r,
            g = g,
            b = b,
            luma = luma,
            isDarkChart = luma < DARK_LUMA_THRESHOLD
        )
    }

    /**
     * Checks whether the floating bubble overlay appears at its known screen coordinates
     * inside the captured frame.
     * - If false -> single-app MT5 capture (clean, overlay is excluded by Android).
     * - If true  -> whole-screen capture (overlay is visible in the frame and must be masked).
     */
    fun isOverlayBubbleVisibleInFrame(
        pixels: IntArray,
        width: Int,
        height: Int,
        bubbleRect: MaskRect,
        expectedBgRgb: Int,
        expectedBorderRgb: Int,
        tol: Int = 22
    ): Boolean {
        if (!bubbleRect.isValid || pixels.size < width * height) return false
        val l = bubbleRect.left.coerceIn(0, width - 1)
        val t = bubbleRect.top.coerceIn(0, height - 1)
        val r = bubbleRect.right.coerceIn(l + 1, width)
        val b = bubbleRect.bottom.coerceIn(t + 1, height)
        if (r - l < 24 || b - t < 18) return false

        val insetX = ((r - l) * 0.20f).toInt().coerceAtLeast(4)
        val insetY = ((b - t) * 0.28f).toInt().coerceAtLeast(4)

        var bgMatched = 0
        var bgTotal = 0
        val samplePtsY = listOf(t + insetY, (t + b) / 2, b - insetY)
        val stepX = ((r - l - 2 * insetX) / 8).coerceAtLeast(1)

        for (sy in samplePtsY) {
            if (sy !in 0 until height) continue
            val rowOff = sy * width
            var sx = l + insetX
            while (sx <= r - insetX) {
                if (sx in 0 until width) {
                    if (isColorNear(pixels[rowOff + sx], expectedBgRgb, tol)) bgMatched++
                    bgTotal++
                }
                sx += stepX
            }
        }

        // Check distinctive top/bottom edge border pixels so a black MT5 chart doesn't false-positive.
        var borderMatched = 0
        var borderTotal = 0
        val edgeRows = listOf(t, t + 1, b - 2, b - 1).filter { it in 0 until height }
        val bxStart = l + ((r - l) * 0.25f).toInt()
        val bxEnd = r - ((r - l) * 0.25f).toInt()
        val bStep = ((bxEnd - bxStart) / 10).coerceAtLeast(1)
        for (ey in edgeRows) {
            val rowOff = ey * width
            var bx = bxStart
            while (bx <= bxEnd) {
                if (bx in 0 until width) {
                    if (isColorNear(pixels[rowOff + bx], expectedBorderRgb, tol + 16)) {
                        borderMatched++
                    }
                    borderTotal++
                }
                bx += bStep
            }
        }

        if (bgTotal == 0 || borderTotal == 0) return false
        val bgRatio = bgMatched.toFloat() / bgTotal
        val borderRatio = borderMatched.toFloat() / borderTotal
        return bgRatio >= 0.45f && borderRatio >= 0.25f
    }

    /**
     * Fills the specified rectangle with the chart median background color.
     */
    fun maskRect(
        pixels: IntArray,
        width: Int,
        height: Int,
        rect: MaskRect,
        fillArgb: Int,
        paddingPx: Int = 2
    ) {
        if (!rect.isValid || pixels.size < width * height) return
        val l = (rect.left - paddingPx).coerceIn(0, width)
        val t = (rect.top - paddingPx).coerceIn(0, height)
        val r = (rect.right + paddingPx).coerceIn(0, width)
        val b = (rect.bottom + paddingPx).coerceIn(0, height)
        if (r <= l || b <= t) return

        for (y in t until b) {
            val rowOff = y * width
            for (x in l until r) {
                pixels[rowOff + x] = fillArgb
            }
        }
    }

    fun maskRects(
        pixels: IntArray,
        width: Int,
        height: Int,
        rects: List<MaskRect>,
        fillArgb: Int,
        paddingPx: Int = 2
    ) {
        for (rect in rects) {
            maskRect(pixels, width, height, rect, fillArgb, paddingPx)
        }
    }

    /**
     * Converts dark-background OCR strip pixels (white/gray text on black) into high-contrast
     * dark text on a white background in-place so ML Kit Latin OCR reads prices reliably.
     */
    fun invertPixelsForDarkOcr(pixels: IntArray) {
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val luma = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
            // Invert and stretch contrast slightly so faint gray axis ticks become crisp black digits
            val inv = 255 - luma
            val boosted = when {
                inv >= 210 -> 255
                inv <= 115 -> (inv * 0.55).toInt()
                else -> ((inv - 115) * 255 / 95).coerceIn(0, 255)
            }
            pixels[i] = (0xFF shl 24) or (boosted shl 16) or (boosted shl 8) or boosted
        }
    }

    private fun isColorNear(argb: Int, targetRgb: Int, tol: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val tr = (targetRgb shr 16) and 0xFF
        val tg = (targetRgb shr 8) and 0xFF
        val tb = targetRgb and 0xFF
        return abs(r - tr) <= tol && abs(g - tg) <= tol && abs(b - tb) <= tol
    }
}
