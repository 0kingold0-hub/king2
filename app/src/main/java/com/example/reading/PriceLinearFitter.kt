package com.example.reading

import com.example.analysis.PriceAxisFit
import com.example.analysis.PriceAxisSample
import kotlin.math.abs

/**
 * Robust linear fitter for converting Y pixel coordinates <-> price values:
 *   price = slope * y + intercept
 * Uses pairwise median-slope filtering (Theil-Sen style) to discard OCR outliers
 * such as overlapping bid/ask tags or misread digits, then refines via OLS.
 */
object PriceLinearFitter {

    fun fit(samples: List<PriceAxisSample>): PriceAxisFit? {
        val clean = samples
            .filter { it.price.isFinite() && it.price > 0.0 && it.yCenter.isFinite() }
            .sortedBy { it.yCenter }
            .distinctBy { kotlin.math.round(it.yCenter).toInt() }

        if (clean.size < PriceAxisFit.MIN_SAMPLES) return null

        // Collect all valid negative slopes (higher price must be at smaller Y)
        val slopes = mutableListOf<Double>()
        for (i in clean.indices) {
            for (j in i + 1 until clean.size) {
                val dy = (clean[j].yCenter - clean[i].yCenter).toDouble()
                if (dy < 8.0) continue
                val slope = (clean[j].price - clean[i].price) / dy
                if (slope < 0.0 && slope.isFinite()) {
                    slopes.add(slope)
                }
            }
        }
        if (slopes.isEmpty()) return null

        slopes.sort()
        val medianSlope = slopes[slopes.size / 2]

        // Compute candidate intercepts for each sample using medianSlope, take median intercept
        val intercepts = clean.map { it.price - medianSlope * it.yCenter.toDouble() }.sorted()
        val medianIntercept = intercepts[intercepts.size / 2]

        val priceSpan = (clean.maxOf { it.price } - clean.minOf { it.price }).coerceAtLeast(1e-9)
        val maxResidual = priceSpan * OUTLIER_FRACTION

        val inliers = clean.filter { sample ->
            val predicted = medianSlope * sample.yCenter.toDouble() + medianIntercept
            abs(sample.price - predicted) <= maxResidual
        }

        if (inliers.size < PriceAxisFit.MIN_SAMPLES) return null

        // Refine with ordinary least squares on inliers
        val meanY = inliers.map { it.yCenter.toDouble() }.average()
        val meanP = inliers.map { it.price }.average()

        var num = 0.0
        var den = 0.0
        for (s in inliers) {
            val dy = s.yCenter.toDouble() - meanY
            num += dy * (s.price - meanP)
            den += dy * dy
        }
        if (den <= 1e-9) return null

        val slope = num / den
        if (slope >= 0.0 || !slope.isFinite()) return null

        val intercept = meanP - slope * meanY

        var ssTot = 0.0
        var ssRes = 0.0
        for (s in inliers) {
            val pred = slope * s.yCenter.toDouble() + intercept
            val diff = s.price - pred
            ssRes += diff * diff
            val tot = s.price - meanP
            ssTot += tot * tot
        }

        val rSquared = if (ssTot > 1e-12) 1.0 - (ssRes / ssTot) else 0.0

        return PriceAxisFit(
            slope = slope,
            intercept = intercept,
            rSquared = rSquared,
            sampleCount = inliers.size
        )
    }

    private const val OUTLIER_FRACTION = 0.035
}
