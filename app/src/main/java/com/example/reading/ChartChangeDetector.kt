package com.example.reading

import com.example.analysis.ChartRegion
import kotlin.math.abs

enum class ChartChangeType {
    NONE,              // Price tick, bid/ask wiggle, countdown timer, forming candle — IGNORE!
    NEW_CANDLE_CLOSED, // Right edge of closed candles updated
    PAN_ZOOM_OR_SWITCH // Historical closed-candle structure shifted/zoomed/switched
}

/**
 * Smart change detector that IGNORES:
 * - The rightmost forming candle (~9% left of price axis)
 * - Horizontal bid/ask/order lines
 * - Right price axis, live price tag, and countdown timer
 * - Top SELL/BUY buttons, toolbar, and top-left OHLC text
 * - Time axis and bottom navigation bar
 *
 * Only triggers re-analysis when a candle actually closes or the user pans/zooms/switches charts.
 */
class ChartChangeDetector {

    private var prevHistBuckets: IntArray? = null
    private var prevRightEdgeHash: Long = 0L
    private var prevChartWidth: Int = 0
    private var prevChartHeight: Int = 0
    private var prevBgLuma: Int = -1
    private var prevLastClosedCandleCount: Int = -1
    private var consecutiveLumaJumps: Int = 0

    private val numBuckets = 24

    fun detectChange(
        pixels: IntArray,
        width: Int,
        height: Int,
        region: ChartRegion,
        closedCandleCountHint: Int? = null
    ): ChartChangeType {
        if (!region.isValid || pixels.size < width * height) {
            return ChartChangeType.NONE
        }

        // Sample strictly inside the HISTORICAL closed-candle window:
        // Left: 2% into chart | Right: 85% of chartWidth (excludes forming candle & bid/ask tag!)
        // Top: below headerBottom + 16% of chartHeight so top notification banners never wipe drawings!
        // Bottom: 6px above time axis
        val scanLeft = (region.left + region.chartWidth * 0.02f).toInt().coerceIn(0, width - 1)
        val scanRight = (region.left + region.chartWidth * 0.85f).toInt().coerceIn(scanLeft + 24, width)
        val topIgnoreBand = (region.chartHeight * 0.16f).toInt()
        val scanTop = maxOf(region.headerBottom + 8, region.top + topIgnoreBand).coerceIn(0, height - 1)
        val scanBottom = (region.bottom - 6).coerceIn(scanTop + 32, height)
        val scanW = scanRight - scanLeft
        val scanH = scanBottom - scanTop
        if (scanW <= 24 || scanH <= 32) return ChartChangeType.NONE

        // Sample 3 spread-out background points (median) so a localized popup never triggers a theme jump!
        val l1 = pixelLuma(pixels[((scanTop + scanBottom) / 2) * width + (scanLeft + scanW / 4)])
        val l2 = pixelLuma(pixels[((scanTop + scanBottom) / 2) * width + (scanLeft + scanW / 2)])
        val l3 = pixelLuma(pixels[(scanBottom - scanH / 5).coerceIn(0, height - 1) * width + (scanLeft + (scanW * 3) / 4)])
        val bgLuma = listOf(l1, l2, l3).sorted()[1]

        // First count hue per row so we skip solid horizontal bid/ask lines completely!
        val rowSkipStep = 2
        val sampleH = (scanH + rowSkipStep - 1) / rowSkipStep
        val isBidAskRow = BooleanArray(sampleH)
        val rowLineThresh = (scanW / 4 * 0.30f).toInt().coerceAtLeast(18)

        for (si in 0 until sampleH) {
            val y = scanTop + si * rowSkipStep
            val rowOff = y * width
            var bull = 0
            var bear = 0
            var x = scanLeft
            while (x < scanRight) {
                val cls = CandlePixelReader.classifyCandlePixel(pixels[rowOff + x])
                if (cls == 1) bull++ else if (cls == 2) bear++
                x += 4
            }
            isBidAskRow[si] = bull >= rowLineThresh || bear >= rowLineThresh
        }

        // Build vertical-projection + center-of-mass signature across 24 horizontal buckets of CLOSED candles
        // Format: [bucket * 2] = chromatic pixel count, [bucket * 2 + 1] = avg normalized Y (0..100)
        val buckets = IntArray(numBuckets * 2)
        val bucketWidth = scanW.toFloat() / numBuckets
        var rightEdgeHash = 17L

        for (si in 0 until sampleH) {
            if (isBidAskRow[si]) continue
            val y = scanTop + si * rowSkipStep
            val rowOff = y * width
            val normY = ((y - scanTop) * 100) / scanH.coerceAtLeast(1)

            var x = scanLeft
            while (x < scanRight) {
                val cls = CandlePixelReader.classifyCandlePixel(pixels[rowOff + x])
                if (cls != 0) {
                    val b = (((x - scanLeft) / bucketWidth).toInt()).coerceIn(0, numBuckets - 1)
                    buckets[b * 2] += 1
                    buckets[b * 2 + 1] += normY
                    // Track the rightmost 20% of historical closed-candle zone for new-candle-close detection
                    if (b >= numBuckets - 4) {
                        rightEdgeHash = rightEdgeHash * 31L + (b * 131 + cls * 17 + normY)
                    }
                }
                x += 2
            }
        }

        // Normalize Y centers
        for (b in 0 until numBuckets) {
            val count = buckets[b * 2]
            if (count > 0) {
                buckets[b * 2 + 1] = buckets[b * 2 + 1] / count
            }
        }

        val prev = prevHistBuckets
        if (prev == null || prevChartWidth != region.chartWidth || prevChartHeight != region.chartHeight) {
            saveSnapshot(buckets, rightEdgeHash, region, bgLuma, closedCandleCountHint)
            return ChartChangeType.PAN_ZOOM_OR_SWITCH
        }

        // Significant sustained background shift (theme switch or leaving MT5 app).
        // Require 2 consecutive frames so a brief popup flash doesn't wipe drawings.
        if (prevBgLuma >= 0 && abs(bgLuma - prevBgLuma) > 55) {
            consecutiveLumaJumps++
            if (consecutiveLumaJumps >= 2) {
                consecutiveLumaJumps = 0
                saveSnapshot(buckets, rightEdgeHash, region, bgLuma, closedCandleCountHint)
                return ChartChangeType.PAN_ZOOM_OR_SWITCH
            }
            return ChartChangeType.NONE
        } else {
            consecutiveLumaJumps = 0
        }

        // Compare ONLY historical buckets (0 until numBuckets - 4) for pan/zoom/switch!
        var changedHistoricalBuckets = 0
        for (b in 0 until numBuckets - 4) {
            val countDiff = abs(buckets[b * 2] - prev[b * 2])
            val maxCount = maxOf(buckets[b * 2], prev[b * 2]).coerceAtLeast(1)
            val yDiff = abs(buckets[b * 2 + 1] - prev[b * 2 + 1])

            val significantCountChange = countDiff >= 6 && (countDiff.toFloat() / maxCount) >= 0.25f
            val significantYShift = buckets[b * 2] >= 4 && prev[b * 2] >= 4 && yDiff >= 6
            if (significantCountChange || significantYShift) {
                changedHistoricalBuckets++
            }
        }

        // Require >= 5 shifted buckets (ignores a small localized toast/popup covering 1-3 buckets)
        if (changedHistoricalBuckets >= 5) {
            saveSnapshot(buckets, rightEdgeHash, region, bgLuma, closedCandleCountHint)
            return ChartChangeType.PAN_ZOOM_OR_SWITCH
        }

        // Check right closed-candle edge for a newly closed candle (without counting tiny ticks)
        val closedCountChanged = closedCandleCountHint != null &&
            prevLastClosedCandleCount >= 0 &&
            closedCandleCountHint != prevLastClosedCandleCount

        var rightBucketShift = 0
        for (b in numBuckets - 4 until numBuckets) {
            val countDiff = abs(buckets[b * 2] - prev[b * 2])
            val maxCount = maxOf(buckets[b * 2], prev[b * 2]).coerceAtLeast(1)
            if (countDiff >= 5 && (countDiff.toFloat() / maxCount) >= 0.30f) {
                rightBucketShift++
            }
        }

        if (closedCountChanged || rightBucketShift >= 2) {
            saveSnapshot(buckets, rightEdgeHash, region, bgLuma, closedCandleCountHint)
            return ChartChangeType.NEW_CANDLE_CLOSED
        }

        return ChartChangeType.NONE
    }

    /**
     * Estimates horizontal shift (dx in px) when user slightly pans the chart so anchored drawings move cleanly.
     */
    fun estimateHorizontalShiftPx(
        prevAnchorX: Float,
        newAnchorX: Float
    ): Float = newAnchorX - prevAnchorX

    fun reset() {
        prevHistBuckets = null
        prevRightEdgeHash = 0L
        prevChartWidth = 0
        prevChartHeight = 0
        prevBgLuma = -1
        prevLastClosedCandleCount = -1
        consecutiveLumaJumps = 0
    }

    private fun pixelLuma(argb: Int): Int =
        (0.299 * ((argb shr 16) and 0xFF) +
            0.587 * ((argb shr 8) and 0xFF) +
            0.114 * (argb and 0xFF)).toInt()

    private fun saveSnapshot(
        buckets: IntArray,
        rightHash: Long,
        region: ChartRegion,
        bgLuma: Int,
        closedCount: Int?
    ) {
        prevHistBuckets = buckets
        prevRightEdgeHash = rightHash
        prevChartWidth = region.chartWidth
        prevChartHeight = region.chartHeight
        prevBgLuma = bgLuma
        if (closedCount != null) prevLastClosedCandleCount = closedCount
    }
}
