package com.example.reading

import com.example.analysis.ChartRegion
import com.example.analysis.RawCandlePixel
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts individual bullish (teal/green) and bearish (red) candles from MT5 chart pixels.
 * Ignores dashed period separators, horizontal bid/ask lines, top-left OHLC text,
 * and excludes the rightmost forming candle.
 */
object CandlePixelReader {

    private const val COLOR_NONE = 0
    private const val COLOR_BULL = 1
    private const val COLOR_BEAR = 2

    fun readClosedCandles(
        pixels: IntArray,
        width: Int,
        height: Int,
        region: ChartRegion,
        excludeFormingCandle: Boolean = true
    ): List<RawCandlePixel> {
        if (!region.isValid || pixels.size < width * height) return emptyList()

        val scanLeft = region.left + 2
        val scanRight = (region.priceAxisLeft - 6).coerceAtLeast(scanLeft + 1)
        val scanTop = region.top + 4
        val scanBottom = (region.bottom - 4).coerceAtLeast(scanTop + 1)
        val scanW = scanRight - scanLeft
        val scanH = scanBottom - scanTop
        if (scanW <= 20 || scanH <= 40) return emptyList()

        // Top-left header text region to mask out ("BTCUSDm M5 / OHLC ...")
        val headerRight = scanLeft + (scanW * 0.65f).toInt()
        val headerBottom = region.headerBottom.coerceIn(scanTop, scanBottom)

        // Build compact color class mask: 0=none, 1=bull(teal), 2=bear(red)
        val mask = ByteArray(scanW * scanH)
        val bullRowCounts = IntArray(scanH)
        val bearRowCounts = IntArray(scanH)

        for (ry in 0 until scanH) {
            val y = scanTop + ry
            val rowOffset = y * width
            val maskRowOffset = ry * scanW
            var bullInRow = 0
            var bearInRow = 0

            for (rx in 0 until scanW) {
                val x = scanLeft + rx
                // Skip top-left symbol/OHLC overlay text
                if (y <= headerBottom && x <= headerRight) continue

                val cls = classifyCandlePixel(pixels[rowOffset + x])
                if (cls != COLOR_NONE) {
                    mask[maskRowOffset + rx] = cls.toByte()
                    if (cls == COLOR_BULL) bullInRow++ else bearInRow++
                }
            }
            bullRowCounts[ry] = bullInRow
            bearRowCounts[ry] = bearInRow
        }

        // Mask out horizontal bid/ask/order lines (same color spanning >= 30% of chart width on a row)
        val lineThreshold = (scanW * 0.30f).toInt().coerceAtLeast(40)
        val isBullLineRow = BooleanArray(scanH) { bullRowCounts[it] >= lineThreshold }
        val isBearLineRow = BooleanArray(scanH) { bearRowCounts[it] >= lineThreshold }

        for (ry in 0 until scanH) {
            val clearBull = isBullLineRow[ry]
            val clearBear = isBearLineRow[ry]
            if (!clearBull && !clearBear) continue

            val maskRowOffset = ry * scanW
            for (rx in 0 until scanW) {
                val cls = mask[maskRowOffset + rx].toInt()
                if ((clearBull && cls == COLOR_BULL) || (clearBear && cls == COLOR_BEAR)) {
                    // Keep pixel only if directly connected vertically inside an actual candle above AND below
                    val hasAbove = ry > 0 && mask[(ry - 1) * scanW + rx].toInt() == cls &&
                        !(clearBull && isBullLineRow[ry - 1]) &&
                        !(clearBear && isBearLineRow[ry - 1])
                    val hasBelow = ry < scanH - 1 && mask[(ry + 1) * scanW + rx].toInt() == cls &&
                        !(clearBull && isBullLineRow[ry + 1]) &&
                        !(clearBear && isBearLineRow[ry + 1])
                    if (!(hasAbove && hasBelow)) {
                        mask[maskRowOffset + rx] = COLOR_NONE.toByte()
                    }
                }
            }
        }

        // Column projection to find discrete candle X-runs
        val colCount = IntArray(scanW)
        for (rx in 0 until scanW) {
            var count = 0
            for (ry in 0 until scanH) {
                if (mask[ry * scanW + rx].toInt() != COLOR_NONE) count++
            }
            colCount[rx] = count
        }

        // Group adjacent active columns into candle runs
        val runs = mutableListOf<IntRange>()
        var rx = 0
        while (rx < scanW) {
            if (colCount[rx] >= 2) {
                val start = rx
                while (rx < scanW && colCount[rx] >= 2) rx++
                val end = rx - 1
                runs.add(start..end)
            } else {
                rx++
            }
        }

        val detected = mutableListOf<RawCandlePixel>()
        var index = 0
        for (run in runs) {
            val runWidth = run.last - run.first + 1
            // Ignore ultra-wide non-candle blobs (e.g., stray banners or buttons)
            if (runWidth > (scanW * 0.08f).toInt().coerceAtLeast(36)) continue

            var minRy = scanH
            var maxRy = -1
            var bullPixels = 0
            var bearPixels = 0
            val rowWidths = IntArray(scanH)

            for (ry in 0 until scanH) {
                var rowPx = 0
                val rowOff = ry * scanW
                for (cx in run) {
                    val cls = mask[rowOff + cx].toInt()
                    if (cls != COLOR_NONE) {
                        rowPx++
                        if (cls == COLOR_BULL) bullPixels++ else bearPixels++
                    }
                }
                rowWidths[ry] = rowPx
                if (rowPx > 0) {
                    if (ry < minRy) minRy = ry
                    if (ry > maxRy) maxRy = ry
                }
            }

            if (maxRy < minRy) continue
            val candleHeight = maxRy - minRy + 1
            if (candleHeight < 3) continue

            val isBullish = bullPixels >= bearPixels
            val maxRowWidth = rowWidths.maxOrNull() ?: 1

            // Body rows: rows at least 60% as wide as the widest body row (or >= 2px for narrow candles)
            val bodyWidthThreshold = when {
                maxRowWidth >= 4 -> (maxRowWidth * 0.6f).toInt().coerceAtLeast(2)
                maxRowWidth >= 2 -> 2
                else -> 1
            }

            var bodyTopRy = -1
            var bodyBotRy = -1
            for (ry in minRy..maxRy) {
                if (rowWidths[ry] >= bodyWidthThreshold) {
                    if (bodyTopRy == -1) bodyTopRy = ry
                    bodyBotRy = ry
                }
            }
            if (bodyTopRy == -1) {
                bodyTopRy = minRy + candleHeight / 3
                bodyBotRy = maxRy - candleHeight / 3
            }

            val xLeft = (scanLeft + run.first).toFloat()
            val xRight = (scanLeft + run.last).toFloat()
            val xCenter = (xLeft + xRight) / 2f
            val highY = (scanTop + minRy).toFloat()
            val lowY = (scanTop + maxRy).toFloat()
            val bodyTopY = (scanTop + bodyTopRy).toFloat()
            val bodyBotY = (scanTop + bodyBotRy).toFloat()

            // For bullish candle, close is at top (smaller Y); for bearish candle, open is at top (smaller Y)
            val openY = if (isBullish) bodyBotY else bodyTopY
            val closeY = if (isBullish) bodyTopY else bodyBotY

            detected.add(
                RawCandlePixel(
                    index = index++,
                    xCenter = xCenter,
                    xLeft = xLeft,
                    xRight = xRight,
                    highY = highY,
                    lowY = lowY,
                    openY = openY,
                    closeY = closeY,
                    isBullish = isBullish
                )
            )
        }

        // Exclude the rightmost forming candle so analysis only uses closed candles
        return if (excludeFormingCandle && detected.size > 1) {
            detected.dropLast(1)
        } else {
            detected
        }
    }

    /**
     * Classifies a pixel as MT5 bullish (teal/green) or bearish (red/coral),
     * ignoring white/black/gray background, gridlines, and dashed vertical separators.
     */
    internal fun classifyCandlePixel(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val chroma = maxC - minC

        // Reject grayscale / near-white / near-black / dashed separators
        if (chroma < 24) return COLOR_NONE

        // Bullish teal/green (MT5 light theme teal #008060 / #26A69A or dark theme lime #00E676)
        if (g > r + 14 && g >= b - 18 && b < 225) {
            return COLOR_BULL
        }

        // Bearish red/terracotta (MT5 light/dark red #D32F2F / #E53935 / #EF5350 / #FF5252)
        if (r > g + 24 && r > b + 16) {
            return COLOR_BEAR
        }

        return COLOR_NONE
    }
}
