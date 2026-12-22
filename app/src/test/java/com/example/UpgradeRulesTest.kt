package com.example

import com.example.analysis.ActiveTrade
import com.example.analysis.Candle
import com.example.analysis.DealingRange
import com.example.analysis.LotSizeCalculator
import com.example.analysis.MarketBias
import com.example.analysis.PriceAxisFit
import com.example.analysis.SignalDirection
import com.example.analysis.SignalMode
import com.example.analysis.SmcAnalyzer
import com.example.analysis.SrZoneDetector
import com.example.analysis.StrategySettings
import com.example.analysis.SwingPoint
import com.example.analysis.TradeEventType
import com.example.analysis.TradeJournalStore
import com.example.analysis.TradeOutcome
import com.example.analysis.TradeSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradeRulesTest {

    private val fit = PriceAxisFit(slope = -1.0, intercept = 2000.0, rSquared = 1.0, sampleCount = 8)

    private fun bar(i: Int, o: Double, h: Double, l: Double, c: Double) = Candle(
        index = i,
        xCenter = 40f + i * 10f,
        xLeft = 36f + i * 10f,
        xRight = 44f + i * 10f,
        openY = fit.yAtPrice(o),
        closeY = fit.yAtPrice(c),
        highY = fit.yAtPrice(h),
        lowY = fit.yAtPrice(l),
        openPrice = o,
        closePrice = c,
        highPrice = h,
        lowPrice = l,
        isBullish = c >= o
    )

    @Test
    fun `SrZoneDetector requires 2+ touches caps at 3 each and flips on body close`() {
        val candles = (0 until 25).map { i ->
            if (i >= 22) bar(i, 111.0, 115.0, 110.5, 114.0) // Body close holds ABOVE resistance 110 -> flip to support!
            else bar(i, 105.0, 108.0, 102.0, 106.0)
        }
        val swings = listOf(
            // Resistance @ ~110 with 2 touches -> flipped to Support by bar 22 close @ 114
            SwingPoint(2, 60f, 110.0, fit.yAtPrice(110.0), isHigh = true),
            SwingPoint(8, 120f, 110.2, fit.yAtPrice(110.2), isHigh = true),
            // Support levels (3 distinct + 1 extra to test max 3 cap)
            SwingPoint(3, 70f, 100.0, fit.yAtPrice(100.0), isHigh = false),
            SwingPoint(9, 130f, 100.1, fit.yAtPrice(100.1), isHigh = false),
            SwingPoint(4, 80f, 95.0, fit.yAtPrice(95.0), isHigh = false),
            SwingPoint(10, 140f, 95.1, fit.yAtPrice(95.1), isHigh = false),
            SwingPoint(5, 90f, 90.0, fit.yAtPrice(90.0), isHigh = false),
            SwingPoint(11, 150f, 90.1, fit.yAtPrice(90.1), isHigh = false),
            // Unconfirmed single touch -> MUST NOT become a zone
            SwingPoint(14, 180f, 140.0, fit.yAtPrice(140.0), isHigh = true)
        )
        val res = SrZoneDetector.detect(candles, swings, fit)
        assertTrue("Expected flipped resistance zone to become support", res.supportZones.any { it.isFlipped && !it.isResistance })
        assertTrue("Must cap support zones at 3", res.supportZones.size <= SrZoneDetector.MAX_SUPPORT_ZONES)
        assertTrue("Must cap resistance zones at 3", res.resistanceZones.size <= SrZoneDetector.MAX_RESISTANCE_ZONES)
        assertFalse("Single touch must not create zone", res.resistanceZones.any { it.midPrice > 135.0 })
    }

    @Test
    fun `OTE 62-79 percent zone calculates correctly for bullish and bearish ranges`() {
        val dr = DealingRange(highPrice = 200.0, lowPrice = 100.0, equilibriumPrice = 150.0, highY = 1800f, lowY = 1900f, equilibriumY = 1850f, isInDiscount = true)

        val bullOte = SmcAnalyzer.computeOteZone(dr, MarketBias.BULLISH, fit)!!
        assertEquals(138.0, bullOte.topPrice, 0.01)    // 200 - 62
        assertEquals(121.0, bullOte.bottomPrice, 0.01) // 200 - 79

        val bearOte = SmcAnalyzer.computeOteZone(dr, MarketBias.BEARISH, fit)!!
        assertEquals(179.0, bearOte.topPrice, 0.01)    // 100 + 79
        assertEquals(162.0, bearOte.bottomPrice, 0.01) // 100 + 62
    }

    @Test
    fun `KillZone returns null when time is unreadable and detects valid sessions`() {
        assertNull(SmcAnalyzer.detectKillZone(null))
        assertNull(SmcAnalyzer.detectKillZone("no time here"))
        assertEquals("Asian", SmcAnalyzer.detectKillZone("22 Dec 02:15")?.name)
        assertEquals("London", SmcAnalyzer.detectKillZone("22 Dec 08:30")?.name)
        assertEquals("NY AM", SmcAnalyzer.detectKillZone("22 Dec 13:45")?.name)
        assertEquals("NY PM", SmcAnalyzer.detectKillZone("22 Dec 19:00")?.name)
    }

    @Test
    fun `strategy toggles hide disabled layers and explain when all are off`() {
        val candles = (0 until 25).map { i -> bar(i, 100.0 + i, 102.0 + i, 99.0 + i, 101.0 + i) }
        val allOff = StrategySettings(smcEnabled = false, ictEnabled = false, srEnabled = false)
        val res = SmcAnalyzer.analyzeCandles(candles, fit, settings = allOff)
        assertTrue(res.activeFvgs.isEmpty())
        assertTrue(res.activeOrderBlocks.isEmpty())
        assertTrue(res.supportZones.isEmpty())
        assertTrue(res.resistanceZones.isEmpty())
        assertNull(res.oteZone)
        assertEquals(SignalDirection.WAIT, res.signal?.direction)
        assertEquals("All strategies disabled", res.signal?.reason)
    }

    @Test
    fun `NORMAL mode requires HTF agreement while SCALP mode does not`() {
        val candles = (0 until 25).map { i -> bar(i, 100.0, 103.0, 99.0, 101.0) }
        val normalRes = SmcAnalyzer.analyzeCandles(
            candles, fit,
            settings = StrategySettings(signalMode = SignalMode.NORMAL),
            higherTimeframeBias = null,
            higherTimeframeLabel = "H1"
        )
        assertEquals(SignalDirection.WAIT, normalRes.signal?.direction)
        assertTrue(normalRes.signal!!.missingReasons.any { it.contains("H1") })

        val scalpRes = SmcAnalyzer.analyzeCandles(
            candles, fit,
            settings = StrategySettings(signalMode = SignalMode.SCALP),
            higherTimeframeBias = null,
            higherTimeframeLabel = "H1"
        )
        assertFalse(scalpRes.signal!!.missingReasons.any { it.contains("H1") })
    }

    @Test
    fun `TradeJournalStore freezes single trade and counts SL plus TP in same candle as LOSS`() {
        val store = TradeJournalStore(context = null)
        val sig = TradeSignal(
            direction = SignalDirection.BUY,
            mode = SignalMode.NORMAL,
            entryPrice = 100.0,
            stopLoss = 95.0,
            tp1 = 105.0,
            tp2 = 110.0,
            tp3 = 115.0,
            riskRewardTp1 = 1.0,
            reason = "Test setup"
        )
        val opened = store.openTradeIfNone("XAUUSD", "M5", sig, nowMs = 1000L)
        assertNotNull(opened)
        // Only ONE active trade at a time
        assertNull(store.openTradeIfNone("XAUUSD", "M5", sig, nowMs = 1100L))

        // TP1 hit keeps trade open and does NOT move Entry/SL/TP1-3
        val tp1Res = store.evaluateCandle(bar(1, 100.0, 106.0, 99.0, 105.0), nowMs = 2000L)
        assertEquals(TradeEventType.TP1_HIT, tp1Res.event)
        assertTrue(tp1Res.updatedTrade!!.tp1Hit)
        assertEquals(95.0, tp1Res.updatedTrade!!.stopLoss, 0.001)
        assertEquals(100.0, tp1Res.updatedTrade!!.entryPrice, 0.001)

        // Same candle hits BOTH SL (94) and TP3 (120) -> MUST count as LOSS!
        val bothRes = store.evaluateCandle(bar(2, 105.0, 120.0, 94.0, 118.0), nowMs = 3000L)
        assertEquals(TradeEventType.SL_LOSS, bothRes.event)
        assertNull(bothRes.updatedTrade)
        assertEquals(TradeOutcome.LOSS, bothRes.closedEntry!!.outcome)
        assertEquals("SL (same candle)", bothRes.closedEntry!!.exitReason)
        assertEquals(-1.0, bothRes.closedEntry!!.rMultiple, 0.001)
        assertEquals(1, store.getSummary().losses)

        // Search can resume now -> open new trade & hit TP3 cleanly = WIN!
        val second = store.openTradeIfNone("XAUUSD", "M5", sig, nowMs = 4000L)
        assertNotNull(second)
        val winRes = store.evaluateCandle(bar(3, 101.0, 116.0, 98.0, 115.0), nowMs = 5000L)
        assertEquals(TradeEventType.TP3_WIN, winRes.event)
        assertEquals(TradeOutcome.WIN, winRes.closedEntry!!.outcome)
        assertEquals(3.0, winRes.closedEntry!!.rMultiple, 0.001)
        assertEquals(1, store.getSummary().wins)
        assertEquals(50, store.getSummary().winRatePercent)
    }

    @Test
    fun `LotSizeCalculator computes Gold Forex BTC lots and rejects invalid inputs`() {
        val gold = LotSizeCalculator.calculate(1000.0, 1.0, 5.0, LotSizeCalculator.CONTRACT_GOLD)
        assertTrue(gold.isValid)
        assertEquals(10.0, gold.riskAmount, 0.001)
        assertEquals(0.02, gold.lots, 0.001)

        val fx = LotSizeCalculator.calculate(1000.0, 2.0, 0.0020, LotSizeCalculator.CONTRACT_FOREX)
        assertTrue(fx.isValid)
        assertEquals(0.10, fx.lots, 0.001)

        val btc = LotSizeCalculator.calculate(500.0, 2.0, 500.0, LotSizeCalculator.CONTRACT_BTC)
        assertTrue(btc.isValid)
        assertEquals(0.02, btc.lots, 0.001)

        val bad = LotSizeCalculator.calculate(1000.0, 0.0, 5.0, LotSizeCalculator.CONTRACT_GOLD)
        assertFalse(bad.isValid)
    }
}
