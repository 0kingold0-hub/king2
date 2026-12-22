package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import com.example.analysis.AnalysisStatus
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.DrawLineMode
import com.example.analysis.SignalDirection
import com.example.state.OverlayTelemetry
import java.util.Locale

/**
 * Clean pass-through overlay over MetaTrader 5.
 * - Clips strictly inside the chart area (never covering SELL/BUY buttons, price axis, or bottom bar).
 * - Draws S/R zones (max 3S/3R with price labels & FLIP tag) EVEN on WAIT.
 * - Draws OTE (62-79%), FVG, OB, BOS/CHoCH, Sweep, Inducement (IDM), Kill Zone (if time readable),
 *   auto trend lines, user anchored trend lines, and frozen ActiveTrade Entry/SL/TP1-3 lines.
 */
class DrawingOverlayView(
    context: Context,
    private val onChartTap: (Float, Float) -> Unit
) : View(context) {

    private var telemetry: OverlayTelemetry = OverlayTelemetry()

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)

    private data class ChartPalette(
        val bullColor: Int,
        val bullFill: Int,
        val bearColor: Int,
        val bearFill: Int,
        val obBullFill: Int,
        val obBearFill: Int,
        val srSupColor: Int,
        val srSupFill: Int,
        val srResColor: Int,
        val srResFill: Int,
        val oteFill: Int,
        val oteStroke: Int,
        val idmColor: Int,
        val goldColor: Int,
        val userLineColor: Int,
        val eqColor: Int,
        val sweepColor: Int,
        val labelPill: Int
    )

    private val lightPalette = ChartPalette(
        bullColor = Color.parseColor("#0D9488"),
        bullFill = Color.parseColor("#140D9488"),
        bearColor = Color.parseColor("#DC2626"),
        bearFill = Color.parseColor("#14DC2626"),
        obBullFill = Color.parseColor("#200D9488"),
        obBearFill = Color.parseColor("#1EDC2626"),
        srSupColor = Color.parseColor("#059669"), // Green support
        srSupFill = Color.parseColor("#1610B981"),
        srResColor = Color.parseColor("#DC2626"), // Red resistance
        srResFill = Color.parseColor("#14DC2626"),
        oteFill = Color.parseColor("#167C3AED"),
        oteStroke = Color.parseColor("#6D28D9"),
        idmColor = Color.parseColor("#C2410C"),
        goldColor = Color.parseColor("#B45309"),
        userLineColor = Color.parseColor("#1D4ED8"),
        eqColor = Color.parseColor("#99475569"),
        sweepColor = Color.parseColor("#B45309"),
        labelPill = Color.parseColor("#E6FFFFFF")
    )

    private val darkPalette = ChartPalette(
        bullColor = Color.parseColor("#2DD4BF"),
        bullFill = Color.parseColor("#1E2DD4BF"),
        bearColor = Color.parseColor("#F87171"),
        bearFill = Color.parseColor("#1EF87171"),
        obBullFill = Color.parseColor("#282DD4BF"),
        obBearFill = Color.parseColor("#26F87171"),
        srSupColor = Color.parseColor("#34D399"), // Bright green support on dark chart
        srSupFill = Color.parseColor("#2210B981"),
        srResColor = Color.parseColor("#F87171"), // Bright red resistance on dark chart
        srResFill = Color.parseColor("#20EF4444"),
        oteFill = Color.parseColor("#208B5CF6"),
        oteStroke = Color.parseColor("#C4B5FD"),
        idmColor = Color.parseColor("#FB923C"),
        goldColor = Color.parseColor("#FBBF24"),
        userLineColor = Color.parseColor("#60A5FA"),
        eqColor = Color.parseColor("#AA94A3B8"),
        sweepColor = Color.parseColor("#FBBF24"),
        labelPill = Color.parseColor("#E00F172A")
    )

    private var activePalette: ChartPalette = lightPalette

    @Volatile
    var lastDrawnMaskRects: List<com.example.reading.MaskRect> = emptyList()
        private set

    private val workingMaskRects = ArrayList<com.example.reading.MaskRect>(24)

    private val zoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val zoneStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
    }
    private val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.85f)
        pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
    }
    private val autoTrendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.05f)
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
    }
    private val userTrendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
    }
    private val bosPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.15f)
    }
    private val chochPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.15f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3f)), 0f)
    }
    private val tradeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
    }
    private val sweepLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.0f)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(2.5f)), 0f)
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val drawHintBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E61E3A8A")
    }
    private val drawHintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sp(11f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(8.2f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private val tempRect = RectF()
    private val tempPath = Path()

    fun updateTelemetry(newTelemetry: OverlayTelemetry) {
        telemetry = newTelemetry
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (telemetry.drawLineMode == DrawLineMode.OFF) return false
        if (event.action == MotionEvent.ACTION_UP) {
            val region = telemetry.analysis.chartRegion
            if (region != null && event.x <= region.priceAxisLeft && event.y in region.top.toFloat()..region.bottom.toFloat()) {
                onChartTap(event.x, event.y)
            }
            return true
        }
        return event.action == MotionEvent.ACTION_DOWN
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        workingMaskRects.clear()
        val analysis = telemetry.analysis
        if (analysis.status != AnalysisStatus.ANALYZED) {
            lastDrawnMaskRects = emptyList()
            return
        }
        val region = analysis.chartRegion ?: run {
            lastDrawnMaskRects = emptyList()
            return
        }
        if (!region.isValid) {
            lastDrawnMaskRects = emptyList()
            return
        }

        val p = if (region.isDarkChart) darkPalette else lightPalette
        activePalette = p
        pillPaint.color = p.labelPill
        eqPaint.color = p.eqColor
        userTrendPaint.color = p.userLineColor
        sweepLinePaint.color = p.sweepColor

        val clipLeft = region.left.toFloat()
        val clipTop = region.top.toFloat()
        val clipRight = (region.priceAxisLeft - dp(4f)).coerceAtLeast(clipLeft + 10f)
        val clipBottom = region.bottom.toFloat()

        canvas.save()
        canvas.clipRect(clipLeft, clipTop, clipRight, clipBottom)

        // 1. S/R Zones (max 3 Support + 3 Resistance, green support / red resistance, drawn EVEN on WAIT!)
        drawSrZones(canvas, analysis, clipLeft, clipTop, clipRight, clipBottom)

        // 2. ICT OTE (62-79% Fibonacci retracement)
        analysis.oteZone?.let { ote ->
            val top = minOf(ote.topY, ote.bottomY)
            val bottom = maxOf(ote.topY, ote.bottomY)
            if (bottom >= clipTop && top <= clipBottom) {
                tempRect.set(clipLeft + (clipRight - clipLeft) * 0.35f, top, clipRight, bottom)
                zoneFillPaint.color = p.oteFill
                zoneStrokePaint.color = p.oteStroke.withAlpha(120)
                canvas.drawRect(tempRect, zoneFillPaint)
                canvas.drawRect(tempRect, zoneStrokePaint)
                drawTag(canvas, "OTE 62-79%", tempRect.left + dp(3f), top + dp(9f), p.oteStroke, false)
            }
        }

        // 3. Equilibrium (50%)
        analysis.dealingRange?.let { dr ->
            if (dr.equilibriumY in clipTop..clipBottom) {
                canvas.drawLine(clipLeft, dr.equilibriumY, clipRight, dr.equilibriumY, eqPaint)
                drawTag(canvas, "50% EQ", clipLeft + dp(4f), dr.equilibriumY - dp(2.5f), p.eqColor, false)
            }
        }

        // 4. FVGs (max 2)
        for (fvg in analysis.activeFvgs.take(2)) {
            val top = minOf(fvg.topY, fvg.bottomY)
            val bottom = maxOf(fvg.topY, fvg.bottomY)
            if (bottom < clipTop || top > clipBottom) continue
            val sx = fvg.startX.coerceIn(clipLeft, clipRight)
            tempRect.set(sx, top, clipRight, bottom)
            zoneFillPaint.color = if (fvg.isBullish) p.bullFill else p.bearFill
            val stroke = if (fvg.isBullish) p.bullColor else p.bearColor
            zoneStrokePaint.color = stroke.withAlpha(115)
            canvas.drawRect(tempRect, zoneFillPaint)
            canvas.drawRect(tempRect, zoneStrokePaint)
            drawTag(canvas, if (fvg.isBullish) "FVG+" else "FVG-", sx + dp(3f), top + dp(9.5f), stroke, false)
        }

        // 5. Order Blocks (max 2)
        for (ob in analysis.activeOrderBlocks.take(2)) {
            val top = minOf(ob.topY, ob.bottomY)
            val bottom = maxOf(ob.topY, ob.bottomY)
            if (bottom < clipTop || top > clipBottom) continue
            val sx = ob.startX.coerceIn(clipLeft, clipRight)
            tempRect.set(sx, top, clipRight, bottom)
            zoneFillPaint.color = if (ob.isBullish) p.obBullFill else p.obBearFill
            val stroke = if (ob.isBullish) p.bullColor else p.bearColor
            zoneStrokePaint.color = stroke.withAlpha(160)
            canvas.drawRect(tempRect, zoneFillPaint)
            canvas.drawRect(tempRect, zoneStrokePaint)
            drawTag(canvas, if (ob.isBullish) "OB+" else "OB-", sx + dp(3f), bottom - dp(2.5f), stroke, false)
        }

        // 6. Auto trend lines (last 2 swing highs & lows)
        for (tl in analysis.autoTrendLines) {
            autoTrendPaint.color = (if (tl.isUpperResistance) p.bearColor else p.bullColor).withAlpha(175)
            canvas.drawLine(tl.x1.coerceIn(clipLeft, clipRight), tl.y1, tl.x2.coerceIn(clipLeft, clipRight), tl.y2, autoTrendPaint)
        }

        // 7. User-drawn anchored trend lines
        val fit = analysis.priceAxisFit
        val anchor = analysis.candleAnchor
        if (fit != null && fit.isReliable && anchor != null && anchor.candleSpacingPx > 0.1f) {
            for (line in telemetry.userTrendLines) {
                val x1 = anchor.lastCandleX + line.p1OffsetFromLastCandle * anchor.candleSpacingPx
                val y1 = fit.yAtPrice(line.p1Price)
                val x2 = anchor.lastCandleX + line.p2OffsetFromLastCandle * anchor.candleSpacingPx
                val y2 = fit.yAtPrice(line.p2Price)
                canvas.drawLine(x1, y1, x2, y2, userTrendPaint)
                markerPaint.color = p.userLineColor
                canvas.drawCircle(x1, y1, dp(2.8f), markerPaint)
                canvas.drawCircle(x2, y2, dp(2.8f), markerPaint)
            }
        }

        telemetry.pendingLinePoint?.let { p1 ->
            markerPaint.color = p.userLineColor
            canvas.drawCircle(p1.x, p1.y, dp(5f), markerPaint)
            drawTag(canvas, "P1", p1.x + dp(6f), p1.y - dp(4f), p.userLineColor, false)
        }

        // 8. BOS / CHoCH / Sweep / Inducement (IDM)
        analysis.latestBos?.let { bos ->
            if (bos.y in clipTop..clipBottom) {
                val color = if (bos.isBullish) p.bullColor else p.bearColor
                bosPaint.color = color
                val sx = bos.startX.coerceIn(clipLeft, clipRight)
                val ex = bos.endX.coerceIn(sx + dp(10f), clipRight)
                canvas.drawLine(sx, bos.y, ex, bos.y, bosPaint)
                drawTag(canvas, "BOS", (sx + ex) / 2f, bos.y + (if (bos.isBullish) -dp(2.5f) else dp(9.5f)), color, false)
            }
        }
        analysis.latestChoch?.let { choch ->
            if (choch.y in clipTop..clipBottom) {
                val color = if (choch.isBullish) p.bullColor else p.bearColor
                chochPaint.color = color
                val sx = choch.startX.coerceIn(clipLeft, clipRight)
                val ex = choch.endX.coerceIn(sx + dp(10f), clipRight)
                canvas.drawLine(sx, choch.y, ex, choch.y, chochPaint)
                drawTag(canvas, "CHoCH", (sx + ex) / 2f, choch.y + (if (choch.isBullish) -dp(2.5f) else dp(9.5f)), color, false)
            }
        }
        analysis.latestSweep?.let { sw ->
            if (sw.sweptY in clipTop..clipBottom) {
                val sx = sw.sweptSwingX.coerceIn(clipLeft, clipRight)
                val ex = sw.x.coerceIn(clipLeft, clipRight)
                canvas.drawLine(minOf(sx, ex), sw.sweptY, maxOf(sx, ex), sw.sweptY, sweepLinePaint)
                val triSize = dp(3.8f)
                val ty = sw.extremeY.coerceIn(clipTop + triSize, clipBottom - triSize)
                markerPaint.color = p.sweepColor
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
                canvas.drawPath(tempPath, markerPaint)
                drawTag(canvas, "SWEEP", ex, if (sw.isBullishSweep) ty + triSize + dp(8.5f) else ty - triSize - dp(2.5f), p.sweepColor, false)
            }
        }
        analysis.inducement?.let { idm ->
            if (idm.y in clipTop..clipBottom) {
                val ix = idm.x.coerceIn(clipLeft + dp(6f), clipRight - dp(16f))
                markerPaint.color = p.idmColor
                canvas.drawCircle(ix, idm.y, dp(2.5f), markerPaint)
                drawTag(canvas, "IDM", ix + dp(4f), idm.y + (if (idm.isBullish) dp(9f) else -dp(3f)), p.idmColor, false)
            }
        }

        // 9. Frozen ActiveTrade levels (or valid BUY/SELL signal)
        drawTradeLevels(canvas, analysis, clipLeft, clipTop, clipRight, clipBottom)

        // 10. Kill Zone badge (ONLY if time axis was readable)
        analysis.killZone?.let { kz ->
            drawTag(canvas, "${kz.name} ${kz.timeLabel}", clipRight - dp(4f), clipTop + dp(12f), p.oteStroke, true)
        }

        // 11. Draw line mode hint
        if (telemetry.drawLineMode != DrawLineMode.OFF) {
            val hint = if (telemetry.drawLineMode == DrawLineMode.WAITING_FIRST_POINT) "DRAW LINE: Tap point 1" else "DRAW LINE: Tap point 2"
            val cx = (clipLeft + clipRight) / 2f
            val hw = drawHintText.measureText(hint) / 2f + dp(12f)
            val top = clipTop + dp(34f)
            tempRect.set(cx - hw, top, cx + hw, top + dp(24f))
            canvas.drawRoundRect(tempRect, dp(12f), dp(12f), drawHintBg)
            canvas.drawText(hint, cx, tempRect.centerY() - (drawHintText.descent() + drawHintText.ascent()) / 2f, drawHintText)
        }

        canvas.restore()
        lastDrawnMaskRects = workingMaskRects.toList()
    }

    private fun drawSrZones(
        canvas: Canvas,
        analysis: ChartAnalysisResult,
        clipLeft: Float,
        clipTop: Float,
        clipRight: Float,
        clipBottom: Float
    ) {
        val p = activePalette
        val allZones = analysis.supportZones.take(3) + analysis.resistanceZones.take(3)
        for (z in allZones) {
            val top = minOf(z.topY, z.bottomY)
            val bottom = maxOf(z.topY, z.bottomY)
            if (bottom < clipTop || top > clipBottom) continue
            val sx = z.firstX.coerceIn(clipLeft, clipRight - dp(24f))
            val color = if (z.isResistance) p.srResColor else p.srSupColor
            val fill = if (z.isResistance) p.srResFill else p.srSupFill
            tempRect.set(sx, top, clipRight, bottom)
            zoneFillPaint.color = fill
            zoneStrokePaint.color = color.withAlpha(125)
            canvas.drawRect(tempRect, zoneFillPaint)
            canvas.drawRect(tempRect, zoneStrokePaint)
            val prefix = if (z.isResistance) "R" else "S"
            val flip = if (z.isFlipped) " FLIP" else ""
            val tag = "$prefix ${fmt(z.midPrice)} (${z.touches}x)$flip"
            drawTag(canvas, tag, clipLeft + dp(4f), (top + bottom) / 2f + dp(2.5f), color, false)
        }
    }

    private fun drawTradeLevels(
        canvas: Canvas,
        analysis: ChartAnalysisResult,
        clipLeft: Float,
        clipTop: Float,
        clipRight: Float,
        clipBottom: Float
    ) {
        val p = activePalette
        val fit = analysis.priceAxisFit ?: return
        val lineStart = clipLeft + (clipRight - clipLeft) * 0.40f
        val active = telemetry.activeTrade

        if (active != null) {
            val rrTag = active.riskRewardTp1?.let { " (1:${String.format(Locale.US, "%.1f", it)})" } ?: ""
            drawPriceLevel(canvas, "${active.direction.name} ${fmt(active.entryPrice)}$rrTag", fit.yAtPrice(active.entryPrice), lineStart, clipRight, clipTop, clipBottom, p.goldColor)
            drawPriceLevel(canvas, "SL ${fmt(active.stopLoss)}", fit.yAtPrice(active.stopLoss), lineStart, clipRight, clipTop, clipBottom, p.bearColor)
            drawPriceLevel(canvas, "TP1 ${fmt(active.tp1)}${if (active.tp1Hit) " ✓" else ""}", fit.yAtPrice(active.tp1), lineStart, clipRight, clipTop, clipBottom, p.bullColor)
            drawPriceLevel(canvas, "TP2 ${fmt(active.tp2)}${if (active.tp2Hit) " ✓" else ""}", fit.yAtPrice(active.tp2), lineStart, clipRight, clipTop, clipBottom, p.bullColor)
            drawPriceLevel(canvas, "TP3 ${fmt(active.tp3)}", fit.yAtPrice(active.tp3), lineStart, clipRight, clipTop, clipBottom, p.bullColor)
            return
        }

        val sig = analysis.signal ?: return
        if (sig.direction == SignalDirection.WAIT) return
        sig.entryPrice?.let { entry ->
            val rrTag = sig.riskRewardTp1?.let { " (1:${String.format(Locale.US, "%.1f", it)})" } ?: ""
            drawPriceLevel(canvas, "${sig.direction.name} ${fmt(entry)}$rrTag", fit.yAtPrice(entry), lineStart, clipRight, clipTop, clipBottom, p.goldColor)
        }
        sig.stopLoss?.let { sl -> drawPriceLevel(canvas, "SL ${fmt(sl)}", fit.yAtPrice(sl), lineStart, clipRight, clipTop, clipBottom, p.bearColor) }
        sig.tp1?.let { tp -> drawPriceLevel(canvas, "TP1 ${fmt(tp)}", fit.yAtPrice(tp), lineStart, clipRight, clipTop, clipBottom, p.bullColor) }
        sig.tp2?.let { tp -> drawPriceLevel(canvas, "TP2 ${fmt(tp)}", fit.yAtPrice(tp), lineStart, clipRight, clipTop, clipBottom, p.bullColor) }
        sig.tp3?.let { tp -> drawPriceLevel(canvas, "TP3 ${fmt(tp)}", fit.yAtPrice(tp), lineStart, clipRight, clipTop, clipBottom, p.bullColor) }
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
        drawTag(canvas, label, xEnd - dp(4f), y - dp(2.5f), color, true)
    }

    private fun drawTag(canvas: Canvas, text: String, x: Float, y: Float, textColor: Int, alignRight: Boolean) {
        labelPaint.color = textColor
        val w = labelPaint.measureText(text)
        val padH = dp(3f)
        val left = if (alignRight) x - w - padH else x - padH
        val top = y - dp(8.2f)
        val right = left + w + padH * 2f
        val bottom = y + dp(2f)
        tempRect.set(left, top, right, bottom)
        canvas.drawRoundRect(tempRect, dp(3f), dp(3f), pillPaint)
        canvas.drawText(text, left + padH, y, labelPaint)
        workingMaskRects.add(
            com.example.reading.MaskRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
        )
    }

    private fun Int.withAlpha(alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(this), Color.green(this), Color.blue(this))

    private fun fmt(price: Double): String = when {
        price >= 1000.0 -> String.format(Locale.US, "%.2f", price)
        price >= 10.0 -> String.format(Locale.US, "%.3f", price)
        else -> String.format(Locale.US, "%.5f", price)
    }
}
