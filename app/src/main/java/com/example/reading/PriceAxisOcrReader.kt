package com.example.reading

import android.graphics.Bitmap
import com.example.analysis.ChartRegion
import com.example.analysis.PriceAxisSample
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class OcrReadResult(
    val symbol: String?,
    val timeframe: String?,
    val priceSamples: List<PriceAxisSample>
)

/**
 * On-device ML Kit Text Recognition reader for MT5 price axis labels, symbol, and timeframe.
 * Runs completely free & offline using the bundled ML Kit Latin model.
 */
class PriceAxisOcrReader {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun readAxisAndHeader(fullBitmap: Bitmap, region: ChartRegion): OcrReadResult {
        val axisLeft = region.priceAxisLeft.coerceIn(0, fullBitmap.width - 1)
        val axisTop = region.top.coerceIn(0, fullBitmap.height - 1)
        val axisWidth = (fullBitmap.width - axisLeft).coerceAtLeast(1)
        val axisHeight = (region.bottom - axisTop).coerceIn(1, fullBitmap.height - axisTop)

        val axisCrop = Bitmap.createBitmap(fullBitmap, axisLeft, axisTop, axisWidth, axisHeight)
        val axisSamples = try {
            val result = processBitmap(axisCrop)
            parsePriceSamples(result, axisTop)
        } finally {
            axisCrop.recycle()
        }

        val headerWidth = (region.priceAxisLeft * 0.68f).toInt().coerceIn(1, fullBitmap.width)
        val headerHeight = (region.headerBottom - axisTop + 20).coerceIn(24, fullBitmap.height - axisTop)
        val headerCrop = Bitmap.createBitmap(fullBitmap, 0, axisTop, headerWidth, headerHeight)
        val (symbol, timeframe) = try {
            val headerResult = processBitmap(headerCrop)
            parseSymbolAndTimeframe(headerResult.text)
        } finally {
            headerCrop.recycle()
        }

        return OcrReadResult(
            symbol = symbol,
            timeframe = timeframe,
            priceSamples = axisSamples
        )
    }

    private suspend fun processBitmap(bitmap: Bitmap): Text =
        suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(input)
                .addOnSuccessListener { text ->
                    if (cont.isActive) cont.resume(text)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(Text("", emptyList<Text.TextBlock>()))
                }
        }

    fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {
            // Safe close
        }
    }

    companion object {
        private val PRICE_REGEX = Regex("""\d{1,7}(?:[.,]\d{1,5})?""")
        private val TIMEFRAME_REGEX = Regex("""\b(M1|M5|M15|M30|H1|H4|D1|W1|MN1?)\b""")
        private val SYMBOL_REGEX = Regex("""\b([A-Z]{3,10}m?|[A-Z]{2,6}\.[A-Za-z]{1,4}|US\d{2,3}m?|NAS\d{3}m?|SPX\d{3}m?)\b""")

        internal fun parsePriceSamples(text: Text, yOffset: Int): List<PriceAxisSample> {
            val samples = mutableListOf<PriceAxisSample>()
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    val raw = line.text.trim()
                    // Ignore countdown timers like "00:11" or timestamps
                    if (raw.contains(":") || raw.isEmpty()) continue
                    val normalized = raw
                        .replace(" ", "")
                        .replace(",", ".")
                        .replace("O", "0")
                        .replace("o", "0")
                        .replace("l", "1")
                        .replace("I", "1")
                    val match = PRICE_REGEX.matchEntire(normalized) ?: continue
                    val value = match.value.toDoubleOrNull() ?: continue
                    val box = line.boundingBox ?: continue
                    if (value <= 0.0) continue
                    val yCenter = yOffset + box.exactCenterY()
                    samples.add(PriceAxisSample(price = value, yCenter = yCenter))
                }
            }
            return samples
        }

        internal fun parseSymbolAndTimeframe(rawText: String): Pair<String?, String?> {
            val firstLines = rawText.lines().take(2).joinToString(" ")
            val tf = TIMEFRAME_REGEX.find(firstLines)?.groupValues?.getOrNull(1)
            val excluded = setOf("M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN", "MN1", "USD", "EUR", "SELL", "BUY")
            val sym = SYMBOL_REGEX.findAll(firstLines)
                .map { it.groupValues[1] }
                .firstOrNull { candidate ->
                    candidate.length >= 4 && candidate.uppercase() !in excluded
                }
            return sym to tf
        }
    }
}
