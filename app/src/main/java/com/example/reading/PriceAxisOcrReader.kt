package com.example.reading

import android.graphics.Bitmap
import com.example.analysis.ChartRegion
import com.example.analysis.PriceAxisSample
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class OcrReadResult(
    val symbol: String?,
    val timeframe: String?,
    val priceSamples: List<PriceAxisSample>,
    val timeAxisText: String? = null
)

/**
 * Fast parallel on-device ML Kit Text Recognition reader.
 * OCRs ONLY the small cropped strips needed (price axis, header symbol/TF, and optional time axis).
 * Reuses cached symbol/timeframe when only a new candle closed to stay well under 1 second.
 */
class PriceAxisOcrReader {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun readNeededRegions(
        fullBitmap: Bitmap,
        region: ChartRegion,
        readHeader: Boolean,
        readTimeAxis: Boolean,
        cachedSymbol: String?,
        cachedTimeframe: String?
    ): OcrReadResult = coroutineScope {
        val axisLeft = region.priceAxisLeft.coerceIn(0, fullBitmap.width - 1)
        val axisTop = region.top.coerceIn(0, fullBitmap.height - 1)
        val axisWidth = (fullBitmap.width - axisLeft).coerceAtLeast(1)
        val axisHeight = (region.bottom - axisTop).coerceIn(1, fullBitmap.height - axisTop)

        val axisDeferred = async {
            val crop = Bitmap.createBitmap(fullBitmap, axisLeft, axisTop, axisWidth, axisHeight)
            try {
                parsePriceSamples(processBitmap(crop, invertForDark = region.isDarkChart), axisTop)
            } finally {
                crop.recycle()
            }
        }

        val headerDeferred = if (readHeader) {
            async {
                val hw = (region.priceAxisLeft * 0.65f).toInt().coerceIn(1, fullBitmap.width)
                val hh = (region.headerBottom - axisTop + 18).coerceIn(24, fullBitmap.height - axisTop)
                val crop = Bitmap.createBitmap(fullBitmap, 0, axisTop, hw, hh)
                try {
                    parseSymbolAndTimeframe(processBitmap(crop, invertForDark = region.isDarkChart).text)
                } finally {
                    crop.recycle()
                }
            }
        } else {
            null
        }

        val timeDeferred = if (readTimeAxis) {
            async {
                val ty = region.bottom.coerceIn(0, fullBitmap.height - 2)
                val th = ((fullBitmap.height * 0.045f).toInt()).coerceIn(20, fullBitmap.height - ty)
                val tx = (region.priceAxisLeft * 0.45f).toInt().coerceIn(0, fullBitmap.width - 2)
                val tw = (region.priceAxisLeft - tx).coerceIn(16, fullBitmap.width - tx)
                if (th >= 16 && tw >= 16) {
                    val crop = Bitmap.createBitmap(fullBitmap, tx, ty, tw, th)
                    try {
                        processBitmap(crop, invertForDark = region.isDarkChart).text
                    } finally {
                        crop.recycle()
                    }
                } else {
                    null
                }
            }
        } else {
            null
        }

        val priceSamples = axisDeferred.await()
        val (sym, tf) = headerDeferred?.await() ?: (cachedSymbol to cachedTimeframe)
        val timeText = timeDeferred?.await()

        OcrReadResult(
            symbol = sym ?: cachedSymbol,
            timeframe = tf ?: cachedTimeframe,
            priceSamples = priceSamples,
            timeAxisText = timeText
        )
    }

    private suspend fun processBitmap(bitmap: Bitmap, invertForDark: Boolean): Text {
        val workingBitmap = if (invertForDark) {
            val w = bitmap.width
            val h = bitmap.height
            val px = IntArray(w * h)
            bitmap.getPixels(px, 0, w, 0, 0, w, h)
            OverlayPixelMasker.invertPixelsForDarkOcr(px)
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        } else {
            bitmap
        }
        return try {
            suspendCancellableCoroutine { cont ->
                val input = InputImage.fromBitmap(workingBitmap, 0)
                recognizer.process(input)
                    .addOnSuccessListener { text -> if (cont.isActive) cont.resume(text) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(Text("", emptyList<Text.TextBlock>())) }
            }
        } finally {
            if (workingBitmap !== bitmap) workingBitmap.recycle()
        }
    }

    fun close() {
        try { recognizer.close() } catch (_: Exception) { }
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
                    samples.add(PriceAxisSample(price = value, yCenter = yOffset + box.exactCenterY()))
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
