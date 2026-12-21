package com.example.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import com.example.state.MonitorStatus
import com.example.state.OverlayTelemetry

/**
 * Full-screen non-touchable drawing layer placed over MetaTrader 5.
 * Draws ONLY fixed test shapes labeled "OVERLAY TEST" — zero fake prices or signals.
 */
class DrawingOverlayView(context: Context) : View(context) {

    private var telemetry: OverlayTelemetry = OverlayTelemetry()

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)

    private val goldColor = Color.parseColor("#E5B84B")
    private val cyanColor = Color.parseColor("#38BDF8")
    private val crimsonColor = Color.parseColor("#EF4444")
    private val emeraldColor = Color.parseColor("#22C55E")
    private val darkPillColor = Color.parseColor("#CC0B0F14")
    private val goldFillColor = Color.parseColor("#18E5B84B")
    private val cyanFillColor = Color.parseColor("#1438BDF8")
    private val crimsonPillColor = Color.parseColor("#E67F1D1D")
    private val textPrimaryColor = Color.parseColor("#E8ECF1")

    private val frameBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Color.parseColor("#66E5B84B")
    }

    private val cornerBracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
        strokeCap = Paint.Cap.SQUARE
        color = goldColor
    }

    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.parseColor("#8038BDF8")
        pathEffect = DashPathEffect(floatArrayOf(dp(8f), dp(6f)), 0f)
    }

    private val boxStrokeGoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
        color = goldColor
        pathEffect = DashPathEffect(floatArrayOf(dp(10f), dp(6f)), 0f)
    }

    private val boxFillGoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = goldFillColor
    }

    private val boxStrokeCyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
        color = cyanColor
        pathEffect = DashPathEffect(floatArrayOf(dp(10f), dp(6f)), 0f)
    }

    private val boxFillCyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = cyanFillColor
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
        color = goldColor
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = cyanColor
    }

    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = darkPillColor
    }

    private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = goldColor
    }

    private val warningBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = crimsonPillColor
    }

    private val warningBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = crimsonColor
    }

    private val statusDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimaryColor
        textSize = sp(11f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = sp(10f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    private val goldLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = goldColor
        textSize = sp(10.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }

    private val cyanLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cyanColor
        textSize = sp(10.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }

    private val tempRect = RectF()

    fun updateTelemetry(newTelemetry: OverlayTelemetry) {
        telemetry = newTelemetry
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = dp(8f)
        val cornerLen = dp(32f)

        // Subtle outer registration rectangle
        tempRect.set(pad, pad, w - pad, h - pad)
        canvas.drawRoundRect(tempRect, dp(6f), dp(6f), frameBorderPaint)

        // Corner L-brackets for visual alignment verification over MT5
        drawCornerBrackets(canvas, pad, w, h, cornerLen)

        // Dashed center crosshair lines
        val cx = w / 2f
        val cy = h / 2f
        canvas.drawLine(pad, cy, w - pad, cy, crosshairPaint)
        canvas.drawLine(cx, pad, cx, h - pad, crosshairPaint)

        // Fixed Box A (upper test zone — no fake prices or signals)
        tempRect.set(w * 0.10f, h * 0.19f, w * 0.90f, h * 0.34f)
        canvas.drawRoundRect(tempRect, dp(8f), dp(8f), boxFillGoldPaint)
        canvas.drawRoundRect(tempRect, dp(8f), dp(8f), boxStrokeGoldPaint)
        canvas.drawText(
            "OVERLAY TEST — FIXED ZONE A",
            tempRect.left + dp(10f),
            tempRect.top + dp(18f),
            goldLabelPaint
        )

        // Fixed Box B (lower test zone — no fake prices or signals)
        tempRect.set(w * 0.10f, h * 0.66f, w * 0.90f, h * 0.79f)
        canvas.drawRoundRect(tempRect, dp(8f), dp(8f), boxFillCyanPaint)
        canvas.drawRoundRect(tempRect, dp(8f), dp(8f), boxStrokeCyanPaint)
        canvas.drawText(
            "OVERLAY TEST — FIXED ZONE B",
            tempRect.left + dp(10f),
            tempRect.top + dp(18f),
            cyanLabelPaint
        )

        // Center target reticle
        val outerR = dp(30f)
        val innerR = dp(18f)
        canvas.drawCircle(cx, cy, outerR, ringPaint)
        canvas.drawCircle(cx, cy, innerR, crosshairPaint)
        canvas.drawCircle(cx, cy, dp(4f), dotPaint)

        // Center label pill
        val centerLabel = "OVERLAY TEST"
        val centerLabelW = labelTextPaint.measureText(centerLabel) + dp(24f)
        val centerLabelH = dp(24f)
        val centerPillTop = cy + outerR + dp(10f)
        tempRect.set(cx - centerLabelW / 2f, centerPillTop, cx + centerLabelW / 2f, centerPillTop + centerLabelH)
        canvas.drawRoundRect(tempRect, dp(12f), dp(12f), pillBgPaint)
        canvas.drawRoundRect(tempRect, dp(12f), dp(12f), pillBorderPaint)
        canvas.drawText(
            centerLabel,
            cx,
            tempRect.centerY() - (labelTextPaint.descent() + labelTextPaint.ascent()) / 2f,
            labelTextPaint
        )

        // Top telemetry pill
        val statusText = when (telemetry.status) {
            MonitorStatus.PAUSED -> "PAUSED"
            MonitorStatus.RUNNING -> "LIVE 1FPS"
            else -> "ACTIVE"
        }
        val line1 = "OVERLAY TEST · $statusText"
        val line2 = "${telemetry.formattedFrameSize}  |  F:${telemetry.frameCount}  |  Δ:${telemetry.changeCount}"
        val pillW = maxOf(
            labelTextPaint.measureText(line1),
            subTextPaint.measureText(line2)
        ) + dp(44f)
        val pillH = dp(46f)
        val topY = dp(46f)
        tempRect.set(cx - pillW / 2f, topY, cx + pillW / 2f, topY + pillH)
        canvas.drawRoundRect(tempRect, dp(14f), dp(14f), pillBgPaint)
        canvas.drawRoundRect(tempRect, dp(14f), dp(14f), pillBorderPaint)

        // Live status dot
        statusDotPaint.color = when {
            telemetry.isBlackFrame -> crimsonColor
            telemetry.status == MonitorStatus.PAUSED -> Color.parseColor("#F59E0B")
            else -> emeraldColor
        }
        canvas.drawCircle(tempRect.left + dp(14f), topY + dp(16f), dp(4f), statusDotPaint)

        canvas.drawText(line1, cx + dp(5f), topY + dp(20f), labelTextPaint)
        canvas.drawText(line2, cx, topY + dp(36f), subTextPaint)

        // Black frame warning banner directly on overlay when triggered
        if (telemetry.isBlackFrame) {
            val warnText = "⚠ BLACK FRAME DETECTED"
            val warnW = labelTextPaint.measureText(warnText) + dp(30f)
            val warnH = dp(30f)
            val warnTop = topY + pillH + dp(8f)
            tempRect.set(cx - warnW / 2f, warnTop, cx + warnW / 2f, warnTop + warnH)
            canvas.drawRoundRect(tempRect, dp(10f), dp(10f), warningBgPaint)
            canvas.drawRoundRect(tempRect, dp(10f), dp(10f), warningBorderPaint)
            canvas.drawText(
                warnText,
                cx,
                tempRect.centerY() - (labelTextPaint.descent() + labelTextPaint.ascent()) / 2f,
                labelTextPaint
            )
        }
    }

    private fun drawCornerBrackets(canvas: Canvas, pad: Float, w: Float, h: Float, len: Float) {
        // Top-left
        canvas.drawLine(pad, pad, pad + len, pad, cornerBracketPaint)
        canvas.drawLine(pad, pad, pad, pad + len, cornerBracketPaint)
        // Top-right
        canvas.drawLine(w - pad - len, pad, w - pad, pad, cornerBracketPaint)
        canvas.drawLine(w - pad, pad, w - pad, pad + len, cornerBracketPaint)
        // Bottom-left
        canvas.drawLine(pad, h - pad - len, pad, h - pad, cornerBracketPaint)
        canvas.drawLine(pad, h - pad, pad + len, h - pad, cornerBracketPaint)
        // Bottom-right
        canvas.drawLine(w - pad - len, h - pad, w - pad, h - pad, cornerBracketPaint)
        canvas.drawLine(w - pad, h - pad - len, w - pad, h - pad, cornerBracketPaint)
    }
}
