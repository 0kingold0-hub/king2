package com.example

import com.example.analysis.AnalysisStatus
import com.example.analysis.Candle
import com.example.analysis.ChartRegion
import com.example.analysis.MarketBias
import com.example.analysis.PriceAxisFit
import com.example.analysis.PriceAxisSample
import com.example.analysis.SignalDirection
import com.example.analysis.SmcAnalyzer
import com.example.analysis.SwingPoint
import com.example.analysis.TimeframeBiasStore
import com.example.analysis.TrendLineStore
import com.example.reading.CandlePixelReader
import com.example.reading.ChartChangeDetector
import com.example.reading.ChartChangeType
import com.example.reading.PriceLinearFitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmcAnalyzerTest {

    // Simple synthetic linear fit: price = -1.0 * y + 2000.0  (slope=-1, intercept=2000, R²=1.0)
    private val perfectFit = PriceAxisFit(
        slope = -1.0,
        intercept = 2000.0,
        rSquared = 1.0,
        sampleCount = 10
    )

    private fun makeCandle(
        index: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double
    ): Candle {
        val x = 50f + index * 12f
        return Candle(
            index = index,
            xCenter = x,
            xLeft = x - 4f,
            xRight = x + 4f,
            openY = perfectFit.yAtPrice(open),
            closeY = perfectFit.yAtPrice(close),
            highY = perfectFit.yAtPrice(high),
            lowY = perfectFit.yAtPrice(low),
            openPrice = open,
            closePrice = close,
            highPrice = high,
            lowPrice = low,
            isBullish = close >= open
        )
    }

    @Test
    fun `zero candles returns null signal and real diagnostic reason`() {
        val result = SmcAnalyzer.analyzeCandles(emptyList(), perfectFit)
        assertEquals(AnalysisStatus.CANNOT_READ, result.status)
        assertEquals(0, result.candleCount)
        assertNull("Must never show a signal or score when 0 candles detected", result.signal)
        assertNotNull(result.message)
        assertTrue(result.message!!.contains("0 candles"))
    }

    @Test
    fun `rejects fewer than MIN_CANDLES with real reason and null signal`() {
        val candles = (0 until 19).map { i -> makeCandle(i, 100.0, 102.0, 99.0, 101.0) }
        val result = SmcAnalyzer.analyzeCandles(candles, perfectFit)
        assertEquals(AnalysisStatus.CANNOT_READ, result.status)
        assertEquals(19, result.candleCount)
        assertNull("Must never show a signal or score when unreadable", result.signal)
        assertNotNull(result.message)
        assertTrue(result.message!!.contains(SmcAnalyzer.CANNOT_READ_MESSAGE))
        assertTrue(result.message!!.contains("19"))
    }

    @Test
    fun `rejects poor price axis fit with null signal`() {
        val poorFit = PriceAxisFit(slope = -1.0, intercept = 2000.0, rSquared = 0.85, sampleCount = 5)
        val candles = (0 until 35).map { i -> makeCandle(i, 100.0, 102.0, 99.0, 101.0) }
        val result = SmcAnalyzer.analyzeCandles(candles, poorFit)
        assertEquals(AnalysisStatus.CANNOT_READ, result.status)
        assertNull(result.signal)
        assertTrue(result.message!!.contains(SmcAnalyzer.CANNOT_READ_MESSAGE))
    }

    @Test
    fun `detects 2-left 2-right fractal swing high and low`() {
        val candles = listOf(
            makeCandle(0, 100.0, 101.0, 99.0, 100.5),
            makeCandle(1, 100.5, 103.0, 100.0, 102.5),
            makeCandle(2, 102.5, 106.0, 102.0, 104.0), // Swing High @ 106
            makeCandle(3, 104.0, 104.5, 101.0, 101.5),
            makeCandle(4, 101.5, 102.0, 98.0, 98.5),
            makeCandle(5, 98.5, 99.0, 95.0, 97.5),    // Swing Low @ 95
            makeCandle(6, 97.5, 99.5, 96.5, 99.0),
            makeCandle(7, 99.0, 101.0, 98.5, 100.5)
        )
        val swings = SmcAnalyzer.detectSwings(candles)
        assertTrue(swings.any { it.isHigh && it.candleIndex == 2 && it.price == 106.0 })
        assertTrue(swings.any { !it.isHigh && it.candleIndex == 5 && it.price == 95.0 })
    }

    @Test
    fun `builds auto trend lines from last two swing highs and lows`() {
        val highs = listOf(
            SwingPoint(2, 100f, 110.0, perfectFit.yAtPrice(110.0), isHigh = true),
            SwingPoint(8, 200f, 105.0, perfectFit.yAtPrice(105.0), isHigh = true)
        )
        val lows = listOf(
            SwingPoint(4, 120f, 95.0, perfectFit.yAtPrice(95.0), isHigh = false),
            SwingPoint(10, 220f, 98.0, perfectFit.yAtPrice(98.0), isHigh = false)
        )
        val lines = SmcAnalyzer.buildAutoTrendLines(highs, lows, lineEndX = 300f, priceFit = perfectFit)
        assertEquals(2, lines.size)

        val upper = lines.first { it.isUpperResistance }
        assertEquals(100.0, upper.p2Price, 0.01) // slope = -5/100, projected +100px = 105 - 5 = 100

        val lower = lines.first { !it.isUpperResistance }
        assertEquals(100.4, lower.p2Price, 0.01) // slope = +3/100, projected +80px = 98 + 2.4 = 100.4
    }

    @Test
    fun `detects FVG and hides it once filled`() {
        val unfilledCandles = listOf(
            makeCandle(0, 100.0, 102.0, 99.0, 101.5),
            makeCandle(1, 101.5, 108.0, 101.5, 107.5),
            makeCandle(2, 107.5, 110.0, 105.0, 109.0), // Bull FVG: [102.0, 105.0]
            makeCandle(3, 109.0, 111.0, 106.0, 110.0)
        )
        val unfilled = SmcAnalyzer.detectActiveFvgs(unfilledCandles, perfectFit, 500f)
        assertEquals(1, unfilled.size)
        assertTrue(unfilled.first().isBullish)
        assertEquals(102.0, unfilled.first().bottomPrice, 0.01)
        assertEquals(105.0, unfilled.first().topPrice, 0.01)

        val filledCandles = unfilledCandles + makeCandle(4, 110.0, 110.0, 101.5, 108.0)
        val filled = SmcAnalyzer.detectActiveFvgs(filledCandles, perfectFit, 500f)
        assertTrue(filled.isEmpty())
    }

    @Test
    fun `detects sweep then CHoCH and produces WAIT when price has not returned to FVG or OB`() {
        val candles = mutableListOf<Candle>()
        val prices = listOf(
            Triple(120.0, 121.0, 118.0),
            Triple(118.0, 119.0, 116.0),
            Triple(116.0, 117.0, 114.0),
            Triple(114.0, 115.0, 112.0),
            Triple(112.0, 113.0, 110.0),
            Triple(110.0, 111.0, 108.0),
            Triple(108.0, 109.0, 106.0),
            Triple(106.0, 107.0, 104.0),
            Triple(104.0, 104.5, 100.0),
            Triple(100.5, 103.5, 100.5),
            Triple(103.0, 105.0, 102.5),
            Triple(105.0, 108.0, 104.5),
            Triple(107.5, 107.5, 104.0),
            Triple(104.0, 104.5, 101.0),
            Triple(101.0, 102.0, 99.0),
            Triple(99.5, 101.0, 98.0),
            Triple(98.5, 101.5, 98.5),
            Triple(101.5, 104.0, 101.0),
            Triple(104.0, 107.0, 103.5),
            Triple(106.5, 106.5, 103.0),
            Triple(103.0, 103.5, 100.5),
            Triple(100.5, 101.5, 96.5),
            Triple(99.5, 103.0, 99.0),
            Triple(103.0, 109.0, 102.5),
            Triple(108.5, 110.0, 107.5),
            Triple(110.0, 111.5, 109.0),
            Triple(111.5, 113.0, 110.5),
            Triple(113.0, 114.5, 112.0),
            Triple(114.5, 116.0, 113.5),
            Triple(116.0, 117.5, 115.0)
        )
        prices.forEachIndexed { idx, (o, h, l) ->
            val close = when (idx) {
                21 -> 99.5
                23 -> 108.5
                else -> (o + h + l) / 3.0
            }
            candles.add(makeCandle(idx, o, h, l, close))
        }

        val result = SmcAnalyzer.analyzeCandles(candles, perfectFit, symbol = "BTCUSDm", timeframe = "M5")
        assertEquals(AnalysisStatus.ANALYZED, result.status)
        assertNotNull("Expected a bullish liquidity sweep", result.latestSweep)
        assertTrue(result.latestSweep!!.isBullishSweep)
        assertNotNull("Expected a bullish CHoCH", result.latestChoch)
        assertTrue(result.latestChoch!!.isBullish)
        assertNotNull(result.signal)
        assertEquals(SignalDirection.WAIT, result.signal!!.direction)
        assertTrue(result.signal!!.checklistScore in 1..5)
        assertNotNull(result.candleAnchor)
    }

    @Test
    fun `PriceLinearFitter rejects OCR outlier and recovers true slope`() {
        val samples = listOf(
            PriceAxisSample(44900.0, 200f),
            PriceAxisSample(44850.0, 300f),
            PriceAxisSample(44800.0, 400f),
            PriceAxisSample(44750.0, 500f),
            PriceAxisSample(44700.0, 600f),
            PriceAxisSample(12345.0, 450f)
        )
        val fit = PriceLinearFitter.fit(samples)
        assertNotNull(fit)
        assertTrue(fit!!.isReliable)
        assertEquals(-0.5, fit.slope, 0.001)
        assertEquals(45000.0, fit.intercept, 1.0)
        assertEquals(44800.0, fit.priceAtY(400f), 0.5)
        assertEquals(400f, fit.yAtPrice(44800.0), 1.0f)
    }

    @Test
    fun `PriceLinearFitter rejects positive slope`() {
        val badSamples = listOf(
            PriceAxisSample(100.0, 100f),
            PriceAxisSample(200.0, 200f),
            PriceAxisSample(300.0, 300f),
            PriceAxisSample(400.0, 400f)
        )
        assertNull(PriceLinearFitter.fit(badSamples))
    }

    @Test
    fun `CandlePixelReader classifies MT5 teal and red pixels and ignores gray separators`() {
        val teal = 0xFF008060.toInt()
        val red = 0xFFE53935.toInt()
        val gray = 0xFF444444.toInt()
        val white = 0xFFFFFFFF.toInt()

        assertEquals(1, CandlePixelReader.classifyCandlePixel(teal))
        assertEquals(2, CandlePixelReader.classifyCandlePixel(red))
        assertEquals(0, CandlePixelReader.classifyCandlePixel(gray))
        assertEquals(0, CandlePixelReader.classifyCandlePixel(white))
    }

    @Test
    fun `TimeframeBiasStore dashboard covers M1 to D1 with Not read for unopened timeframes`() {
        val store = TimeframeBiasStore()
        val baseTime = 1_000_000L
        store.record("BTCUSDm", "H1", MarketBias.BULLISH, "BOS ↑", nowMs = baseTime)
        store.record("BTCUSDm", "M5", MarketBias.BEARISH, "CHoCH ↓", nowMs = baseTime + 120_000L)

        val rows = store.dashboardRows("BTCUSDm", nowMs = baseTime + 165_000L)
        assertEquals(listOf("M1", "M5", "M15", "H1", "H4", "D1"), rows.map { it.timeframe })

        val m1 = rows.first { it.timeframe == "M1" }
        assertFalse(m1.isRead)
        assertEquals("Not read", m1.ageText)

        val m5 = rows.first { it.timeframe == "M5" }
        assertTrue(m5.isRead)
        assertEquals(MarketBias.BEARISH, m5.bias)
        assertEquals("CHoCH ↓", m5.lastStructure)
        assertEquals("45s ago", m5.ageText)

        val h1 = rows.first { it.timeframe == "H1" }
        assertTrue(h1.isRead)
        assertEquals(MarketBias.BULLISH, h1.bias)
        assertEquals("BOS ↑", h1.lastStructure)
        assertEquals("2m ago", h1.ageText)

        assertFalse(store.allForSymbol("XAUUSD").isNotEmpty())
    }

    @Test
    fun `TrendLineStore keeps and deletes lines per symbol and timeframe`() {
        val store = TrendLineStore(context = null)
        store.addLine("BTCUSDm", "M5", 45000.0, -20f, 45200.0, -5f, nowMs = 100L)
        store.addLine("BTCUSDm", "M5", 44800.0, -15f, 44900.0, -2f, nowMs = 200L)
        store.addLine("BTCUSDm", "H1", 44000.0, -10f, 46000.0, -1f, nowMs = 300L)

        assertEquals(2, store.getLines("BTCUSDm", "M5").size)
        assertEquals(1, store.getLines("BTCUSDm", "H1").size)
        assertTrue(store.getLines("XAUUSD", "M5").isEmpty())

        assertTrue(store.deleteLastLine("BTCUSDm", "M5"))
        assertEquals(1, store.getLines("BTCUSDm", "M5").size)
        assertEquals(1, store.getLines("BTCUSDm", "H1").size)

        store.clearLines("BTCUSDm", "M5")
        assertTrue(store.getLines("BTCUSDm", "M5").isEmpty())
        assertEquals(1, store.getLines("BTCUSDm", "H1").size)
    }

    @Test
    fun `ChartChangeDetector ignores forming candle and bid ask line ticks but detects pan`() {
        val w = 400
        val h = 400
        val region = ChartRegion(
            left = 0,
            top = 0,
            right = w,
            bottom = h,
            priceAxisLeft = 340,
            priceAxisRight = w,
            headerBottom = 20,
            isDarkChart = false
        )
        val white = 0xFFFFFFFF.toInt()
        val teal = 0xFF008060.toInt()
        val red = 0xFFE53935.toInt()

        fun buildFrame(shiftX: Int, formingHeight: Int, bidY: Int): IntArray {
            val px = IntArray(w * h) { white }
            // Historical candles (x = 20..260) with varied heights like a real chart
            for (i in 0 until 20) {
                val xCenter = 20 + i * 12 + shiftX
                val color = if (i % 2 == 0) teal else red
                val yTop = 80 + ((i * 37) % 140)
                val yBot = yTop + 55
                for (x in (xCenter - 2)..(xCenter + 2)) {
                    if (x in 0 until region.priceAxisLeft) {
                        for (y in yTop..yBot) px[y * w + x] = color
                    }
                }
            }
            // Rightmost forming candle (inside right 15% ignored strip x > 289)
            for (x in 310..318) {
                for (y in (180 - formingHeight)..220) px[y * w + x] = teal
            }
            // Full-width horizontal bid line across chart
            for (x in 0 until region.priceAxisLeft) {
                px[bidY * w + x] = teal
            }
            return px
        }

        val detector = ChartChangeDetector()
        val frame1 = buildFrame(shiftX = 0, formingHeight = 30, bidY = 175)
        assertEquals(ChartChangeType.PAN_ZOOM_OR_SWITCH, detector.detectChange(frame1, w, h, region))

        // Only forming candle height + bid line Y move -> MUST be ignored!
        val frameTick = buildFrame(shiftX = 0, formingHeight = 75, bidY = 152)
        assertEquals(ChartChangeType.NONE, detector.detectChange(frameTick, w, h, region))

        // Historical candles shift horizontally (user panned) -> MUST trigger re-analysis!
        val framePanned = buildFrame(shiftX = 30, formingHeight = 75, bidY = 152)
        assertEquals(ChartChangeType.PAN_ZOOM_OR_SWITCH, detector.detectChange(framePanned, w, h, region))
    }
}
