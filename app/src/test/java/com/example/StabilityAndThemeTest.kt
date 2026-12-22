package com.example

import com.example.analysis.AnalysisStatus
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.MarketBias
import com.example.analysis.PriceAxisSample
import com.example.analysis.SmcAnalyzer
import com.example.reading.CandlePixelReader
import com.example.reading.ChartChangeDetector
import com.example.reading.ChartChangeType
import com.example.reading.ChartRegionDetector
import com.example.reading.MaskRect
import com.example.reading.OverlayPixelMasker
import com.example.reading.PriceLinearFitter
import com.example.state.OverlayStateHolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class StabilityAndThemeTest {

    @Test
    fun `detects white light and black dark MT5 themes automatically`() {
        val w = 400
        val h = 800
        val whiteFrame = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val blackFrame = IntArray(w * h) { 0xFF000000.toInt() }
        val charcoalFrame = IntArray(w * h) { 0xFF14181F.toInt() }

        assertFalse(OverlayPixelMasker.sampleChartBackground(whiteFrame, w, h)!!.isDarkChart)
        assertTrue(OverlayPixelMasker.sampleChartBackground(blackFrame, w, h)!!.isDarkChart)
        assertTrue(OverlayPixelMasker.sampleChartBackground(charcoalFrame, w, h)!!.isDarkChart)
    }

    @Test
    fun `distinguishes single-app capture from whole-screen bubble capture and masks bubble cleanly`() {
        val w = 600
        val h = 1000
        val chartBg = 0xFF000000.toInt()
        val bubbleBg = 0xFF111720.toInt()
        val bubbleBorder = 0xFFE5B84B.toInt()
        val bubbleRect = MaskRect(left = 20, top = 700, right = 180, bottom = 790)

        // Case 1: Single-app MT5 capture (no bubble pixels in frame)
        val singleAppFrame = IntArray(w * h) { chartBg }
        assertFalse(
            "Pure dark MT5 chart must not false-positive as whole-screen bubble",
            OverlayPixelMasker.isOverlayBubbleVisibleInFrame(
                singleAppFrame, w, h, bubbleRect, bubbleBg, bubbleBorder
            )
        )

        // Case 2: Whole-screen capture (bubble drawn at exact bounds with gold border)
        val wholeFrame = IntArray(w * h) { chartBg }
        for (y in bubbleRect.top until bubbleRect.bottom) {
            for (x in bubbleRect.left until bubbleRect.right) {
                val isBorder = y <= bubbleRect.top + 1 || y >= bubbleRect.bottom - 2 ||
                    x <= bubbleRect.left + 1 || x >= bubbleRect.right - 2
                wholeFrame[y * w + x] = if (isBorder) bubbleBorder else bubbleBg
            }
        }
        assertTrue(
            "Bubble with matching bg and border must be detected as whole-screen capture",
            OverlayPixelMasker.isOverlayBubbleVisibleInFrame(
                wholeFrame, w, h, bubbleRect, bubbleBg, bubbleBorder
            )
        )

        // Masking removes all bubble pixels back to chart background
        OverlayPixelMasker.maskRect(wholeFrame, w, h, bubbleRect, chartBg, paddingPx = 2)
        assertFalse(
            OverlayPixelMasker.isOverlayBubbleVisibleInFrame(
                wholeFrame, w, h, bubbleRect, bubbleBg, bubbleBorder
            )
        )
        assertEquals(chartBg, wholeFrame[745 * w + 100])
    }

    @Test
    fun `invertPixelsForDarkOcr turns white text on black background into dark text on white`() {
        val pixels = intArrayOf(
            0xFF000000.toInt(), // dark chart background -> white
            0xFFFFFFFF.toInt(), // bright white price digit -> dark
            0xFFE0E0E0.toInt()  // light gray label -> dark
        )
        OverlayPixelMasker.invertPixelsForDarkOcr(pixels)
        val bgR = (pixels[0] shr 16) and 0xFF
        val digit1R = (pixels[1] shr 16) and 0xFF
        val digit2R = (pixels[2] shr 16) and 0xFF
        assertTrue("Expected white background after inversion, got $bgR", bgR >= 245)
        assertTrue("Expected dark digit after inversion, got $digit1R", digit1R <= 30)
        assertTrue("Expected dark gray digit after inversion, got $digit2R", digit2R <= 50)
    }

    @Test
    fun `reads dark MT5 chart with lime and bright-red candles and analyzes cleanly`() {
        val w = 1080
        val h = 2400
        val black = 0xFF000000.toInt()
        val blueBtn = 0xFF1976D2.toInt()
        val lime = 0xFF00E676.toInt()
        val brightRed = 0xFFFF3B30.toInt()
        val axisInk = 0xFFE5E5E5.toInt()

        val px = IntArray(w * h) { black }
        // Top SELL/BUY buttons
        for (y in 260..370) {
            for (x in 0..320) px[y * w + x] = blueBtn
            for (x in 760 until w) px[y * w + x] = blueBtn
        }
        // Right price axis white digits
        var labelY = 440
        while (labelY < 1940) {
            for (y in labelY until labelY + 18) {
                for (x in 925..1025 step 6) {
                    px[y * w + x] = axisInk
                    if (x + 1 < w) px[y * w + x + 1] = axisInk
                }
            }
            labelY += 120
        }
        // Bottom nav bar
        for (y in 2140 until h) {
            for (x in 0 until w) px[y * w + x] = 0xFF1C1C1C.toInt()
        }
        // 36 closed candles + 1 forming candle
        val totalBars = 37
        for (i in 0 until totalBars) {
            val xc = 40 + i * 22
            val col = if (i % 2 == 0) lime else brightRed
            val wave = (sin(i * 0.42) * 260).toInt()
            val bodyTop = 1150 + wave
            val bodyBot = bodyTop + 70
            for (y in (bodyTop - 40)..(bodyBot + 40)) {
                for (x in (xc - 1)..xc) if (y in 380..1990 && x in 0 until 900) px[y * w + x] = col
            }
            for (y in bodyTop..bodyBot) {
                for (x in (xc - 5)..(xc + 5)) if (y in 380..1990 && x in 0 until 900) px[y * w + x] = col
            }
        }

        val region = ChartRegionDetector.detect(px, w, h)
        assertNotNull(region)
        assertTrue("Expected dark MT5 chart detection", region!!.isDarkChart)

        val outcome = CandlePixelReader.readClosedCandlesWithDiagnostics(px, w, h, region, excludeFormingCandle = true)
        assertTrue("Expected >= 30 closed candles on dark chart, got ${outcome.candles.size}", outcome.candles.size >= 30)

        val fit = PriceLinearFitter.fit(
            listOf(
                PriceAxisSample(2680.0, region.top.toFloat()),
                PriceAxisSample(2650.0, region.top + region.chartHeight * 0.5f),
                PriceAxisSample(2620.0, region.bottom.toFloat()),
                PriceAxisSample(2665.0, region.top + region.chartHeight * 0.25f)
            )
        )
        val analysis = SmcAnalyzer.analyzeFromPixels(outcome.candles, fit, region, "XAUUSD", "M5", ocrSampleCount = 4)
        assertEquals(AnalysisStatus.ANALYZED, analysis.status)
        assertNotNull(analysis.signal)
    }

    @Test
    fun `top notification banner and single-frame popup flash do not trigger PAN_ZOOM_OR_SWITCH`() {
        val w = 1080
        val h = 2400
        val white = 0xFFFFFFFF.toInt()
        val teal = 0xFF008060.toInt()
        val red = 0xFFE53935.toInt()
        val darkCard = 0xFF1F2937.toInt()

        fun baseChart(): IntArray {
            val px = IntArray(w * h) { white }
            for (y in 260..370) {
                for (x in 0..320) px[y * w + x] = 0xFF2196F3.toInt()
                for (x in 760 until w) px[y * w + x] = 0xFF2196F3.toInt()
            }
            for (y in 2140 until h) {
                for (x in 0 until w) px[y * w + x] = 0xFFF2F2F2.toInt()
            }
            for (i in 0 until 34) {
                val xc = 40 + i * 24
                val col = if (i % 2 == 0) teal else red
                val bodyTop = 1220 + (sin(i * 0.5) * 180).toInt()
                for (y in (bodyTop - 30)..(bodyTop + 90)) {
                    for (x in (xc - 4)..(xc + 4)) if (x in 0 until 880) px[y * w + x] = col
                }
            }
            return px
        }

        val frame1 = baseChart()
        val region = ChartRegionDetector.detect(frame1, w, h)!!
        val detector = ChartChangeDetector()
        assertEquals(ChartChangeType.PAN_ZOOM_OR_SWITCH, detector.detectChange(frame1, w, h, region))

        // Add top notification banner covering top 14% of chart -> MUST return NONE
        val withNotif = frame1.clone()
        val notifBottom = (region.top + region.chartHeight * 0.14f).toInt()
        for (y in region.top until notifBottom) {
            for (x in 40 until 860) withNotif[y * w + x] = darkCard
        }
        assertEquals(ChartChangeType.NONE, detector.detectChange(withNotif, w, h, region))

        // Single-frame global dim flash (e.g., popup dialog opening/closing) -> MUST return NONE
        val dimmedFrame = IntArray(frame1.size) { 0xFF404040.toInt() }
        assertEquals(ChartChangeType.NONE, detector.detectChange(dimmedFrame, w, h, region))
        // Recover on next frame -> still NONE
        assertEquals(ChartChangeType.NONE, detector.detectChange(frame1, w, h, region))
    }

    @Test
    fun `preserveDrawingsOnTransientReadFailure keeps last analyzed result intact`() {
        val analyzed = ChartAnalysisResult(
            status = AnalysisStatus.ANALYZED,
            symbol = "XAUUSD",
            timeframe = "M15",
            candleCount = 32,
            trendBias = MarketBias.BULLISH
        )
        OverlayStateHolder.publishAnalysis(analyzed)
        OverlayStateHolder.preserveDrawingsOnTransientReadFailure("View blocked")

        val state = OverlayStateHolder.state.value
        assertEquals(AnalysisStatus.ANALYZED, state.analysis.status)
        assertEquals(32, state.analysis.candleCount)
        assertEquals("View blocked", state.statusNote)
    }
}
