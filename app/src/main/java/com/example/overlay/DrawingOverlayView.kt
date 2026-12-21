package com.example.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import com.example.analysis.AnalysisStatus
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.SignalDirection
import com.example.state.OverlayTelemetry
import java.util.Locale

/**
 * Clean, minimal pass-through SMC overlay drawn over MetaTrader 5.
 * Contains NO test shapes, circles, crosshairs, or outer frame.
 * All drawings clip strictly to the detected chart area (never covering SELL/BUY buttons,
 * right price axis, time axis, or bottom navigation bar).
 */
class DrawingOverlayView(context: Context) : View(context) {

    private var telemetry: OverlayTelemetry = OverlayTelemetry()

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)

    private val bullColor = Color.parseColor("#0D9488") // Clean teal
    private val bullFill = Color.parseColor("#1A0D9488")
    private val bearColor = Color.parseColor("#DC2626") // Clean crimson
    private val bearFill = Color.parseColor("#18DC2626")
    private val obBullFill = Color.parseColor("#240D9488")
    private val obBearFill = Color.parseColor("#22DC2626")
    private val goldColor = Color.parseColor("#D9A02E")
    private val eqColor = Color.parseColor("#8864748B")
    private val sweepColor = Color.parseColor("#D97706")
    private val labelPillLight = Color.parseColor("#D9FFFFFF")
    private val labelPillDark = Color.parseColor("#D90F172A")

    private val zoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val zoneStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
    }

    private val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        color = eqColor
        pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
    }

    private val bosPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
    }

    private val chochPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3f)), 0f)
    }

    private val tradeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.1f)
    }

    private val sweepLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.1f)
        color = sweepColor
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(2.5f)), 0f)
    }

    private val sweepMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = sweepColor
    }

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(8.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private val tempRect = RectF()
    private val tempPath = Path()

    fun updateTelemetry(newTelemetry: OverlayTelemetry) {
        telemetry = newTelemetry
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (telemetry.isChartMoving) return

        val analysis = telemetry.analysis
        if (analysis.status != AnalysisStatus.ANALYZED) return
        val region = analysis.chartRegion ?: return
        if (!region.isValid) return

        val clipLeft = region.left.toFloat()
        val clipTop = region.top.toFloat()
        val clipRight = (region.priceAxisLeft - dp(4f)).coerceAtLeast(clipLeft + 10f)
        val clipBottom = region.bottom.toFloat()

        pillPaint.color = if (region.isDarkChart) labelPillDark else labelPillLight

        canvas.save()
        canvas.clipRect(clipLeft, clipTop, clipRight, clipBottom)

        // 1. Equilibrium (50% of dealing range)
        analysis.dealingRange?.let { dr ->
            if (dr.equilibriumY in clipTop..clipBottom) {
                canvas.drawLine(clipLeft, dr.equilibriumY, clipRight, dr.equilibriumY, eqPaint)
                drawTag(
                    canvas = canvas,
                    text = "50% EQ",
                    x = clipLeft + dp(4f),
                    y = dr.equilibriumY - dp(3f),
                    textColor = eqColor,
                    alignRight = false
                )
            }
        }

        // 2. Active Fair Value Gaps (max 2)
        for (fvg in analysis.activeFvgs.take(2)) {
            val top = minOf(fvg.topY, fvg.bottomY)
            val bottom = maxOf(fvg.topY, fvg.bottomY)
            if (bottom < clipTop || top > clipBottom) continue

            val startX = fvg.startX.coerceIn(clipLeft, clipRight)
            tempRect.set(startX, top, clipRight, bottom)
            zoneFillPaint.color = if (fvg.isBullish) bullFill else bearFill
            zoneStrokePaint.color = (if (fvg.isBullish) bullColor else bearColor).withAlpha(110)
            canvas.drawRect(tempRect, zoneFillPaint)
            canvas.drawRect(tempRect, zoneStrokePaint)

            drawTag(
                canvas = canvas,
                text = if (fvg.isBullish) "FVG+" else "FVG-",
                x = startX + dp(3f),
                y = top + dp(10f).coerceAtMost((bottom - top).coerceAtLeast(dp(10f))),
                textColor = if (fvg.isBullish) bullColor else bearColor,
                alignRight = false
            )
        }

        // 3. Active Order Blocks (max 2)
        for (ob in analysis.activeOrderBlocks.take(2)) {
            val top = minOf(ob.topY, ob.bottomY)
            val bottom = maxOf(ob.topY, ob.bottomY)
            if (bottom < clipTop || top > clipBottom) continue

            val startX = ob.startX.coerceIn(clipLeft, clipRight)
            tempRect.set(startX, top, clipRight, bottom)
            zoneFillPaint.color = if (ob.isBullish) obBullFill else obBearFill
            zoneStrokePaint.color = (if (ob.isBullish) bullColor else bearColor).withAlpha(165)
            canvas.drawRect(tempRect, zoneFillPaint)
            canvas.drawRect(tempRect, zoneStrokePaint)

            drawTag(
                canvas = canvas,
                text = if (ob.isBullish) "OB+" else "OB-",
                x = startX + dp(3f),
                y = bottom - dp(3f),
                textColor = if (ob.isBullish) bullColor else bearColor,
                alignRight = false
            )
        }

        // 4. Latest BOS (thin solid line aligned to swing->break candle X)
        analysis.latestBos?.let { bos ->
            if (bos.y in clipTop..clipBottom) {
                val color = if (bos.isBullish) bullColor else bearColor
                bosPaint.color = color
                val sx = bos.startX.coerceIn(clipLeft, clipRight)
                val ex = bos.endX.coerceIn(sx + dp(10f), clipRight)
                canvas.drawLine(sx, bos.y, ex, bos.y, bosPaint)
                drawTag(
                    canvas = canvas,
                    text = "BOS",
                    x = (sx + ex) / 2f,
                    y = bos.y + (if (bos.isBullish) -dp(3f) else dp(10f)),
                    textColor = color,
                    alignRight = false
                )
            }
        }

        // 5. Latest CHoCH (thin dashed line aligned to swing->break candle X)
        analysis.latestChoch?.let { choch ->
            if (choch.y in clipTop..clipBottom) {
                val color = if (choch.isBullish) bullColor else bearColor
                chochPaint.color = color
                val sx = choch.startX.coerceIn(clipLeft, clipRight)
                val ex = choch.endX.coerceIn(sx + dp(10f), clipRight)
                canvas.drawLine(sx, choch.y, ex, choch.y, chochPaint)
                drawTag(
                    canvas = canvas,
                    text = "CHoCH",
                    x = (sx + ex) / 2f,
                    y = choch.y + (if (choch.isBullish) -dp(3f) else dp(10f)),
                    textColor = color,
                    alignRight = false
                )
            }
        }

        // 6. Latest Liquidity Sweep (thin stub + tiny triangle marker at swept candle X)
        analysis.latestSweep?.let { sw ->
            if (sw.sweptY in clipTop..clipBottom) {
                val sx = sw.sweptSwingX.coerceIn(clipLeft, clipRight)
                val ex = sw.x.coerceIn(clipLeft, clipRight)
                canvas.drawLine(minOf(sx, ex), sw.sweptY, maxOf(sx, ex), sw.sweptY, sweepLinePaint)

                // Tiny pointer triangle on the swept wick extreme
                val triSize = dp(4f)
                val ty = sw.extremeY.coerceIn(clipTop + triSize, clipBottom - triSize)
                tempPath.reset()
                if (sw.isBullishSweep) {
                    tempPath.moveTo(ex, ty)
                    tempPath.lineTo(ex - triSize, ty + triSize)
                    tempPath.lineTo(ex + triSize, ty + triSize)
                } else {
                    tempPath.moveTo(ex, ty)
                    tempPath.lineTo(ex - triSize, ty - triSize)
                    tempPath.lineTo(ex + triSize, ty - triSize)
                }
                tempPath.close()
                canvas.drawPath(tempPath, sweepMarkerPaint)

                drawTag(
                    canvas = canvas,
                    text = "SWEEP",
                    x = ex,
                    y = if (sw.isBullishSweep) ty + triSize + dp(9f) else ty - triSize - dp(3f),
                    textColor = sweepColor,
                    alignRight = false
                )
            }
        }

        // 7. Signal levels (ONLY when BUY or SELL is confirmed — never fake values)
        drawTradeLevels(canvas, analysis, clipLeft, clipTop, clipRight, clipBottom)

        canvas.restore()
    }

    private fun drawTradeLevels(
        canvas: Canvas,
        analysis: ChartAnalysisResult,
        clipLeft: Float,
        clipTop: Float,
        clipRight: Float,
        clipBottom: Float
    ) {
        val sig = analysis.signal
        if (sig.direction == SignalDirection.WAIT) return
        val fit = analysis.priceAxisFit ?: return
        val lineStart = clipLeft + (clipRight - clipLeft) * 0.42f

        sig.entryPrice?.let { entry ->
            drawPriceLevel(
                canvas, "ENTRY ${formatPrice(entry)}", fit.yAtPrice(entry),
                lineStart, clipRight, clipTop, clipBottom, goldColor
            )
        }
        sig.stopLoss?.let { sl ->
            drawPriceLevel(
                canvas, "SL ${formatPrice(sl)}", fit.yAtPrice(sl),
                lineStart, clipRight, clipTop, clipBottom, bearColor
            )
        }
        sig.tp1?.let { tp ->
            drawPriceLevel(
                canvas, "TP1 ${formatPrice(tp)}", fit.yAtPrice(tp),
                lineStart, clipRight, clipTop, clipBottom, bullColor
            )
        }
        sig.tp2?.let { tp ->
            drawPriceLevel(
                canvas, "TP2 ${formatPrice(tp)}", fit.yAtPrice(tp),
                lineStart, clipRight, clipTop, clipBottom, bullColor
            )
        }
        sig.tp3?.let { tp ->
            drawPriceLevel(
                canvas, "TP3 ${formatPrice(tp)}", fit.yAtPrice(tp),
                lineStart, clipRight, clipTop, clipBottom, bullColor
            )
        }
    }

    private fun drawPriceLevel(
        canvas: Canvas,
        label: String,
        y: Float,
        xStart: Float,
        xEnd: Float,
        clipTop: Float,
        clipBottom: Float,
        color: Int
    ) {
        if (y < clipTop || y > clipBottom) return
        tradeLinePaint.color = color
        canvas.drawLine(xStart, y, xEnd - dp(2f), y, tradeLinePaint)
        drawTag(
            canvas = canvas,
            text = label,
            x = xEnd - dp(4f),
            y = y - dp(2.5f),
            textColor = color,
            alignRight = true
        )
    }

    private fun drawTag(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        textColor: Int,
        alignRight: Boolean
    ) {
        labelPaint.color = textColor
        val w = labelPaint.measureText(text)
        val padH = dp(3f)
        val left = if (alignRight) x - w - padH else x - padH
        val top = y - dp(8.5f)
        val right = left + w + padH * 2f
        val bottom = y + dp(2f)
        tempRect.set(left, top, right, bottom)
        canvas.drawRoundRect(tempRect, dp(3f), dp(3f), pillPaint)
        canvas.drawText(text, left + padH, y, labelPaint)
    }

    private fun Int.withAlpha(alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(this), Color.green(this), Color.blue(this))

    private fun formatPrice(price: Double): String = when {
        price >= 1000.0 -> String.format(Locale.US, "%.2f", price)
        price >= 10.0 -> String.format(Locale.US, "%.3f", price)
        else -> String.format(Locale.US, "%.5f", price)
    }
}
