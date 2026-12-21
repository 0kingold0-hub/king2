package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.example.analysis.AnalysisStatus
import com.example.analysis.MarketBias
import com.example.analysis.SignalDirection
import com.example.analysis.TimeframeBiasStore
import com.example.state.MonitorStatus
import com.example.state.OverlayTelemetry
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Single small collapsible draggable bubble + compact signal card overlay.
 * Anchored by default at the bottom-left safe area above the time axis so it never
 * covers MetaTrader 5 SELL/BUY buttons or the right price axis.
 */
class ControlBubbleOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val onToggleVisibility: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onStop: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * density).roundToInt()

    private val bgColor = Color.parseColor("#EC111720")
    private val surfaceBtn = Color.parseColor("#1E293B")
    private val goldColor = Color.parseColor("#E5B84B")
    private val tealColor = Color.parseColor("#14B8A6")
    private val crimsonColor = Color.parseColor("#EF4444")
    private val crimsonBg = Color.parseColor("#471717")
    private val amberColor = Color.parseColor("#F59E0B")
    private val borderColor = Color.parseColor("#334155")
    private val textPrimary = Color.parseColor("#E8ECF1")
    private val textSecondary = Color.parseColor("#94A3B8")

    private var isExpanded = false

    private val collapsedPill: LinearLayout
    private val collapsedDot: View
    private val collapsedText: TextView

    private val expandedCard: LinearLayout
    private val cardDot: View
    private val cardTitle: TextView
    private val signalBadge: TextView
    private val checklistText: TextView
    private val biasAgeText: TextView
    private val warningBanner: TextView
    private val levelsText: TextView
    private val reasonText: TextView
    private val statsText: TextView
    private val showHideBtn: Button
    private val pauseResumeBtn: Button

    val rootView: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    init {
        // --- Collapsed compact bubble ---
        collapsedPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), dp(6), dp(14), dp(6))
            background = roundedRect(bgColor, dp(24), goldColor, dp(1))
            elevation = dp(8).toFloat()
        }

        collapsedDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) }
            background = circle(amberColor)
        }

        collapsedText = TextView(context).apply {
            text = "SMC · WAIT"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }

        collapsedPill.addView(collapsedDot)
        collapsedPill.addView(collapsedText)
        attachDragOrClickListener(collapsedPill) {
            setExpanded(true)
        }

        // --- Expanded compact card ---
        expandedCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = roundedRect(bgColor, dp(14), borderColor, dp(1))
            elevation = dp(10).toFloat()
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(228), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }

        cardDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) }
            background = circle(amberColor)
        }

        cardTitle = TextView(context).apply {
            text = "SMC"
            setTextColor(goldColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        }

        val collapseBtn = TextView(context).apply {
            text = "—"
            gravity = Gravity.CENTER
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedRect(surfaceBtn, dp(10), borderColor, dp(1))
            contentDescription = "Collapse overlay bubble"
            setOnClickListener { setExpanded(false) }
        }

        headerRow.addView(cardDot)
        headerRow.addView(cardTitle)
        headerRow.addView(collapseBtn)
        attachDragOrClickListener(headerRow, null)
        expandedCard.addView(headerRow)

        val signalRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }

        signalBadge = TextView(context).apply {
            text = "WAIT"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = roundedRect(surfaceBtn, dp(6), borderColor, dp(1))
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }

        checklistText = TextView(context).apply {
            text = "0/6 checklist"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), 0, 0, 0)
        }

        signalRow.addView(signalBadge)
        signalRow.addView(checklistText)
        expandedCard.addView(signalRow)

        biasAgeText = TextView(context).apply {
            text = ""
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.MONOSPACE
            visibility = View.GONE
            setPadding(0, 0, 0, dp(4))
        }
        expandedCard.addView(biasAgeText)

        warningBanner = TextView(context).apply {
            text = "Cannot read chart - zoom in"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FCA5A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = roundedRect(crimsonBg, dp(8), crimsonColor, dp(1))
            setPadding(dp(6), dp(5), dp(6), dp(5))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        expandedCard.addView(warningBanner)

        levelsText = TextView(context).apply {
            text = "E:—  SL:—\nTP1:—  TP2:—  TP3:—"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2), 0, dp(4))
        }
        expandedCard.addView(levelsText)

        reasonText = TextView(context).apply {
            text = "Waiting for stable chart frame…"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            maxLines = 2
            setPadding(0, 0, 0, dp(4))
        }
        expandedCard.addView(reasonText)

        statsText = TextView(context).apply {
            text = "0 candles · R² —"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(6))
        }
        expandedCard.addView(statsText)

        // Compact controls row: Show/Hide | Pause/Resume | Stop
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        showHideBtn = miniButton("Hide", surfaceBtn, textPrimary, borderColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) }
            setOnClickListener { onToggleVisibility() }
        }

        pauseResumeBtn = miniButton("Pause", goldColor, Color.parseColor("#1A1405"), goldColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) }
            setOnClickListener { onTogglePause() }
        }

        val stopBtn = miniButton("Stop", crimsonBg, Color.parseColor("#FCA5A5"), crimsonColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { onStop() }
        }

        btnRow.addView(showHideBtn)
        btnRow.addView(pauseResumeBtn)
        btnRow.addView(stopBtn)
        expandedCard.addView(btnRow)

        rootView.addView(collapsedPill)
        rootView.addView(expandedCard)
    }

    fun updateState(telemetry: OverlayTelemetry) {
        val analysis = telemetry.analysis
        val signal = analysis.signal

        val dotColor = when {
            telemetry.isBlackFrame -> crimsonColor
            telemetry.status == MonitorStatus.PAUSED -> amberColor
            analysis.status == AnalysisStatus.CANNOT_READ -> amberColor
            signal.direction == SignalDirection.BUY -> tealColor
            signal.direction == SignalDirection.SELL -> crimsonColor
            else -> goldColor
        }
        (collapsedDot.background as? GradientDrawable)?.setColor(dotColor)
        (cardDot.background as? GradientDrawable)?.setColor(dotColor)

        val pillLabel = when {
            telemetry.isBlackFrame -> "BLACK FRAME"
            telemetry.status == MonitorStatus.PAUSED -> "PAUSED"
            telemetry.isChartMoving -> "READING…"
            analysis.status == AnalysisStatus.CANNOT_READ -> "ZOOM IN"
            signal.direction == SignalDirection.BUY -> "BUY ${signal.checklistScore}/${signal.checklistMax}"
            signal.direction == SignalDirection.SELL -> "SELL ${signal.checklistScore}/${signal.checklistMax}"
            else -> "WAIT ${signal.checklistScore}/${signal.checklistMax}"
        }
        collapsedText.text = pillLabel

        val titleParts = listOfNotNull(analysis.symbol, analysis.timeframe)
        cardTitle.text = if (titleParts.isNotEmpty()) titleParts.joinToString(" · ") else "SMC"

        signalBadge.text = signal.direction.name
        when (signal.direction) {
            SignalDirection.BUY -> {
                signalBadge.background = roundedRect(Color.parseColor("#0F3B36"), dp(6), tealColor, dp(1))
                signalBadge.setTextColor(Color.parseColor("#5EEAD4"))
            }
            SignalDirection.SELL -> {
                signalBadge.background = roundedRect(crimsonBg, dp(6), crimsonColor, dp(1))
                signalBadge.setTextColor(Color.parseColor("#FCA5A5"))
            }
            SignalDirection.WAIT -> {
                signalBadge.background = roundedRect(surfaceBtn, dp(6), borderColor, dp(1))
                signalBadge.setTextColor(goldColor)
            }
        }
        checklistText.text = "${signal.checklistScore}/${signal.checklistMax} checklist"

        val savedBias = telemetry.savedBiases.firstOrNull {
            analysis.timeframe == null || !it.timeframe.equals(analysis.timeframe, ignoreCase = true)
        } ?: telemetry.savedBiases.firstOrNull()

        if (savedBias != null) {
            val biasLabel = when (savedBias.bias) {
                MarketBias.BULLISH -> "BULL"
                MarketBias.BEARISH -> "BEAR"
                MarketBias.NEUTRAL -> "NEUTRAL"
            }
            biasAgeText.text = "${savedBias.timeframe}: $biasLabel · ${TimeframeBiasStore.formatAge(savedBias.updatedAtMs)}"
            biasAgeText.visibility = View.VISIBLE
        } else {
            biasAgeText.visibility = View.GONE
        }

        val showWarn = telemetry.isBlackFrame || analysis.status == AnalysisStatus.CANNOT_READ
        warningBanner.visibility = if (showWarn) View.VISIBLE else View.GONE
        warningBanner.text = when {
            telemetry.isBlackFrame -> "BLACK FRAME WARNING"
            else -> analysis.message ?: "Cannot read chart - zoom in"
        }

        if (signal.direction != SignalDirection.WAIT && signal.entryPrice != null) {
            levelsText.text = buildString {
                append("E:${fmt(signal.entryPrice)}  SL:${fmt(signal.stopLoss)}")
                append("\nTP1:${fmt(signal.tp1)}  TP2:${fmt(signal.tp2)}  TP3:${fmt(signal.tp3)}")
            }
            levelsText.visibility = View.VISIBLE
        } else {
            levelsText.text = "E:—  SL:—  TP:—"
            levelsText.visibility = if (analysis.status == AnalysisStatus.ANALYZED) View.VISIBLE else View.GONE
        }

        reasonText.text = signal.reason

        val r2Str = analysis.priceAxisFit?.let { String.format(Locale.US, "%.3f", it.rSquared) } ?: "—"
        statsText.text = "${analysis.candleCount} candles · R² $r2Str · FVG:${analysis.activeFvgs.size} OB:${analysis.activeOrderBlocks.size}"

        showHideBtn.text = if (telemetry.isOverlayVisible) "Hide" else "Show"
        if (telemetry.status == MonitorStatus.PAUSED) {
            pauseResumeBtn.text = "Resume"
            pauseResumeBtn.background = roundedRect(tealColor, dp(8), tealColor, dp(1))
            pauseResumeBtn.setTextColor(Color.parseColor("#042F2E"))
        } else {
            pauseResumeBtn.text = "Pause"
            pauseResumeBtn.background = roundedRect(goldColor, dp(8), goldColor, dp(1))
            pauseResumeBtn.setTextColor(Color.parseColor("#1A1405"))
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        collapsedPill.visibility = if (expanded) View.GONE else View.VISIBLE
        expandedCard.visibility = if (expanded) View.VISIBLE else View.GONE
        clampAndUpdateLayout()
    }

    private fun miniButton(label: String, bg: Int, fg: Int, stroke: Int): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = roundedRect(bg, dp(8), stroke, dp(1))
        setPadding(dp(2), 0, dp(2), 0)
        stateListAnimator = null
    }

    private fun roundedRect(fill: Int, radiusPx: Int, stroke: Int, strokeWidthPx: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fill)
            setStroke(strokeWidthPx, stroke)
        }

    private fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun fmt(price: Double?): String {
        if (price == null) return "—"
        return when {
            price >= 1000.0 -> String.format(Locale.US, "%.1f", price)
            price >= 10.0 -> String.format(Locale.US, "%.2f", price)
            else -> String.format(Locale.US, "%.4f", price)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragOrClickListener(view: View, onClick: (() -> Unit)?) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false
        val slop = dp(6)

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) {
                        moved = true
                    }
                    layoutParams.x = initialX + dx
                    layoutParams.y = initialY + dy
                    clampAndUpdateLayout()
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved && onClick != null) {
                        onClick()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun clampAndUpdateLayout() {
        val dm = context.resources.displayMetrics
        // Never allow bubble to cover top SELL/BUY band or far-right price axis
        val minY = (dm.heightPixels * 0.165f).roundToInt()
        val maxY = (dm.heightPixels * 0.84f - rootView.height.coerceAtLeast(dp(48))).roundToInt().coerceAtLeast(minY)
        val maxX = (dm.widthPixels * 0.82f - rootView.width.coerceAtLeast(dp(96))).roundToInt().coerceAtLeast(0)

        layoutParams.x = layoutParams.x.coerceIn(0, maxX)
        layoutParams.y = layoutParams.y.coerceIn(minY, maxY)

        try {
            if (rootView.isAttachedToWindow) {
                windowManager.updateViewLayout(rootView, layoutParams)
            }
        } catch (_: IllegalArgumentException) {
            // Detached
        }
    }
}
