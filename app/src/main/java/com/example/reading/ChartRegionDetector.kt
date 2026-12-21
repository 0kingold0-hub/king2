package com.example.reading

import com.example.analysis.ChartRegion
import kotlin.math.abs

/**
 * Detects the active MetaTrader 5 chart bounding box from raw ARGB pixels,
 * excluding top toolbar & blue SELL/BUY buttons, right price axis, time axis, and bottom bar.
 * Works on both light (white) and dark MT5 chart themes.
 */
object ChartRegionDetector {

    fun detect(pixels: IntArray, width: Int, height: Int): ChartRegion? {
        if (width < 240 || height < 320 || pixels.size < width * height) return null

        // Sample the middle-center area (where MT5 chart background dominates) to get bg RGB
        val bgSamplesR = mutableListOf<Int>()
        val bgSamplesG = mutableListOf<Int>()
        val bgSamplesB = mutableListOf<Int>()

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
                bgSamplesR.add((c shr 16) and 0xFF)
                bgSamplesG.add((c shr 8) and 0xFF)
                bgSamplesB.add(c and 0xFF)
                x += stepX
            }
            y += stepY
        }

        if (bgSamplesR.isEmpty()) return null
        bgSamplesR.sort()
        bgSamplesG.sort()
        bgSamplesB.sort()

        val bgR = bgSamplesR[bgSamplesR.size / 2]
        val bgG = bgSamplesG[bgSamplesG.size / 2]
        val bgB = bgSamplesB[bgSamplesB.size / 2]
        val bgLuma = 0.299 * bgR + 0.587 * bgG + 0.114 * bgB
        val isDarkChart = bgLuma < 105.0

        // Find top boundary below SELL/BUY bar (scan down from 12% to 32% looking for sustained chart bg rows)
        val topScanStart = (height * 0.10f).toInt()
        val topScanEnd = (height * 0.32f).toInt()
        val midXStart = (width * 0.08f).toInt()
        val midXEnd = (width * 0.78f).toInt()

        var chartTop = (height * 0.16f).toInt()
        // First skip any strong saturated blue SELL/BUY bar row
        var lastChromeRow = topScanStart
        for (row in topScanStart until topScanEnd) {
            if (isSellBuyBlueRow(pixels, width, row, midXStart, midXEnd)) {
                lastChromeRow = row
            }
        }
        val bgSearchStart = (lastChromeRow + 4).coerceAtMost(topScanEnd)
        var consecutiveBgRows = 0
        for (row in bgSearchStart until (height * 0.40f).toInt()) {
            val matchRatio = rowBgMatchRatio(pixels, width, row, midXStart, midXEnd, bgR, bgG, bgB)
            if (matchRatio >= 0.72f) {
                consecutiveBgRows++
                if (consecutiveBgRows >= 4) {
                    chartTop = (row - 3).coerceAtLeast(bgSearchStart)
                    break
                }
            } else {
                consecutiveBgRows = 0
            }
        }

        // Find bottom boundary above time axis & bottom nav bar
        // Scan upward from 87% height to find where uniform chart bg stops above the time labels
        val botScanStart = (height * 0.87f).toInt().coerceAtMost(height - 1)
        val botScanEnd = (height * 0.65f).toInt()
        var chartBottom = (height * 0.83f).toInt()

        var seenTimeAxisDivider = false
        for (row in botScanStart downTo botScanEnd) {
            val matchRatio = rowBgMatchRatio(pixels, width, row, midXStart, midXEnd, bgR, bgG, bgB)
            // Bottom nav bar / time text rows have lower uniform background ratio
            if (!seenTimeAxisDivider && matchRatio >= 0.86f) {
                // Verify a few rows above are also cleanly chart bg (not blank gap between bottom bar and time text)
                val above = (row - 10).coerceAtLeast(botScanEnd)
                val aboveRatio = rowBgMatchRatio(pixels, width, above, midXStart, midXEnd, bgR, bgG, bgB)
                val below = (row + 10).coerceAtMost(height - 1)
                val belowRatio = rowBgMatchRatio(pixels, width, below, midXStart, midXEnd, bgR, bgG, bgB)
                if (aboveRatio >= 0.72f && belowRatio < 0.86f) {
                    chartBottom = row - 2
                    seenTimeAxisDivider = true
                    break
                }
            }
        }

        // If divider detection missed, detect the row where the right-axis horizontal border ends
        if (!seenTimeAxisDivider) {
            for (row in (height * 0.84f).toInt() downTo (height * 0.72f).toInt()) {
                val bgRatio = rowBgMatchRatio(pixels, width, row, midXStart, midXEnd, bgR, bgG, bgB)
                if (bgRatio >= 0.82f) {
                    chartBottom = row - 2
                    break
                }
            }
        }

        // Detect right price axis vertical column (`priceAxisLeft`)
        // Scan right-side columns from 74% to 97% looking for price text ink block start
        val axisScanLeft = (width * 0.73f).toInt()
        val axisScanRight = (width * 0.99f).toInt()
        val sampleTop = (chartTop + (chartBottom - chartTop) * 0.08f).toInt()
        val sampleBot = (chartBottom - (chartBottom - chartTop) * 0.08f).toInt()

        var priceAxisLeft = (width * 0.835f).toInt()

        // First look for a crisp vertical axis divider line
        var bestLineCol = -1
        var bestLineScore = 0f
        for (col in (width * 0.76f).toInt() until (width * 0.90f).toInt()) {
            var nonBgCount = 0
            var total = 0
            var r = sampleTop
            while (r < sampleBot) {
                val c = pixels[r * width + col]
                if (!isBgColor(c, bgR, bgG, bgB, tol = 18)) {
                    nonBgCount++
                }
                total++
                r += 3
            }
            val ratio = if (total > 0) nonBgCount.toFloat() / total else 0f
            if (ratio > bestLineScore && ratio >= 0.55f) {
                bestLineScore = ratio
                bestLineCol = col
            }
        }

        if (bestLineCol > 0) {
            priceAxisLeft = bestLineCol - 4
        } else {
            // Fall back to detecting the left edge of the numeric price label ink cluster
            val colInk = FloatArray(axisScanRight - axisScanLeft)
            for (i in colInk.indices) {
                val col = axisScanLeft + i
                var ink = 0
                var total = 0
                var r = sampleTop
                while (r < sampleBot) {
                    val c = pixels[r * width + col]
                    if (!isBgColor(c, bgR, bgG, bgB, tol = 32)) {
                        ink++
                    }
                    total++
                    r += 3
                }
                colInk[i] = if (total > 0) ink.toFloat() / total else 0f
            }

            // Walk rightward from 76% to find the sustained start of right-axis digits
            for (i in 0 until colInk.size - 8) {
                val hasInk = colInk[i] >= 0.05f && colInk[i + 2] >= 0.06f && colInk[i + 5] >= 0.06f
                val precededByBlank = i < 4 || (colInk[i - 2] < 0.03f && colInk[i - 1] < 0.04f)
                if (hasInk && precededByBlank) {
                    priceAxisLeft = (axisScanLeft + i - 6).coerceIn(
                        (width * 0.74f).toInt(),
                        (width * 0.90f).toInt()
                    )
                    break
                }
            }
        }

        val headerHeight = ((chartBottom - chartTop) * 0.075f).toInt().coerceIn(48, 150)

        val region = ChartRegion(
            left = 0,
            top = chartTop,
            right = width,
            bottom = chartBottom,
            priceAxisLeft = priceAxisLeft,
            priceAxisRight = width,
            headerBottom = (chartTop + headerHeight).coerceAtMost(chartBottom),
            isDarkChart = isDarkChart
        )
        return if (region.isValid) region else null
    }

    private fun isSellBuyBlueRow(
        pixels: IntArray,
        width: Int,
        row: Int,
        xStart: Int,
        xEnd: Int
    ): Boolean {
        val rowOffset = row * width
        var blueCount = 0
        var total = 0
        var x = xStart
        while (x < xEnd) {
            val c = pixels[rowOffset + x]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            // MT5 SELL/BUY buttons are strong saturated blue (around #2196F3 / #1976D2)
            if (b > 170 && b > r + 70 && g > r + 20) {
                blueCount++
            }
            total++
            x += 4
        }
        return total > 0 && blueCount.toFloat() / total >= 0.14f
    }

    private fun rowBgMatchRatio(
        pixels: IntArray,
        width: Int,
        row: Int,
        xStart: Int,
        xEnd: Int,
        bgR: Int,
        bgG: Int,
        bgB: Int
    ): Float {
        val rowOffset = row * width
        var match = 0
        var total = 0
        var x = xStart
        while (x < xEnd) {
            if (isBgColor(pixels[rowOffset + x], bgR, bgG, bgB, tol = 22)) {
                match++
            }
            total++
            x += 4
        }
        return if (total > 0) match.toFloat() / total else 0f
    }

    private fun isBgColor(argb: Int, bgR: Int, bgG: Int, bgB: Int, tol: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return abs(r - bgR) <= tol && abs(g - bgG) <= tol && abs(b - bgB) <= tol
    }
}
