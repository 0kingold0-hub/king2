package com.example.analysis

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure deterministic ICT + SMC + S/R analysis engine (zero Android UI dependencies).
 *
 * - Each strategy module (SMC / ICT / S/R) can be toggled ON/OFF independently.
 * - SCALP mode: more setups, smaller targets, min R:R 1:1.5.
 * - NORMAL mode: requires higher timeframe agreement, min R:R 1:2.0.
 * - Never returns a signal or score when reading fails or too few candles are visible.
 * - S/R zones (2+ touches, max 3S/3R, flip on body close) draw even on WAIT.
 */
object SmcAnalyzer {

    const val MIN_CANDLES = 20
    const val MAX_ACTIVE_FVGS = 2
    const val MAX_ACTIVE_OBS = 2
    const val CANNOT_READ_MESSAGE = "Cannot read chart - zoom in"

    fun analyzeFromPixels(
        rawCandles: List<RawCandlePixel>,
        priceFit: PriceAxisFit?,
        chartRegion: ChartRegion,
        symbol: String?,
        timeframe: String?,
        settings: StrategySettings = StrategySettings(),
        higherTimeframeBias: MarketBias? = null,
        higherTimeframeLabel: String? = null,
        readableTimeText: String? = null,
        processingTimeMs: Long = 0L,
        candleDiagnostic: String? = null,
        ocrSampleCount: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): ChartAnalysisResult {
        if (rawCandles.isEmpty()) {
            val realReason = candleDiagnostic ?: "0 candles detected in chart area"
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = realReason,
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = 0,
                processingTimeMs = processingTimeMs,
                priceAxisFit = priceFit,
                signal = null,
                analyzedAtMs = nowMs
            )
        }

        if (priceFit == null || !priceFit.isReliable) {
            val realReason = when {
                ocrSampleCount == 0 -> "Price axis unreadable (0 labels found)"
                priceFit == null -> "Price axis fit failed ($ocrSampleCount labels)"
                else -> "Poor price fit (R² ${String.format("%.2f", priceFit.rSquared)}, ${priceFit.sampleCount} labels)"
            }
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = "$CANNOT_READ_MESSAGE — $realReason",
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = rawCandles.size,
                processingTimeMs = processingTimeMs,
                priceAxisFit = priceFit,
                signal = null,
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
            settings = settings,
            higherTimeframeBias = higherTimeframeBias,
            higherTimeframeLabel = higherTimeframeLabel,
            readableTimeText = readableTimeText,
            processingTimeMs = processingTimeMs,
            nowMs = nowMs
        )
    }

    fun analyzeCandles(
        candles: List<Candle>,
        priceFit: PriceAxisFit?,
        chartRegion: ChartRegion? = null,
        symbol: String? = null,
        timeframe: String? = null,
        settings: StrategySettings = StrategySettings(),
        higherTimeframeBias: MarketBias? = null,
        higherTimeframeLabel: String? = null,
        readableTimeText: String? = null,
        processingTimeMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): ChartAnalysisResult {
        if (candles.isEmpty()) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = "0 candles detected in chart area",
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = 0,
                processingTimeMs = processingTimeMs,
                priceAxisFit = priceFit,
                signal = null,
                analyzedAtMs = nowMs
            )
        }

        if (priceFit == null || !priceFit.isReliable) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = "$CANNOT_READ_MESSAGE — poor price axis fit",
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = candles.size,
                processingTimeMs = processingTimeMs,
                priceAxisFit = priceFit,
                signal = null,
                analyzedAtMs = nowMs
            )
        }

        if (candles.size < MIN_CANDLES) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = "$CANNOT_READ_MESSAGE — only ${candles.size} closed candles (need $MIN_CANDLES+)",
                symbol = symbol,
                timeframe = timeframe,
                chartRegion = chartRegion,
                candleCount = candles.size,
                processingTimeMs = processingTimeMs,
                priceAxisFit = priceFit,
                signal = null,
                analyzedAtMs = nowMs
            )
        }

        val lineEndX = chartRegion?.let { (it.priceAxisLeft - 6).toFloat() }
            ?: (candles.last().xRight + 20f)

        val anchor = buildAnchor(candles)
        val swings = detectSwings(candles)
        val swingHighs = swings.filter { it.isHigh }
        val swingLows = swings.filter { !it.isHigh }

        val structureEvents = detectStructureAndSweeps(candles, swings)
        val structureBreaks = structureEvents.breaks
        val sweeps = structureEvents.sweeps

        val trendBias = if (structureBreaks.isNotEmpty()) {
            if (structureBreaks.last().isBullish) MarketBias.BULLISH else MarketBias.BEARISH
        } else {
            MarketBias.RANGE
        }

        val latestBos = if (settings.smcEnabled) structureBreaks.lastOrNull { !it.isChoch } else null
        val latestChoch = if (settings.smcEnabled) structureBreaks.lastOrNull { it.isChoch } else null
        val latestSweep = if (settings.smcEnabled) sweeps.lastOrNull() else null
        val inducement = if (settings.smcEnabled) detectInducement(candles, swings, structureBreaks) else null

        val activeFvgs = if (settings.ictEnabled) {
            detectActiveFvgs(candles, priceFit, lineEndX).takeLast(MAX_ACTIVE_FVGS)
        } else {
            emptyList()
        }
        val activeObs = if (settings.smcEnabled) {
            detectActiveOrderBlocks(candles, structureBreaks, priceFit, lineEndX).takeLast(MAX_ACTIVE_OBS)
        } else {
            emptyList()
        }
        val dealingRange = computeDealingRange(candles, swingHighs, swingLows, priceFit)
        val oteZone = if (settings.ictEnabled) {
            computeOteZone(dealingRange, trendBias, priceFit)
        } else {
            null
        }
        val killZone = if (settings.ictEnabled) {
            detectKillZone(readableTimeText)
        } else {
            null
        }

        val srResult = if (settings.srEnabled) {
            SrZoneDetector.detect(candles, swings, priceFit)
        } else {
            SrZoneDetector.SrResult(emptyList(), emptyList())
        }
        val autoTrendLines = buildAutoTrendLines(swingHighs, swingLows, lineEndX, priceFit)

        val signal = evaluateSignal(
            candles = candles,
            swingHighs = swingHighs,
            swingLows = swingLows,
            sweeps = sweeps,
            structureBreaks = structureBreaks,
            inducement = inducement,
            activeFvgs = activeFvgs,
            activeObs = activeObs,
            oteZone = oteZone,
            supportZones = srResult.supportZones,
            resistanceZones = srResult.resistanceZones,
            dealingRange = dealingRange,
            settings = settings,
            higherTimeframeBias = higherTimeframeBias,
            higherTimeframeLabel = higherTimeframeLabel
        )

        return ChartAnalysisResult(
            status = AnalysisStatus.ANALYZED,
            message = null,
            symbol = symbol,
            timeframe = timeframe,
            chartRegion = chartRegion,
            candleAnchor = anchor,
            candleCount = candles.size,
            processingTimeMs = processingTimeMs,
            priceAxisFit = priceFit,
            trendBias = trendBias,
            latestBos = latestBos,
            latestChoch = latestChoch,
            latestSweep = latestSweep,
            inducement = inducement,
            activeFvgs = activeFvgs,
            activeOrderBlocks = activeObs,
            oteZone = oteZone,
            killZone = killZone,
            supportZones = srResult.supportZones,
            resistanceZones = srResult.resistanceZones,
            autoTrendLines = autoTrendLines,
            dealingRange = dealingRange,
            signal = signal,
            analyzedAtMs = nowMs
        )
    }

    /**
     * Detects ICT Kill Zone strictly when a readable HH:MM timestamp is supplied (never guessed).
     */
    internal fun detectKillZone(readableTimeText: String?): KillZoneInfo? {
        if (readableTimeText.isNullOrBlank()) return null
        val match = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)\b""").find(readableTimeText) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val min = match.groupValues[2]
        val hh = hour.toString().padStart(2, '0')
        val name = when (hour) {
            in 0..4 -> "Asian"
            in 7..10 -> "London"
            in 12..15 -> "NY AM"
            in 18..20 -> "NY PM"
            else -> return KillZoneInfo("Off-Session", "$hh:$min")
        }
        return KillZoneInfo(name, "$hh:$min")
    }

    /**
     * Computes ICT Optimal Trade Entry zone (62%–79% retracement of the current dealing range).
     */
    internal fun computeOteZone(
        dealingRange: DealingRange?,
        trendBias: MarketBias,
        priceFit: PriceAxisFit
    ): OteZone? {
        val dr = dealingRange ?: return null
        val span = dr.highPrice - dr.lowPrice
        if (span <= 0.0) return null
        val isBullish = trendBias != MarketBias.BEARISH
        val (topPrice, bottomPrice) = if (isBullish) {
            // Pullback 62%..79% down from high
            (dr.highPrice - span * 0.62) to (dr.highPrice - span * 0.79)
        } else {
            // Pullback 62%..79% up from low
            (dr.lowPrice + span * 0.79) to (dr.lowPrice + span * 0.62)
        }
        return OteZone(
            topPrice = topPrice,
            bottomPrice = bottomPrice,
            topY = priceFit.yAtPrice(topPrice),
            bottomY = priceFit.yAtPrice(bottomPrice),
            isBullish = isBullish
        )
    }

    /**
     * Detects minor inducement (internal pullback swing low/high swept before/after a structural break).
     */
    internal fun detectInducement(
        candles: List<Candle>,
        swings: List<SwingPoint>,
        breaks: List<StructureBreak>
    ): InducementPoint? {
        if (swings.size < 3 || candles.size < 5) return null
        val lastBreak = breaks.lastOrNull()
        val isBull = lastBreak?.isBullish ?: (candles.last().closePrice >= candles.first().closePrice)
        // Find most recent minor swing opposite to direction that got wicked/taken out
        val candidates = swings.filter { if (isBull) !it.isHigh else it.isHigh }
        for (sw in candidates.asReversed()) {
            val takenIdx = (sw.candleIndex + 1 until candles.size).firstOrNull { k ->
                if (isBull) candles[k].lowPrice < sw.price else candles[k].highPrice > sw.price
            }
            if (takenIdx != null) {
                return InducementPoint(sw.candleIndex, sw.x, sw.price, sw.y, isBullish = isBull)
            }
        }
        return null
    }

    private fun buildAnchor(candles: List<Candle>): CandleAnchor {
        val spacing = if (candles.size >= 2) {
            val diffs = (1 until candles.size)
                .map { candles[it].xCenter - candles[it - 1].xCenter }
                .filter { it > 0.5f }
                .sorted()
            if (diffs.isNotEmpty()) diffs[diffs.size / 2] else 10f
        } else {
            10f
        }
        return CandleAnchor(
            lastCandleX = candles.last().xCenter,
            firstCandleX = candles.first().xCenter,
            candleSpacingPx = spacing,
            closedCandleCount = candles.size
        )
    }

    internal fun buildAutoTrendLines(
        swingHighs: List<SwingPoint>,
        swingLows: List<SwingPoint>,
        lineEndX: Float,
        priceFit: PriceAxisFit
    ): List<AutoTrendLine> {
        val lines = mutableListOf<AutoTrendLine>()

        if (swingHighs.size >= 2) {
            val h1 = swingHighs[swingHighs.size - 2]
            val h2 = swingHighs.last()
            val dx = (h2.x - h1.x)
            if (dx > 2f) {
                val slope = (h2.price - h1.price) / dx.toDouble()
                val projectedPrice = h1.price + slope * (lineEndX - h1.x).toDouble()
                lines.add(
                    AutoTrendLine(h1.x, h1.y, h1.price, lineEndX, priceFit.yAtPrice(projectedPrice), projectedPrice, isUpperResistance = true)
                )
            }
        }

        if (swingLows.size >= 2) {
            val l1 = swingLows[swingLows.size - 2]
            val l2 = swingLows.last()
            val dx = (l2.x - l1.x)
            if (dx > 2f) {
                val slope = (l2.price - l1.price) / dx.toDouble()
                val projectedPrice = l1.price + slope * (lineEndX - l1.x).toDouble()
                lines.add(
                    AutoTrendLine(l1.x, l1.y, l1.price, lineEndX, priceFit.yAtPrice(projectedPrice), projectedPrice, isUpperResistance = false)
                )
            }
        }

        return lines
    }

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

            if (isSwingHigh) swings.add(SwingPoint(i, c.xCenter, c.highPrice, c.highY, isHigh = true))
            if (isSwingLow) swings.add(SwingPoint(i, c.xCenter, c.lowPrice, c.lowY, isHigh = false))
        }
        return swings
    }

    private data class StructureEvents(
        val breaks: List<StructureBreak>,
        val sweeps: List<LiquiditySweep>
    )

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
        var trend = MarketBias.RANGE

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

            lastHigh?.let { sh ->
                if (!highBroken && highSweptIdx != sh.candleIndex && c.highPrice > sh.price && c.closePrice < sh.price) {
                    highSweptIdx = sh.candleIndex
                    sweeps.add(LiquiditySweep(i, c.xCenter, sh.candleIndex, sh.x, sh.price, sh.y, c.highPrice, c.highY, false))
                }
            }
            lastLow?.let { sl ->
                if (!lowBroken && lowSweptIdx != sl.candleIndex && c.lowPrice < sl.price && c.closePrice > sl.price) {
                    lowSweptIdx = sl.candleIndex
                    sweeps.add(LiquiditySweep(i, c.xCenter, sl.candleIndex, sl.x, sl.price, sl.y, c.lowPrice, c.lowY, true))
                }
            }
            lastHigh?.let { sh ->
                if (!highBroken && c.closePrice > sh.price) {
                    highBroken = true
                    val type = if (trend == MarketBias.BEARISH) StructureBreakType.CHOCH_BULL else StructureBreakType.BOS_BULL
                    trend = MarketBias.BULLISH
                    breaks.add(StructureBreak(type, sh.candleIndex, i, sh.x, c.xCenter, sh.price, sh.y))
                }
            }
            lastLow?.let { sl ->
                if (!lowBroken && c.closePrice < sl.price) {
                    lowBroken = true
                    val type = if (trend == MarketBias.BULLISH) StructureBreakType.CHOCH_BEAR else StructureBreakType.BOS_BEAR
                    trend = MarketBias.BEARISH
                    breaks.add(StructureBreak(type, sl.candleIndex, i, sl.x, c.xCenter, sl.price, sl.y))
                }
            }
        }
        return StructureEvents(breaks, sweeps)
    }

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
            if (c3.lowPrice - c1.highPrice > 0.0) {
                val bottom = c1.highPrice
                val top = c3.lowPrice
                val filled = (i + 1 until candles.size).any { k -> candles[k].lowPrice <= bottom }
                if (!filled) {
                    active.add(FairValueGap(i - 2, c1.xCenter, lineEndX, top, bottom, priceFit.yAtPrice(top), priceFit.yAtPrice(bottom), true))
                }
            } else if (c1.lowPrice - c3.highPrice > 0.0) {
                val top = c1.lowPrice
                val bottom = c3.highPrice
                val filled = (i + 1 until candles.size).any { k -> candles[k].highPrice >= top }
                if (!filled) {
                    active.add(FairValueGap(i - 2, c1.xCenter, lineEndX, top, bottom, priceFit.yAtPrice(top), priceFit.yAtPrice(bottom), false))
                }
            }
        }
        return active
    }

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
                if (if (brk.isBullish) !c.isBullish else c.isBullish) {
                    obIdx = k
                    break
                }
            }
            if (obIdx == -1 || !usedIndices.add(obIdx)) continue
            val obCandle = candles[obIdx]
            val top = obCandle.highPrice
            val bottom = obCandle.lowPrice
            val invalidated = (breakIdx + 1 until candles.size).any { k ->
                if (brk.isBullish) candles[k].closePrice < bottom else candles[k].closePrice > top
            }
            if (!invalidated) {
                active.add(OrderBlock(obIdx, obCandle.xCenter, lineEndX, top, bottom, priceFit.yAtPrice(top), priceFit.yAtPrice(bottom), brk.isBullish))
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
        return DealingRange(high, low, eq, priceFit.yAtPrice(high), priceFit.yAtPrice(low), priceFit.yAtPrice(eq), candles.last().closePrice <= eq)
    }

    private fun evaluateSignal(
        candles: List<Candle>,
        swingHighs: List<SwingPoint>,
        swingLows: List<SwingPoint>,
        sweeps: List<LiquiditySweep>,
        structureBreaks: List<StructureBreak>,
        inducement: InducementPoint?,
        activeFvgs: List<FairValueGap>,
        activeObs: List<OrderBlock>,
        oteZone: OteZone?,
        supportZones: List<SrZone>,
        resistanceZones: List<SrZone>,
        dealingRange: DealingRange?,
        settings: StrategySettings,
        higherTimeframeBias: MarketBias?,
        higherTimeframeLabel: String?
    ): TradeSignal {
        val mode = settings.signalMode
        val minRr = mode.minRiskReward

        if (!settings.smcEnabled && !settings.ictEnabled && !settings.srEnabled) {
            return TradeSignal(
                direction = SignalDirection.WAIT,
                mode = mode,
                missingReasons = listOf("Enable at least one strategy (SMC/ICT/S&R)"),
                reason = "All strategies disabled"
            )
        }

        val latest = candles.last()
        val entry = latest.closePrice

        val bullChoch = structureBreaks.lastOrNull { it.type == StructureBreakType.CHOCH_BULL }
        val bearChoch = structureBreaks.lastOrNull { it.type == StructureBreakType.CHOCH_BEAR }
        val lastBreak = structureBreaks.lastOrNull()

        val preferBull = when {
            bullChoch != null && bearChoch != null -> bullChoch.breakCandleIndex >= bearChoch.breakCandleIndex
            bullChoch != null -> true
            bearChoch != null -> false
            lastBreak != null -> lastBreak.isBullish
            else -> dealingRange?.isInDiscount == true
        }

        val candidateChoch = if (preferBull) bullChoch else bearChoch
        val candidateSweep = if (preferBull) {
            bullChoch?.let { ch -> sweeps.lastOrNull { it.isBullishSweep && it.candleIndex <= ch.breakCandleIndex } }
                ?: sweeps.lastOrNull { it.isBullishSweep }
        } else {
            bearChoch?.let { ch -> sweeps.lastOrNull { !it.isBullishSweep && it.candleIndex <= ch.breakCandleIndex } }
                ?: sweeps.lastOrNull { !it.isBullishSweep }
        }

        val hasSweep = candidateSweep != null
        val hasStructure = if (mode == SignalMode.SCALP) {
            (lastBreak != null && lastBreak.isBullish == preferBull) || candidateChoch != null
        } else {
            candidateSweep != null && candidateChoch != null && candidateSweep.candleIndex <= candidateChoch.breakCandleIndex
        }

        val touchedFvg = activeFvgs.lastOrNull { it.isBullish == preferBull && isTouching(latest, it.bottomPrice, it.topPrice) }
        val touchedOb = activeObs.lastOrNull { it.isBullish == preferBull && isTouching(latest, it.bottomPrice, it.topPrice) }
        val inOte = oteZone != null && oteZone.isBullish == preferBull && isTouching(latest, oteZone.bottomPrice, oteZone.topPrice)
        val touchedSr = (if (preferBull) supportZones else resistanceZones).firstOrNull { isTouching(latest, it.bottomPrice, it.topPrice) }

        val hasZoneReturn = touchedFvg != null || touchedOb != null || inOte || (mode == SignalMode.SCALP && touchedSr != null)
        val inCorrectHalf = dealingRange?.let { if (preferBull) it.isInDiscount else !it.isInDiscount } ?: true

        val expectedBias = if (preferBull) MarketBias.BULLISH else MarketBias.BEARISH
        val htfOk = if (mode == SignalMode.SCALP) {
            true
        } else {
            higherTimeframeBias != null && higherTimeframeBias == expectedBias
        }

        val rangeSpan = dealingRange?.let { (it.highPrice - it.lowPrice).coerceAtLeast(1e-6) }
            ?: (candles.maxOf { it.highPrice } - candles.minOf { it.lowPrice }).coerceAtLeast(1e-6)
        val slBuffer = rangeSpan * if (mode == SignalMode.SCALP) 0.01 else 0.015

        val slAnchor = when {
            candidateSweep != null -> candidateSweep.extremePrice
            preferBull -> swingLows.lastOrNull()?.price ?: candles.takeLast(5).minOf { it.lowPrice }
            else -> swingHighs.lastOrNull()?.price ?: candles.takeLast(5).maxOf { it.highPrice }
        }
        val sl = if (preferBull) slAnchor - slBuffer else slAnchor + slBuffer
        val risk = if (preferBull) entry - sl else sl - entry

        val rawLiq = if (preferBull) {
            swingHighs.map { it.price }.filter { it > entry }.distinct().sorted()
        } else {
            swingLows.map { it.price }.filter { it < entry }.distinct().sortedDescending()
        }
        val targets = buildTargets(entry, risk, preferBull, minRr, mode, rawLiq)
        val tp1 = targets.getOrNull(0)
        val tp2 = targets.getOrNull(1)
        val tp3 = targets.getOrNull(2)
        val rrTp1 = if (risk > 0.0 && tp1 != null) abs(tp1 - entry) / risk else null
        val hasMinRr = rrTp1 != null && rrTp1 >= minRr

        val checklist = mutableListOf<ChecklistItem>()
        if (settings.smcEnabled) {
            checklist.add(ChecklistItem("Liquidity Sweep", hasSweep))
            checklist.add(ChecklistItem(if (mode == SignalMode.SCALP) "BOS / CHoCH" else "CHoCH After Sweep", hasStructure))
            if (inducement != null) checklist.add(ChecklistItem("Inducement Swept", true))
        }
        checklist.add(ChecklistItem("Zone Return (OB/FVG/OTE/SR)", hasZoneReturn))
        if (settings.ictEnabled) {
            checklist.add(ChecklistItem(if (preferBull) "Discount (≤50%)" else "Premium (≥50%)", inCorrectHalf))
        }
        if (mode == SignalMode.NORMAL) {
            val htfName = higherTimeframeLabel ?: "HTF"
            checklist.add(ChecklistItem("$htfName Agreement", htfOk))
        }
        checklist.add(ChecklistItem("R:R ≥ 1:${String.format("%.1f", minRr)}", hasMinRr))

        val score = checklist.count { it.passed }

        val missing = mutableListOf<String>()
        if (settings.smcEnabled && mode == SignalMode.NORMAL && !hasSweep) missing.add("liquidity sweep")
        if (settings.smcEnabled && !hasStructure) missing.add(if (mode == SignalMode.SCALP) "BOS/CHoCH" else "CHoCH after sweep")
        if (settings.ictEnabled && mode == SignalMode.NORMAL && !inCorrectHalf) {
            missing.add(if (preferBull) "Discount (<50%)" else "Premium (>50%)")
        }
        if (!hasZoneReturn) missing.add("return to FVG/OB/OTE/S&R")
        if (mode == SignalMode.NORMAL && !htfOk) {
            val lbl = higherTimeframeLabel ?: "higher TF"
            missing.add(if (higherTimeframeBias == null) "$lbl not read" else "$lbl disagrees (${higherTimeframeBias.label})")
        }
        if (risk <= 0.0) missing.add("valid SL")
        if (!hasMinRr) missing.add("R:R ≥ 1:${String.format("%.1f", minRr)}")

        val coreStructurePass = !settings.smcEnabled || hasStructure
        val coreSweepPass = !settings.smcEnabled || mode == SignalMode.SCALP || hasSweep
        val coreHalfPass = !settings.ictEnabled || mode == SignalMode.SCALP || inCorrectHalf

        if (coreStructurePass && coreSweepPass && coreHalfPass && hasZoneReturn && htfOk && hasMinRr && risk > 0.0 && tp1 != null) {
            val confluences = buildList {
                if (touchedOb != null) add("OB")
                if (touchedFvg != null) add("FVG")
                if (inOte) add("OTE")
                if (touchedSr != null) add("S/R")
            }.joinToString("+")
            return TradeSignal(
                direction = if (preferBull) SignalDirection.BUY else SignalDirection.SELL,
                mode = mode,
                entryPrice = entry,
                stopLoss = sl,
                tp1 = tp1,
                tp2 = tp2,
                tp3 = tp3,
                riskRewardTp1 = rrTp1,
                checklist = checklist,
                checklistScore = score,
                checklistMax = checklist.size,
                missingReasons = emptyList(),
                reason = "${mode.label}: ${if (hasSweep) "Sweep → " else ""}$confluences in ${if (preferBull) "Discount" else "Premium"} (1:${String.format("%.1f", rrTp1)})"
            )
        }

        return TradeSignal(
            direction = SignalDirection.WAIT,
            mode = mode,
            riskRewardTp1 = rrTp1,
            checklist = checklist,
            checklistScore = score,
            checklistMax = checklist.size,
            missingReasons = missing,
            reason = if (missing.isNotEmpty()) "Missing: ${missing.joinToString(", ")}" else "Setup incomplete"
        )
    }

    private fun isTouching(candle: Candle, bottom: Double, top: Double): Boolean =
        candle.lowPrice <= top && candle.highPrice >= bottom

    private fun buildTargets(
        entry: Double,
        risk: Double,
        isBuy: Boolean,
        minRr: Double,
        mode: SignalMode,
        rawLiquidity: List<Double>
    ): List<Double> {
        val result = mutableListOf<Double>()
        if (risk <= 0.0) return result
        val minTp1 = if (isBuy) entry + risk * minRr else entry - risk * minRr

        for (liq in rawLiquidity.filter { if (isBuy) it >= minTp1 else it <= minTp1 }) {
            if (result.isEmpty() || abs(liq - result.last()) >= risk * 0.25) {
                result.add(liq)
                if (result.size == 3) break
            }
        }
        if (result.isEmpty() && mode == SignalMode.SCALP) {
            result.add(minTp1)
        }
        if (result.isNotEmpty()) {
            val step = if (mode == SignalMode.SCALP) 0.75 else 1.0
            var mult = minRr + step
            while (result.size < 3) {
                val candidate = if (isBuy) entry + risk * mult else entry - risk * mult
                if (abs(candidate - result.last()) >= risk * 0.25) result.add(candidate)
                mult += step
            }
        }
        return result
    }
}
