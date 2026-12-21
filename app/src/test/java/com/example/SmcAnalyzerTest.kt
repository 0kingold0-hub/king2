package com.example

import com.example.analysis.AnalysisStatus
import com.example.analysis.Candle
import com.example.analysis.MarketBias
import com.example.analysis.PriceAxisFit
import com.example.analysis.PriceAxisSample
import com.example.analysis.SignalDirection
import com.example.analysis.SmcAnalyzer
import com.example.analysis.TimeframeBiasStore
import com.example.reading.CandlePixelReader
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
    fun `rejects fewer than 30 candles with cannot read message`() {
        val candles = (0 until 29).map { i -> makeCandle(i, 100.0, 102.0, 99.0, 101.0) }
        val result = SmcAnalyzer.analyzeCandles(candles, perfectFit)
        assertEquals(AnalysisStatus.CANNOT_READ, result.status)
        assertEquals(SmcAnalyzer.CANNOT_READ_MESSAGE, result.message)
        assertEquals(SignalDirection.WAIT, result.signal.direction)
    }

    @Test
    fun `rejects poor price axis fit with cannot read message`() {
        val poorFit = PriceAxisFit(slope = -1.0, intercept = 2000.0, rSquared = 0.85, sampleCount = 5)
        val candles = (0 until 35).map { i -> makeCandle(i, 100.0, 102.0, 99.0, 101.0) }
        val result = SmcAnalyzer.analyzeCandles(candles, poorFit)
        assertEquals(AnalysisStatus.CANNOT_READ, result.status)
        assertEquals(SmcAnalyzer.CANNOT_READ_MESSAGE, result.message)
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
    fun `detects FVG and hides it once filled`() {
        val unfilledCandles = listOf(
            makeCandle(0, 100.0, 102.0, 99.0, 101.5),
            makeCandle(1, 101.5, 108.0, 101.5, 107.5),
            makeCandle(2, 107.5, 110.0, 105.0, 109.0), // Bull FVG: [102.0, 105.0]
            makeCandle(3, 109.0, 111.0, 106.0, 110.0)  // Does not dip to 102 -> still active
        )
        val unfilled = SmcAnalyzer.detectActiveFvgs(unfilledCandles, perfectFit, 500f)
        assertEquals(1, unfilled.size)
        assertTrue(unfilled.first().isBullish)
        assertEquals(102.0, unfilled.first().bottomPrice, 0.01)
        assertEquals(105.0, unfilled.first().topPrice, 0.01)

        val filledCandles = unfilledCandles + makeCandle(4, 110.0, 110.0, 101.5, 108.0) // Wicks through bottom 102 -> filled
        val filled = SmcAnalyzer.detectActiveFvgs(filledCandles, perfectFit, 500f)
        assertTrue(filled.isEmpty())
    }

    @Test
    fun `detects sweep then CHoCH and produces WAIT when price has not returned to FVG or OB`() {
        val candles = mutableListOf<Candle>()
        // Build a clear downtrend making swing low at ~100 and swing high at ~112
        val prices = listOf(
            // Initial descent (0..11)
            Triple(120.0, 121.0, 118.0), // 0
            Triple(118.0, 119.0, 116.0), // 1
            Triple(116.0, 117.0, 114.0), // 2
            Triple(114.0, 115.0, 112.0), // 3
            Triple(112.0, 113.0, 110.0), // 4
            Triple(110.0, 111.0, 108.0), // 5
            Triple(108.0, 109.0, 106.0), // 6
            Triple(106.0, 107.0, 104.0), // 7
            Triple(104.0, 104.5, 100.0), // 8 swing low @ 100
            Triple(100.5, 103.5, 100.5), // 9
            Triple(103.0, 105.0, 102.5), // 10
            Triple(105.0, 108.0, 104.5), // 11 swing high @ 108
            Triple(107.5, 107.5, 104.0), // 12
            Triple(104.0, 104.5, 101.0), // 13
            Triple(101.0, 102.0, 99.0),  // 14 BOS bear close @ 99.5
            Triple(99.5, 101.0, 98.0),   // 15 swing low @ 98
            Triple(98.5, 101.5, 98.5),   // 16
            Triple(101.5, 104.0, 101.0), // 17
            Triple(104.0, 107.0, 103.5), // 18 swing high @ 107
            Triple(106.5, 106.5, 103.0), // 19
            Triple(103.0, 103.5, 100.5), // 20
            Triple(100.5, 101.5, 96.5),  // 21 Sweep below 98 (low 96.5, close 99.5!)
            Triple(99.5, 103.0, 99.0),   // 22 displacement
            Triple(103.0, 109.0, 102.5), // 23 CHoCH bull close above 107!
            Triple(108.5, 110.0, 107.5), // 24
            Triple(110.0, 111.5, 109.0), // 25
            Triple(111.5, 113.0, 110.5), // 26
            Triple(113.0, 114.5, 112.0), // 27
            Triple(114.5, 116.0, 113.5), // 28
            Triple(116.0, 117.5, 115.0)  // 29 still far above OB/FVG in Premium -> WAIT
        )
        prices.forEachIndexed { idx, (o, h, l) ->
            val close = when (idx) {
                21 -> 99.5 // close back above swept low 98!
                23 -> 108.5 // body close above swing high 107!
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
        assertEquals(SignalDirection.WAIT, result.signal.direction)
        assertTrue(result.signal.checklistScore in 1..5)
    }

    @Test
    fun `PriceLinearFitter rejects OCR outlier and recovers true slope`() {
        // True mapping: price = -0.5 * y + 45000.0
        val samples = listOf(
            PriceAxisSample(44900.0, 200f),
            PriceAxisSample(44850.0, 300f),
            PriceAxisSample(44800.0, 400f),
            PriceAxisSample(44750.0, 500f),
            PriceAxisSample(44700.0, 600f),
            PriceAxisSample(12345.0, 450f) // OCR garbage outlier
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
    fun `TimeframeBiasStore remembers bias per timeframe and formats age`() {
        val store = TimeframeBiasStore()
        val baseTime = 1_000_000L
        store.record("BTCUSDm", "H1", MarketBias.BULLISH, "BOS_BULL", nowMs = baseTime)
        store.record("BTCUSDm", "M5", MarketBias.BEARISH, "CHOCH_BEAR", nowMs = baseTime + 120_000L)

        assertEquals(MarketBias.BULLISH, store.get("BTCUSDm", "H1")?.bias)
        assertEquals(MarketBias.BEARISH, store.get("BTCUSDm", "M5")?.bias)
        assertEquals("2m ago", TimeframeBiasStore.formatAge(baseTime, baseTime + 120_000L))
        assertEquals("45s ago", TimeframeBiasStore.formatAge(baseTime, baseTime + 45_000L))
        assertEquals(2, store.allForSymbol("BTCUSDm").size)
        assertFalse(store.allForSymbol("XAUUSD").isNotEmpty())
    }
}
