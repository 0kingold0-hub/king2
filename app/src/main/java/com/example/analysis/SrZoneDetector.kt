package com.example.analysis

import kotlin.math.abs

/**
 * Pure Support/Resistance zone detector:
 * - Clusters swing highs and lows with 2+ touches
 * - Flips resistance <-> support when a candle BODY closes beyond the zone
 * - Returns at most 3 support and 3 resistance zones closest to the current close
 */
object SrZoneDetector {

    const val MAX_SUPPORT_ZONES = 3
    const val MAX_RESISTANCE_ZONES = 3
    const val MIN_TOUCHES = 2

    data class SrResult(
        val supportZones: List<SrZone>,
        val resistanceZones: List<SrZone>
    )

    private data class MutableCluster(
        var bottomPrice: Double,
        var topPrice: Double,
        var touches: Int,
        var firstIndex: Int,
        var firstX: Float,
        var initialIsResistance: Boolean
    )

    fun detect(
        candles: List<Candle>,
        swings: List<SwingPoint>,
        priceFit: PriceAxisFit
    ): SrResult {
        if (candles.isEmpty() || swings.size < 2) {
            return SrResult(emptyList(), emptyList())
        }

        val currentClose = candles.last().closePrice
        val chartHigh = candles.maxOf { it.highPrice }
        val chartLow = candles.minOf { it.lowPrice }
        val chartSpan = (chartHigh - chartLow).coerceAtLeast(1e-6)
        // Adaptive merge tolerance: ~3.5% of visible range or 0.12% of price, whichever fits better
        val tol = maxOf(chartSpan * 0.035, abs(currentClose) * 0.0005)

        val clusters = mutableListOf<MutableCluster>()
        val sortedSwings = swings.sortedBy { it.candleIndex }

        for (sw in sortedSwings) {
            val match = clusters.firstOrNull { c ->
                sw.price >= c.bottomPrice - tol && sw.price <= c.topPrice + tol
            }
            if (match != null) {
                match.bottomPrice = minOf(match.bottomPrice, sw.price)
                match.topPrice = maxOf(match.topPrice, sw.price)
                match.touches++
            } else {
                clusters.add(
                    MutableCluster(
                        bottomPrice = sw.price,
                        topPrice = sw.price,
                        touches = 1,
                        firstIndex = sw.candleIndex,
                        firstX = sw.x,
                        initialIsResistance = sw.isHigh
                    )
                )
            }
        }

        val validZones = mutableListOf<SrZone>()
        val pad = chartSpan * 0.008

        for (c in clusters) {
            if (c.touches < MIN_TOUCHES) continue

            val bottom = c.bottomPrice - pad
            val top = c.topPrice + pad
            var isRes = c.initialIsResistance
            var flipped = false

            // Check subsequent candle BODY closes for role reversal (flip)
            for (i in (c.firstIndex + 1).coerceAtLeast(0) until candles.size) {
                val close = candles[i].closePrice
                if (isRes && close > top) {
                    isRes = false
                    flipped = true
                } else if (!isRes && close < bottom) {
                    isRes = true
                    flipped = true
                }
            }

            // Final orientation respects whether current price is clearly above/below if flipped
            val mid = (bottom + top) / 2.0
            validZones.add(
                SrZone(
                    bottomPrice = bottom,
                    topPrice = top,
                    midPrice = mid,
                    bottomY = priceFit.yAtPrice(bottom),
                    topY = priceFit.yAtPrice(top),
                    touches = c.touches,
                    isResistance = isRes,
                    isFlipped = flipped,
                    firstX = c.firstX
                )
            )
        }

        val supports = validZones
            .filter { !it.isResistance }
            .sortedBy { abs(it.midPrice - currentClose) }
            .take(MAX_SUPPORT_ZONES)

        val resistances = validZones
            .filter { it.isResistance }
            .sortedBy { abs(it.midPrice - currentClose) }
            .take(MAX_RESISTANCE_ZONES)

        return SrResult(supports, resistances)
    }
}
