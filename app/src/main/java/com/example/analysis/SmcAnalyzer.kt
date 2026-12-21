package com.example.analysis

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure deterministic ICT/SMC analysis engine (zero Android UI dependencies, fully unit-testable).
 *
 * Rules:
 * - Minimum 30 closed candles & reliable linear price-axis fit, else CANNOT_READ ("Cannot read chart - zoom in").
 * - Swings: 2-left / 2-right fractals.
 * - BOS / CHoCH: candle BODY close beyond last unbroken swing (with / against trend).
 * - Liquidity Sweep: wick beyond a prior swing, BODY close back inside.
 * - FVG: 3-candle gap; hidden once filled. Capped at 2 most recent active zones.
 * - Order Block: last opposite candle before a displacement that broke structure; hidden once invalidated. Capped at 2.
 * - Premium/Discount: 50% of current dealing range.
 * - BUY/SELL strictly requires Sweep -> CHoCH -> return to FVG or OB in the correct half, SL beyond swept point,
 *   TP1/2/3 at next liquidity with minimum R:R 1:2 at TP1. Otherwise WAIT.
 * - Confidence is reported purely as a checklist score (not win probability).
 */
object SmcAnalyzer {

    const val MIN_CANDLES = 30
    const val MAX_ACTIVE_FVGS = 2
    const val MAX_ACTIVE_OBS = 2
    const val MIN_RISK_REWARD = 2.0
    const val CANNOT_READ_MESSAGE = "Cannot read chart - zoom in"

    fun analyzeFromPixels(
        rawCandles: List<RawCandlePixel>,
        priceFit: PriceAxisFit?,
        chartRegion: ChartRegion,
        symbol: String?,
        timeframe: String?,
        nowMs: Long = System.currentTimeMillis()
    ): ChartAnalysisResult {
        if (priceFit == null || !priceFit.isReliable) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = CANNOT_READ_MESSAGE,
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = rawCandles.size,
                priceAxisFit = priceFit,
                signal = TradeSignal(reason = CANNOT_READ_MESSAGE),
                analyzedAtMs = nowMs
            )
        }

        val candles = rawCandles.mapIndexed { idx, raw ->
            Candle(
                index = idx,
                xCenter = raw.xCenter,
                xLeft = raw.xLeft,
                xRight = raw.xRight,
                openY = raw.openY,
                closeY = raw.closeY,
                highY = raw.highY,
                lowY = raw.lowY,
                openPrice = priceFit.priceAtY(raw.openY),
                closePrice = priceFit.priceAtY(raw.closeY),
                highPrice = priceFit.priceAtY(raw.highY),
                lowPrice = priceFit.priceAtY(raw.lowY),
                isBullish = raw.isBullish
            )
        }

        return analyzeCandles(
            candles = candles,
            priceFit = priceFit,
            chartRegion = chartRegion,
            symbol = symbol,
            timeframe = timeframe,
            nowMs = nowMs
        )
    }

    fun analyzeCandles(
        candles: List<Candle>,
        priceFit: PriceAxisFit?,
        chartRegion: ChartRegion? = null,
        symbol: String? = null,
        timeframe: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ChartAnalysisResult {
        if (priceFit == null || !priceFit.isReliable || candles.size < MIN_CANDLES) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = CANNOT_READ_MESSAGE,
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = candles.size,
                priceAxisFit = priceFit,
                signal = TradeSignal(
                    checklist = listOf(
                        ChecklistItem("30+ Closed Candles", candles.size >= MIN_CANDLES),
                        ChecklistItem("Valid Price Fit", priceFit?.isReliable == true)
                    ),
                    checklistScore = (if (candles.size >= MIN_CANDLES) 1 else 0) +
                        (if (priceFit?.isReliable == true) 1 else 0),
                    checklistMax = 6,
                    reason = CANNOT_READ_MESSAGE
                ),
                analyzedAtMs = nowMs
            )
        }

        val lineEndX = chartRegion?.let { (it.priceAxisLeft - 6).toFloat() }
            ?: (candles.last().xRight + 20f)

        val swings = detectSwings(candles)
        val swingHighs = swings.filter { it.isHigh }
        val swingLows = swings.filter { !it.isHigh }

        val structureEvents = detectStructureAndSweeps(candles, swings)
        val structureBreaks = structureEvents.breaks
        val sweeps = structureEvents.sweeps

        val trendBias = when {
            structureBreaks.isNotEmpty() -> {
                if (structureBreaks.last().isBullish) MarketBias.BULLISH else MarketBias.BEARISH
            }
            else -> MarketBias.NEUTRAL
        }

        val latestBos = structureBreaks.lastOrNull { !it.isChoch }
        val latestChoch = structureBreaks.lastOrNull { it.isChoch }
        val latestSweep = sweeps.lastOrNull()

        val activeFvgs = detectActiveFvgs(candles, priceFit, lineEndX)
            .takeLast(MAX_ACTIVE_FVGS)

        val activeObs = detectActiveOrderBlocks(candles, structureBreaks, priceFit, lineEndX)
            .takeLast(MAX_ACTIVE_OBS)

        val dealingRange = computeDealingRange(candles, swingHighs, swingLows, priceFit)

        val signal = evaluateSignal(
            candles = candles,
            swingHighs = swingHighs,
            swingLows = swingLows,
            sweeps = sweeps,
            structureBreaks = structureBreaks,
            activeFvgs = activeFvgs,
            activeObs = activeObs,
            dealingRange = dealingRange
        )

        return ChartAnalysisResult(
            status = AnalysisStatus.ANALYZED,
            message = null,
            symbol = symbol,
            timeframe = timeframe,
            chartRegion = chartRegion,
            candleCount = candles.size,
            priceAxisFit = priceFit,
            trendBias = trendBias,
            latestBos = latestBos,
            latestChoch = latestChoch,
            latestSweep = latestSweep,
            activeFvgs = activeFvgs,
            activeOrderBlocks = activeObs,
            dealingRange = dealingRange,
            signal = signal,
            analyzedAtMs = nowMs
        )
    }

    /**
     * 2-left / 2-right fractal swing detection.
     */
    internal fun detectSwings(candles: List<Candle>): List<SwingPoint> {
        val swings = mutableListOf<SwingPoint>()
        if (candles.size < 5) return swings

        for (i in 2 until candles.size - 2) {
            val c = candles[i]
            val isSwingHigh = c.highPrice > candles[i - 1].highPrice &&
                c.highPrice > candles[i - 2].highPrice &&
                c.highPrice >= candles[i + 1].highPrice &&
                c.highPrice >= candles[i + 2].highPrice

            val isSwingLow = c.lowPrice < candles[i - 1].lowPrice &&
                c.lowPrice < candles[i - 2].lowPrice &&
                c.lowPrice <= candles[i + 1].lowPrice &&
                c.lowPrice <= candles[i + 2].lowPrice

            if (isSwingHigh) {
                swings.add(
                    SwingPoint(
                        candleIndex = i,
                        x = c.xCenter,
                        price = c.highPrice,
                        y = c.highY,
                        isHigh = true
                    )
                )
            }
            if (isSwingLow) {
                swings.add(
                    SwingPoint(
                        candleIndex = i,
                        x = c.xCenter,
                        price = c.lowPrice,
                        y = c.lowY,
                        isHigh = false
                    )
                )
            }
        }
        return swings
    }

    private data class StructureEvents(
        val breaks: List<StructureBreak>,
        val sweeps: List<LiquiditySweep>
    )

    /**
     * Walks candles chronologically, keeping track of confirmed swings (confirmed 2 bars after formation).
     * - Liquidity Sweep: wick exceeds swing price, body close returns inside.
     * - BOS / CHoCH: candle BODY close strictly beyond last unbroken swing price.
     */
    private fun detectStructureAndSweeps(
        candles: List<Candle>,
        swings: List<SwingPoint>
    ): StructureEvents {
        val breaks = mutableListOf<StructureBreak>()
        val sweeps = mutableListOf<LiquiditySweep>()

        val swingsByConfirmIdx = swings.groupBy { it.candleIndex + 2 }
        var lastHigh: SwingPoint? = null
        var lastLow: SwingPoint? = null
        var highBroken = false
        var lowBroken = false
        var highSweptIdx = -1
        var lowSweptIdx = -1
        var trend = MarketBias.NEUTRAL

        for (i in candles.indices) {
            swingsByConfirmIdx[i]?.forEach { s ->
                if (s.isHigh) {
                    lastHigh = s
                    highBroken = false
                } else {
                    lastLow = s
                    lowBroken = false
                }
            }

            val c = candles[i]

            // Check bullish/bearish liquidity sweeps against current active swings
            lastHigh?.let { sh ->
                if (!highBroken && highSweptIdx != sh.candleIndex &&
                    c.highPrice > sh.price && c.closePrice < sh.price
                ) {
                    highSweptIdx = sh.candleIndex
                    sweeps.add(
                        LiquiditySweep(
                            candleIndex = i,
                            x = c.xCenter,
                            sweptSwingIndex = sh.candleIndex,
                            sweptSwingX = sh.x,
                            sweptPrice = sh.price,
                            sweptY = sh.y,
                            extremePrice = c.highPrice,
                            extremeY = c.highY,
                            isBullishSweep = false // swept high -> bearish reversal sweep
                        )
                    )
                }
            }

            lastLow?.let { sl ->
                if (!lowBroken && lowSweptIdx != sl.candleIndex &&
                    c.lowPrice < sl.price && c.closePrice > sl.price
                ) {
                    lowSweptIdx = sl.candleIndex
                    sweeps.add(
                        LiquiditySweep(
                            candleIndex = i,
                            x = c.xCenter,
                            sweptSwingIndex = sl.candleIndex,
                            sweptSwingX = sl.x,
                            sweptPrice = sl.price,
                            sweptY = sl.y,
                            extremePrice = c.lowPrice,
                            extremeY = c.lowY,
                            isBullishSweep = true // swept low -> bullish reversal sweep
                        )
                    )
                }
            }

            // Check BOS / CHoCH strictly by candle BODY close
            lastHigh?.let { sh ->
                if (!highBroken && c.closePrice > sh.price) {
                    highBroken = true
                    val type = if (trend == MarketBias.BEARISH) {
                        StructureBreakType.CHOCH_BULL
                    } else {
                        StructureBreakType.BOS_BULL
                    }
                    trend = MarketBias.BULLISH
                    breaks.add(
                        StructureBreak(
                            type = type,
                            swingIndex = sh.candleIndex,
                            breakCandleIndex = i,
                            startX = sh.x,
                            endX = c.xCenter,
                            price = sh.price,
                            y = sh.y
                        )
                    )
                }
            }

            lastLow?.let { sl ->
                if (!lowBroken && c.closePrice < sl.price) {
                    lowBroken = true
                    val type = if (trend == MarketBias.BULLISH) {
                        StructureBreakType.CHOCH_BEAR
                    } else {
                        StructureBreakType.BOS_BEAR
                    }
                    trend = MarketBias.BEARISH
                    breaks.add(
                        StructureBreak(
                            type = type,
                            swingIndex = sl.candleIndex,
                            breakCandleIndex = i,
                            startX = sl.x,
                            endX = c.xCenter,
                            price = sl.price,
                            y = sl.y
                        )
                    )
                }
            }
        }

        return StructureEvents(breaks = breaks, sweeps = sweeps)
    }

    /**
     * 3-candle Fair Value Gaps (unfilled only).
     * Bullish FVG: c[i].low > c[i-2].high. Filled once any subsequent candle low <= bottom.
     * Bearish FVG: c[i].high < c[i-2].low. Filled once any subsequent candle high >= top.
     */
    internal fun detectActiveFvgs(
        candles: List<Candle>,
        priceFit: PriceAxisFit,
        lineEndX: Float
    ): List<FairValueGap> {
        val active = mutableListOf<FairValueGap>()
        if (candles.size < 3) return active

        for (i in 2 until candles.size) {
            val c1 = candles[i - 2]
            val c3 = candles[i]

            val bullGap = c3.lowPrice - c1.highPrice
            val bearGap = c1.lowPrice - c3.highPrice

            if (bullGap > 0.0) {
                val bottom = c1.highPrice
                val top = c3.lowPrice
                val filled = (i + 1 until candles.size).any { k -> candles[k].lowPrice <= bottom }
                if (!filled) {
                    active.add(
                        FairValueGap(
                            startIndex = i - 2,
                            startX = c1.xCenter,
                            endX = lineEndX,
                            topPrice = top,
                            bottomPrice = bottom,
                            topY = priceFit.yAtPrice(top),
                            bottomY = priceFit.yAtPrice(bottom),
                            isBullish = true,
                            isFilled = false
                        )
                    )
                }
            } else if (bearGap > 0.0) {
                val top = c1.lowPrice
                val bottom = c3.highPrice
                val filled = (i + 1 until candles.size).any { k -> candles[k].highPrice >= top }
                if (!filled) {
                    active.add(
                        FairValueGap(
                            startIndex = i - 2,
                            startX = c1.xCenter,
                            endX = lineEndX,
                            topPrice = top,
                            bottomPrice = bottom,
                            topY = priceFit.yAtPrice(top),
                            bottomY = priceFit.yAtPrice(bottom),
                            isBullish = false,
                            isFilled = false
                        )
                    )
                }
            }
        }
        return active
    }

    /**
     * Order Block: last opposite-colored candle immediately before a displacement leg that broke structure.
     * Invalidated once any subsequent candle BODY closes beyond the far edge of the OB.
     */
    internal fun detectActiveOrderBlocks(
        candles: List<Candle>,
        breaks: List<StructureBreak>,
        priceFit: PriceAxisFit,
        lineEndX: Float
    ): List<OrderBlock> {
        val active = mutableListOf<OrderBlock>()
        val usedIndices = mutableSetOf<Int>()

        for (brk in breaks) {
            val breakIdx = brk.breakCandleIndex
            val searchStart = (breakIdx - 1).coerceAtLeast(0)
            val searchEnd = (breakIdx - 10).coerceAtLeast(0)

            var obIdx = -1
            for (k in searchStart downTo searchEnd) {
                val c = candles[k]
                val isOpposite = if (brk.isBullish) !c.isBullish else c.isBullish
                if (isOpposite) {
                    obIdx = k
                    break
                }
            }
            if (obIdx == -1 || !usedIndices.add(obIdx)) continue

            val obCandle = candles[obIdx]
            val top = obCandle.highPrice
            val bottom = obCandle.lowPrice

            val invalidated = (breakIdx + 1 until candles.size).any { k ->
                if (brk.isBullish) {
                    candles[k].closePrice < bottom
                } else {
                    candles[k].closePrice > top
                }
            }

            if (!invalidated) {
                active.add(
                    OrderBlock(
                        candleIndex = obIdx,
                        startX = obCandle.xCenter,
                        endX = lineEndX,
                        topPrice = top,
                        bottomPrice = bottom,
                        topY = priceFit.yAtPrice(top),
                        bottomY = priceFit.yAtPrice(bottom),
                        isBullish = brk.isBullish,
                        isInvalidated = false
                    )
                )
            }
        }
        return active
    }

    private fun computeDealingRange(
        candles: List<Candle>,
        swingHighs: List<SwingPoint>,
        swingLows: List<SwingPoint>,
        priceFit: PriceAxisFit
    ): DealingRange? {
        val rangeHigh = swingHighs.lastOrNull()?.price ?: candles.maxOfOrNull { it.highPrice } ?: return null
        val rangeLow = swingLows.lastOrNull()?.price ?: candles.minOfOrNull { it.lowPrice } ?: return null

        val high = max(rangeHigh, rangeLow)
        val low = min(rangeHigh, rangeLow)
        if (high <= low) return null

        val eq = (high + low) / 2.0
        val latestClose = candles.last().closePrice

        return DealingRange(
            highPrice = high,
            lowPrice = low,
            equilibriumPrice = eq,
            highY = priceFit.yAtPrice(high),
            lowY = priceFit.yAtPrice(low),
            equilibriumY = priceFit.yAtPrice(eq),
            isInDiscount = latestClose <= eq
        )
    }

    private fun evaluateSignal(
        candles: List<Candle>,
        swingHighs: List<SwingPoint>,
        swingLows: List<SwingPoint>,
        sweeps: List<LiquiditySweep>,
        structureBreaks: List<StructureBreak>,
        activeFvgs: List<FairValueGap>,
        activeObs: List<OrderBlock>,
        dealingRange: DealingRange?
    ): TradeSignal {
        val latestCandle = candles.last()
        val entry = latestCandle.closePrice
        val latestChoch = structureBreaks.lastOrNull { it.isChoch }

        // Evaluate candidate bullish sequence (bull sweep -> bull CHoCH -> return to bull FVG/OB in Discount)
        val bullChoch = structureBreaks.lastOrNull { it.type == StructureBreakType.CHOCH_BULL }
        val bullSweep = bullChoch?.let { ch ->
            sweeps.lastOrNull { it.isBullishSweep && it.candleIndex <= ch.breakCandleIndex }
        } ?: sweeps.lastOrNull { it.isBullishSweep }

        // Evaluate candidate bearish sequence (bear sweep -> bear CHoCH -> return to bear FVG/OB in Premium)
        val bearChoch = structureBreaks.lastOrNull { it.type == StructureBreakType.CHOCH_BEAR }
        val bearSweep = bearChoch?.let { ch ->
            sweeps.lastOrNull { !it.isBullishSweep && it.candleIndex <= ch.breakCandleIndex }
        } ?: sweeps.lastOrNull { !it.isBullishSweep }

        // Decide which direction is the active candidate based on most recent CHoCH (if any)
        val preferBull = when {
            bullChoch != null && bearChoch != null -> bullChoch.breakCandleIndex >= bearChoch.breakCandleIndex
            bullChoch != null -> true
            bearChoch != null -> false
            else -> dealingRange?.isInDiscount == true
        }

        val candidateSweep = if (preferBull) bullSweep else bearSweep
        val candidateChoch = if (preferBull) bullChoch else bearChoch
        val hasSweepBeforeChoch = candidateSweep != null && candidateChoch != null &&
            candidateSweep.candleIndex <= candidateChoch.breakCandleIndex

        val inCorrectHalf = dealingRange?.let { dr ->
            if (preferBull) dr.isInDiscount else !dr.isInDiscount
        } ?: false

        val touchedFvg = activeFvgs.lastOrNull { fvg ->
            fvg.isBullish == preferBull &&
                isCandleReturningToZone(latestCandle, fvg.bottomPrice, fvg.topPrice, candidateChoch?.breakCandleIndex)
        }
        val touchedOb = activeObs.lastOrNull { ob ->
            ob.isBullish == preferBull &&
                isCandleReturningToZone(latestCandle, ob.bottomPrice, ob.topPrice, candidateChoch?.breakCandleIndex)
        }
        val returnedToZone = touchedFvg != null || touchedOb != null

        // Calculate SL and TP1/2/3 at next liquidity for candidate
        val rangeSpan = dealingRange?.let { (it.highPrice - it.lowPrice).coerceAtLeast(1e-6) }
            ?: (candles.maxOf { it.highPrice } - candles.minOf { it.lowPrice }).coerceAtLeast(1e-6)
        val slBuffer = rangeSpan * 0.015

        val sl = candidateSweep?.let { sw ->
            if (preferBull) sw.extremePrice - slBuffer else sw.extremePrice + slBuffer
        }

        val risk = sl?.let { s -> if (preferBull) entry - s else s - entry }

        val liquidityTargets = if (preferBull) {
            val highsAbove = swingHighs
                .map { it.price }
                .filter { it > entry }
                .distinct()
                .sorted()
            buildTargets(entry, risk ?: 0.0, isBuy = true, rawLiquidity = highsAbove)
        } else {
            val lowsBelow = swingLows
                .map { it.price }
                .filter { it < entry }
                .distinct()
                .sortedDescending()
            buildTargets(entry, risk ?: 0.0, isBuy = false, rawLiquidity = lowsBelow)
        }

        val tp1 = liquidityTargets.getOrNull(0)
        val tp2 = liquidityTargets.getOrNull(1)
        val tp3 = liquidityTargets.getOrNull(2)

        val rrTp1 = if (risk != null && risk > 0.0 && tp1 != null) {
            abs(tp1 - entry) / risk
        } else {
            null
        }
        val hasMinRr = rrTp1 != null && rrTp1 >= MIN_RISK_REWARD

        val checklist = listOf(
            ChecklistItem("30+ Candles", candles.size >= MIN_CANDLES),
            ChecklistItem("Liquidity Sweep", candidateSweep != null),
            ChecklistItem("CHoCH After Sweep", hasSweepBeforeChoch),
            ChecklistItem("Return to FVG / OB", returnedToZone),
            ChecklistItem(if (preferBull) "In Discount (≤50%)" else "In Premium (≥50%)", inCorrectHalf),
            ChecklistItem("R:R ≥ 1:2", hasMinRr)
        )
        val score = checklist.count { it.passed }

        val allConditionsMet = hasSweepBeforeChoch && returnedToZone && inCorrectHalf && hasMinRr && sl != null && tp1 != null

        if (allConditionsMet) {
            val zoneTag = if (touchedOb != null) "OB" else "FVG"
            val halfTag = if (preferBull) "Discount" else "Premium"
            return TradeSignal(
                direction = if (preferBull) SignalDirection.BUY else SignalDirection.SELL,
                entryPrice = entry,
                stopLoss = sl,
                tp1 = tp1,
                tp2 = tp2,
                tp3 = tp3,
                riskRewardTp1 = rrTp1,
                checklist = checklist,
                checklistScore = score,
                checklistMax = checklist.size,
                reason = "Sweep → CHoCH → $zoneTag return in $halfTag (R:R 1:${String.format("%.1f", rrTp1)})"
            )
        }

        val waitReason = when {
            candidateSweep == null -> "No liquidity sweep detected"
            candidateChoch == null -> "Waiting for CHoCH after sweep"
            !hasSweepBeforeChoch -> "CHoCH occurred before sweep"
            !inCorrectHalf -> if (preferBull) "Price is in Premium (>50%), need Discount" else "Price is in Discount (<50%), need Premium"
            !returnedToZone -> "Waiting for return into active ${if (preferBull) "bullish" else "bearish"} FVG/OB"
            risk == null || risk <= 0.0 -> "Invalid SL position relative to entry"
            !hasMinRr -> "R:R below 1:2 minimum (current 1:${String.format("%.1f", rrTp1 ?: 0.0)})"
            else -> if (latestChoch == null) "Waiting for structure shift" else "Setup incomplete"
        }

        return TradeSignal(
            direction = SignalDirection.WAIT,
            entryPrice = null,
            stopLoss = null,
            tp1 = null,
            tp2 = null,
            tp3 = null,
            riskRewardTp1 = rrTp1,
            checklist = checklist,
            checklistScore = score,
            checklistMax = checklist.size,
            reason = waitReason
        )
    }

    private fun isCandleReturningToZone(
        candle: Candle,
        bottom: Double,
        top: Double,
        afterIndex: Int?
    ): Boolean {
        if (afterIndex != null && candle.index <= afterIndex) return false
        return candle.lowPrice <= top && candle.highPrice >= bottom
    }

    private fun buildTargets(
        entry: Double,
        risk: Double,
        isBuy: Boolean,
        rawLiquidity: List<Double>
    ): List<Double> {
        val result = mutableListOf<Double>()
        if (risk <= 0.0) return result

        // Pick liquidity swings that satisfy at least 1:2 R:R first for TP1, then further liquidity for TP2/TP3
        val minTp1 = if (isBuy) entry + risk * MIN_RISK_REWARD else entry - risk * MIN_RISK_REWARD
        val validLiquidity = rawLiquidity.filter { p ->
            if (isBuy) p >= minTp1 else p <= minTp1
        }

        for (liq in validLiquidity) {
            if (result.isEmpty() || abs(liq - result.last()) >= risk * 0.25) {
                result.add(liq)
                if (result.size == 3) break
            }
        }

        // Fill remaining TP levels only from measured liquidity steps if at least TP1 exists from liquidity or R:R
        if (result.isNotEmpty()) {
            var mult = 3.0
            while (result.size < 3) {
                val candidate = if (isBuy) entry + risk * mult else entry - risk * mult
                if (abs(candidate - result.last()) >= risk * 0.25) {
                    result.add(candidate)
                }
                mult += 1.0
            }
        }
        return result
    }
}
