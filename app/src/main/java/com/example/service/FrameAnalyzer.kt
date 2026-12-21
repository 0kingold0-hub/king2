package com.example.service

import android.media.Image
import kotlin.math.abs

data class FrameAnalysisResult(
    val width: Int,
    val height: Int,
    val avgLuma: Double,
    val isBlackFrame: Boolean,
    val hasChanged: Boolean
)

/**
 * Lightweight 1-FPS frame sampler for RGBA_8888 ImageReader frames.
 * Respects rowStride and pixelStride and detects both black frames and visual diffs.
 */
class FrameAnalyzer(
    private val gridCols: Int = 24,
    private val gridRows: Int = 24
) {
    private var previousSample: ByteArray? = null
    private var previousWidth: Int = 0
    private var previousHeight: Int = 0

    fun analyze(image: Image): FrameAnalysisResult {
        val width = image.width
        val height = image.height
        val plane = image.planes.firstOrNull()
            ?: return FrameAnalysisResult(width, height, 0.0, isBlackFrame = true, hasChanged = false)

        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val totalSamples = gridCols * gridRows
        val currentSample = ByteArray(totalSamples * 3)

        var lumaSum = 0.0
        var nonBlackCount = 0
        var sampleIndex = 0
        val bufferLimit = buffer.limit()

        for (gy in 0 until gridRows) {
            val y = ((gy + 0.5) * height / gridRows).toInt().coerceIn(0, (height - 1).coerceAtLeast(0))
            val rowOffset = y * rowStride
            for (gx in 0 until gridCols) {
                val x = ((gx + 0.5) * width / gridCols).toInt().coerceIn(0, (width - 1).coerceAtLeast(0))
                val offset = rowOffset + x * pixelStride
                if (offset + 2 < bufferLimit && offset >= 0) {
                    val r = buffer.get(offset).toInt() and 0xFF
                    val g = buffer.get(offset + 1).toInt() and 0xFF
                    val b = buffer.get(offset + 2).toInt() and 0xFF

                    currentSample[sampleIndex] = r.toByte()
                    currentSample[sampleIndex + 1] = g.toByte()
                    currentSample[sampleIndex + 2] = b.toByte()

                    val luma = 0.299 * r + 0.587 * g + 0.114 * b
                    lumaSum += luma
                    if (r > BLACK_PIXEL_THRESHOLD || g > BLACK_PIXEL_THRESHOLD || b > BLACK_PIXEL_THRESHOLD) {
                        nonBlackCount++
                    }
                }
                sampleIndex += 3
            }
        }

        val avgLuma = if (totalSamples > 0) lumaSum / totalSamples else 0.0
        val nonBlackRatio = if (totalSamples > 0) nonBlackCount.toDouble() / totalSamples else 0.0
        val isBlackFrame = avgLuma < BLACK_LUMA_THRESHOLD && nonBlackRatio < NON_BLACK_RATIO_THRESHOLD

        val prev = previousSample
        val hasChanged = if (prev == null || previousWidth != width || previousHeight != height || prev.size != currentSample.size) {
            // Establish baseline on first frame; if size changed after first frame, treat as changed
            prev != null
        } else {
            var changedPixels = 0
            var idx = 0
            while (idx < currentSample.size) {
                val dr = abs((currentSample[idx].toInt() and 0xFF) - (prev[idx].toInt() and 0xFF))
                val dg = abs((currentSample[idx + 1].toInt() and 0xFF) - (prev[idx + 1].toInt() and 0xFF))
                val db = abs((currentSample[idx + 2].toInt() and 0xFF) - (prev[idx + 2].toInt() and 0xFF))
                if (dr > PIXEL_DIFF_THRESHOLD || dg > PIXEL_DIFF_THRESHOLD || db > PIXEL_DIFF_THRESHOLD) {
                    changedPixels++
                }
                idx += 3
            }
            (changedPixels.toDouble() / totalSamples) >= CHANGE_RATIO_THRESHOLD
        }

        previousSample = currentSample
        previousWidth = width
        previousHeight = height

        return FrameAnalysisResult(
            width = width,
            height = height,
            avgLuma = avgLuma,
            isBlackFrame = isBlackFrame,
            hasChanged = hasChanged
        )
    }

    fun reset() {
        previousSample = null
        previousWidth = 0
        previousHeight = 0
    }

    companion object {
        private const val BLACK_PIXEL_THRESHOLD = 8
        private const val BLACK_LUMA_THRESHOLD = 3.0
        private const val NON_BLACK_RATIO_THRESHOLD = 0.01
        private const val PIXEL_DIFF_THRESHOLD = 8
        private const val CHANGE_RATIO_THRESHOLD = 0.02
    }
}
