package com.example

import com.example.analysis.AnalysisStatus
import com.example.analysis.PriceAxisSample
import com.example.analysis.SmcAnalyzer
import com.example.reading.CandlePixelReader
import com.example.reading.ChartChangeDetector
import com.example.reading.ChartChangeType
import com.example.reading.ChartRegionDetector
import com.example.reading.PriceLinearFitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class ScreenshotReaderTest {

    @Test
    fun `reads real MT5 screenshot and reports exact detected candle count`() {
        val candidates = listOf(
            File("../public/assets/aistudio/333333333333333333333333333333333_004678e0.jpg"),
            File("public/assets/aistudio/333333333333333333333333333333333_004678e0.jpg")
        )
        val file = candidates.firstOrNull { it.exists() }
        assertNotNull("Real MT5 screenshot fixture not found in workspace", file)

        val img = ImageIO.read(file!!)
        assertNotNull("Failed to decode real MT5 screenshot", img)
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)

        val region = ChartRegionDetector.detect(pixels, w, h)
        assertNotNull("ChartRegionDetector failed on real MT5 screenshot", region)
        assertTrue("Detected chart region invalid: $region", region!!.isValid)

        val outcome = CandlePixelReader.readClosedCandlesWithDiagnostics(
            pixels = pixels,
            width = w,
            height = h,
            region = region,
            excludeFormingCandle = true
        )

        val xSummary = if (outcome.candles.isEmpty()) "none" else "x=${outcome.candles.first().xCenter.toInt()}..${outcome.candles.last().xCenter.toInt()}"
        println(
            "REAL_MT5_SCREENSHOT ${w}x${h} | region=(left=${region.left}, top=${region.top}, " +
                "priceAxisLeft=${region.priceAxisLeft}, bottom=${region.bottom}, headerBottom=${region.headerBottom}, dark=${region.isDarkChart}) | " +
                "chromatic=${outcome.chromaticPixelCount} | rawRuns=${outcome.rawRunCount} | " +
                "closedCandles=${outcome.candles.size} ($xSummary) | diag=${outcome.diagnosticReason}"
        )
        println(
            "REAL_SAMPLE_CANDLES: " + outcome.candles.joinToString(" | ") {
                "x=${it.xCenter.toInt()}(y=${it.highY.toInt()}..${it.lowY.toInt()},b=${if (it.isBullish) "T" else "R"})"
            }
        )

        // Real screenshot only has ~8-10 candles visible on far left, so verify real count is returned & <30 produces null signal
        assertTrue("Expected at least 1 closed candle detected on real MT5 screenshot, got ${outcome.candles.size}", outcome.candles.isNotEmpty())
        val fit = PriceLinearFitter.fit(
            listOf(
                PriceAxisSample(45400.0, region.top.toFloat()),
                PriceAxisSample(45000.0, (region.top + region.chartHeight * 0.5f)),
                PriceAxisSample(44600.0, region.bottom.toFloat()),
                PriceAxisSample(45200.0, (region.top + region.chartHeight * 0.25f))
            )
        )
        val analysis = SmcAnalyzer.analyzeFromPixels(
            rawCandles = outcome.candles,
            priceFit = fit,
            chartRegion = region,
            symbol = "BTCUSDm",
            timeframe = "M5",
            candleDiagnostic = outcome.diagnosticReason,
            ocrSampleCount = 4
        )
        if (outcome.candles.size < 30) {
            assertEquals(AnalysisStatus.CANNOT_READ, analysis.status)
            assertNull(analysis.signal)
        }
    }

    @Test
    fun `reads synthetic 1080x2400 MT5 chart with 38 candles ignores bid ask lines and forming candle`() {
        val w = 1080
        val h = 2400
        val white = 0xFFFFFFFF.toInt()
        val blueBtn = 0xFF2196F3.toInt()
        val teal = 0xFF008060.toInt()
        val red = 0xFFE53935.toInt()
        val darkGray = 0xFF303030.toInt()
        val axisInk = 0xFF222222.toInt()

        fun renderChart(formingHighY: Int, bidY: Int, askY: Int): IntArray {
            val px = IntArray(w * h) { white }

            // Top SELL/BUY blue bar (y = 260..370)
            for (y in 260..370) {
                for (x in 0..320) px[y * w + x] = blueBtn
                for (x in 760 until w) px[y * w + x] = blueBtn
            }

            // Right price axis labels (x = 910..1040)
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

            // Bottom time axis & nav bar (y = 2000..2399)
            for (y in 2020..2050) {
                for (x in 60..840 step 12) px[y * w + x] = axisInk
            }
            for (y in 2140 until h) {
                for (x in 0 until w) px[y * w + x] = 0xFFF2F2F2.toInt()
            }

            // Vertical dashed period separator
            val sepX = 300
            for (y in 400..1990) {
                if ((y / 8) % 2 == 0) px[y * w + sepX] = darkGray
            }

            // 38 closed candles (indices 0..37) + 1 forming candle (index 38)
            val totalBars = 39
            for (i in 0 until totalBars) {
                val xCenter = 40 + i * 22
                val isBull = i % 2 == 0
                val color = if (isBull) teal else red
                val wave = (kotlin.math.sin(i * 0.45) * 260).toInt()
                val bodyTop = if (i == totalBars - 1) formingHighY + 30 else 1150 + wave
                val bodyBot = bodyTop + 70
                val wickTop = if (i == totalBars - 1) formingHighY else bodyTop - 40
                val wickBot = bodyBot + 40

                // Wick (2px wide)
                for (y in wickTop..wickBot) {
                    for (x in (xCenter - 1)..xCenter) {
                        if (y in 380..1990 && x in 0 until 900) px[y * w + x] = color
                    }
                }
                // Body (10px wide)
                for (y in bodyTop..bodyBot) {
                    for (x in (xCenter - 5)..(xCenter + 5)) {
                        if (y in 380..1990 && x in 0 until 900) px[y * w + x] = color
                    }
                }
            }

            // Full-width bid (teal) and ask (red) horizontal lines
            for (x in 0 until 900) {
                px[bidY * w + x] = teal
                px[askY * w + x] = red
            }

            return px
        }

        val frame1 = renderChart(formingHighY = 1040, bidY = 1120, askY = 1105)
        val region = ChartRegionDetector.detect(frame1, w, h)
        assertNotNull("ChartRegionDetector failed on synthetic MT5 chart", region)
        assertTrue("Synthetic chart region invalid: $region", region!!.isValid)

        val outcome = CandlePixelReader.readClosedCandlesWithDiagnostics(
            pixels = frame1,
            width = w,
            height = h,
            region = region,
            excludeFormingCandle = true
        )

        println(
            "SYNTHETIC_MT5_SCREENSHOT ${w}x${h} | region=(left=${region.left}, top=${region.top}, " +
                "priceAxisLeft=${region.priceAxisLeft}, bottom=${region.bottom}, headerBottom=${region.headerBottom}) | " +
                "chromatic=${outcome.chromaticPixelCount} | rawRuns=${outcome.rawRunCount} | " +
                "closedCandles=${outcome.candles.size}"
        )

        assertTrue(
            "Expected >= 30 closed candles (excluding forming candle), got ${outcome.candles.size}",
            outcome.candles.size >= 30
        )

        val fit = PriceLinearFitter.fit(
            listOf(
                PriceAxisSample(45400.0, region.top.toFloat()),
                PriceAxisSample(45200.0, region.top + region.chartHeight * 0.25f),
                PriceAxisSample(45000.0, region.top + region.chartHeight * 0.50f),
                PriceAxisSample(44800.0, region.top + region.chartHeight * 0.75f),
                PriceAxisSample(44600.0, region.bottom.toFloat())
            )
        )
        assertNotNull(fit)
        val analysis = SmcAnalyzer.analyzeFromPixels(
            rawCandles = outcome.candles,
            priceFit = fit,
            chartRegion = region,
            symbol = "BTCUSDm",
            timeframe = "M5",
            ocrSampleCount = 5
        )
        assertEquals(AnalysisStatus.ANALYZED, analysis.status)
        assertNotNull(analysis.signal)

        // Verify live tick (forming candle + bid/ask lines moving) is ignored by ChartChangeDetector!
        val detector = ChartChangeDetector()
        assertEquals(ChartChangeType.PAN_ZOOM_OR_SWITCH, detector.detectChange(frame1, w, h, region))
        val frameTick = renderChart(formingHighY = 920, bidY = 980, askY = 960)
        assertEquals(ChartChangeType.NONE, detector.detectChange(frameTick, w, h, region))
    }
}
