package com.example.reading

import com.example.analysis.ChartRegion
import com.example.analysis.RawCandlePixel
import kotlin.math.max
import kotlin.math.min

data class CandleReadOutcome(
    val candles: List<RawCandlePixel>,
    val chromaticPixelCount: Int,
    val rawRunCount: Int,
    val diagnosticReason: String?
)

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
    ): List<RawCandlePixel> = readClosedCandlesWithDiagnostics(
        pixels, width, height, region, excludeFormingCandle
    ).candles

    fun readClosedCandlesWithDiagnostics(
        pixels: IntArray,
        width: Int,
        height: Int,
        region: ChartRegion,
        excludeFormingCandle: Boolean = true
    ): CandleReadOutcome {
        if (!region.isValid || pixels.size < width * height) {
            return CandleReadOutcome(emptyList(), 0, 0, "Invalid chart bounds detected")
        }

        val scanLeft = region.left + 2
        val scanRight = (region.priceAxisLeft - 6).coerceAtLeast(scanLeft + 1)
        val scanTop = region.top + 4
        val scanBottom = (region.bottom - 4).coerceAtLeast(scanTop + 1)
        val scanW = scanRight - scanLeft
        val scanH = scanBottom - scanTop
        if (scanW <= 20 || scanH <= 40) {
            return CandleReadOutcome(emptyList(), 0, 0, "Chart area too small to scan")
        }

        // Top-left header text region ("BTCUSDm M5 / OHLC ...") — skip only top-left corner text
        val headerRight = scanLeft + (scanW * 0.62f).toInt()
        val headerBottom = region.headerBottom.coerceIn(scanTop, scanBottom)

        val mask = ByteArray(scanW * scanH)
        val bullRowCounts = IntArray(scanH)
        val bearRowCounts = IntArray(scanH)
        var totalChromatic = 0

        for (ry in 0 until scanH) {
            val y = scanTop + ry
            val rowOffset = y * width
            val maskRowOffset = ry * scanW
            var bullInRow = 0
            var bearInRow = 0

            for (rx in 0 until scanW) {
                val x = scanLeft + rx
                if (y <= headerBottom && x <= headerRight) continue

                val cls = classifyCandlePixel(pixels[rowOffset + x])
                if (cls != COLOR_NONE) {
                    mask[maskRowOffset + rx] = cls.toByte()
                    totalChromatic++
                    if (cls == COLOR_BULL) bullInRow++ else bearInRow++
                }
            }
            bullRowCounts[ry] = bullInRow
            bearRowCounts[ry] = bearInRow
        }

        if (totalChromatic < 20) {
            return CandleReadOutcome(
                candles = emptyList(),
                chromaticPixelCount = totalChromatic,
                rawRunCount = 0,
                diagnosticReason = "No teal/red candle pixels found in chart area"
            )
        }

        // Mask out horizontal bid/ask/order lines (same color spanning >= 28% of chart width on a row)
        val lineThreshold = (scanW * 0.28f).toInt().coerceAtLeast(36)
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

            // Find the largest contiguous vertical segment (allow <=3px gap so a masked bid/ask line
            // crossing a candle doesn't split it, while unrelated dashes far above/below are dropped).
            var bestSegStart = -1
            var bestSegEnd = -1
            var curSegStart = -1
            var curSegEnd = -1
            var gap = 0
            for (ry in minRy..maxRy) {
                if (rowWidths[ry] > 0) {
                    if (curSegStart == -1) {
                        curSegStart = ry
                        curSegEnd = ry
                    } else if (gap <= 3) {
                        curSegEnd = ry
                    } else {
                        if (curSegEnd - curSegStart > bestSegEnd - bestSegStart) {
                            bestSegStart = curSegStart
                            bestSegEnd = curSegEnd
                        }
                        curSegStart = ry
                        curSegEnd = ry
                    }
                    gap = 0
                } else if (curSegStart != -1) {
                    gap++
                }
            }
            if (curSegStart != -1 && curSegEnd - curSegStart > bestSegEnd - bestSegStart) {
                bestSegStart = curSegStart
                bestSegEnd = curSegEnd
            }

            if (bestSegStart == -1) continue
            minRy = bestSegStart
            maxRy = bestSegEnd
            val candleHeight = maxRy - minRy + 1
            if (candleHeight < 5) continue

            // Recompute color counts strictly inside the winning candle segment
            bullPixels = 0
            bearPixels = 0
            for (ry in minRy..maxRy) {
                val rowOff = ry * scanW
                for (cx in run) {
                    val cls = mask[rowOff + cx].toInt()
                    if (cls == COLOR_BULL) bullPixels++ else if (cls == COLOR_BEAR) bearPixels++
                }
            }
            val filledRows = (minRy..maxRy).count { rowWidths[it] > 0 }
            if (filledRows < 5) continue

            val isBullish = bullPixels >= bearPixels
            val maxRowWidth = (minRy..maxRy).maxOfOrNull { rowWidths[it] } ?: 1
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

        val finalCandles = if (excludeFormingCandle && detected.size > 1) {
            detected.dropLast(1)
        } else {
            detected
        }

        val diag = when {
            finalCandles.isEmpty() -> "0 closed candles extracted (chromatic=$totalChromatic, runs=${runs.size})"
            else -> null
        }

        return CandleReadOutcome(
            candles = finalCandles,
            chromaticPixelCount = totalChromatic,
            rawRunCount = runs.size,
            diagnosticReason = diag
        )
    }

    /**
     * Classifies a pixel as MT5 bullish (teal/green) or bearish (red/terracotta),
     * tolerating JPEG/screen-capture compression while rejecting gray/white/black/separators.
     */
    internal fun classifyCandlePixel(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val chroma = maxC - minC

        if (chroma < 20) return COLOR_NONE

        // Bullish teal/green/lime:
        // - Light MT5: #008060, #26A69A, #0E8A72
        // - Dark MT5:  #00FF00, #00E676, #00C853, #4CAF50, #00BFA5
        // Reject cyan/sky-blue (SELL/BUY buttons #2196F3, user trend line #2563EB/#60A5FA, light-cyan boxes).
        if (g > r + 14 && g >= b - 4 && b < 210) {
            return COLOR_BULL
        }

        // Bearish red/coral/crimson:
        // - Light MT5: #D32F2F, #E53935, #C93A32, #EF5350
        // - Dark MT5:  #FF0000, #FF3B30, #FF5252, #F87171
        // Reject yellow/gold/orange overlay hues where green is well above blue.
        if (r > g + 24 && r > b + 24 && (g - b) <= 32) {
            return COLOR_BEAR
        }

        return COLOR_NONE
    }
}
