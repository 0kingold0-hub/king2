package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.example.reading.MaskRect
import com.example.state.CaptureMode
import com.example.analysis.AnalysisStatus
import com.example.analysis.DrawLineMode
import com.example.analysis.MarketBias
import com.example.analysis.SignalDirection
import com.example.analysis.SignalMode
import com.example.state.MonitorStatus
import com.example.state.OverlayStateHolder
import com.example.state.OverlayTelemetry
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Small collapsible draggable bubble kept in bottom-left safe area (never covers recent candles,
 * right price axis, or top SELL/BUY buttons).
 * Expanded tabs: Signal | TFs | Tools. Tap active trade box to view full "Why" details.
 */
class ControlBubbleOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val onToggleVisibility: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onToggleDrawLine: () -> Unit,
    private val onDeleteLastLine: () -> Unit,
    private val onStop: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * density).roundToInt()

    private val bgColor = Color.parseColor("#EC111720")
    private val surfaceBtn = Color.parseColor("#1E293B")
    private val goldColor = Color.parseColor("#E5B84B")
    private val tealColor = Color.parseColor("#14B8A6")
    private val blueColor = Color.parseColor("#3B82F6")
    private val crimsonColor = Color.parseColor("#EF4444")
    private val crimsonBg = Color.parseColor("#471717")
    private val amberColor = Color.parseColor("#F59E0B")
    private val borderColor = Color.parseColor("#334155")
    private val textPrimary = Color.parseColor("#E8ECF1")
    private val textSecondary = Color.parseColor("#94A3B8")

    private enum class Tab { SIGNAL, TFS, TOOLS }
    private var activeTab = Tab.SIGNAL
    private var showFullWhy = false
    private var isPanelExpanded = false
    private var currentBorderRgb = borderColor

    private val uiHandler = Handler(Looper.getMainLooper())
    private val autoCloseRunnable = Runnable {
        if (isPanelExpanded) {
            setExpanded(false)
        }
    }

    val bubbleBgRgb: Int get() = bgColor
    val bubbleBorderRgb: Int get() = currentBorderRgb

    private val collapsedPill: LinearLayout
    private val collapsedDot: View
    private val collapsedText: TextView

    private val expandedCard: LinearLayout
    private val cardDot: View
    private val cardTitle: TextView
    private val tabSignalBtn: Button
    private val tabTfsBtn: Button
    private val tabToolsBtn: Button

    private val signalPane: LinearLayout
    private val warningBanner: TextView
    private val signalRow: LinearLayout
    private val signalBadge: TextView
    private val checklistText: TextView
    private val levelsText: TextView
    private val reasonText: TextView
    private val statsText: TextView

    private val tfsPane: LinearLayout
    private val toolsPane: LinearLayout
    private val smcBtn: Button
    private val ictBtn: Button
    private val srBtn: Button
    private val modeBtn: Button
    private val alertsBtn: Button
    private val drawLineBtn: Button
    private val deleteLineBtn: Button
    private val closeTradeBtn: Button
    private val showHideBtn: Button
    private val pauseResumeBtn: Button

    val rootView: LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        collapsedPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(11), dp(6), dp(12), dp(6))
            background = roundedRect(bgColor, dp(24), goldColor, dp(1))
            elevation = dp(8).toFloat()
        }
        collapsedDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
            background = circle(goldColor)
        }
        collapsedText = TextView(context).apply {
            text = "SMC"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }
        collapsedPill.addView(collapsedDot)
        collapsedPill.addView(collapsedText)
        attachDragOrClickListener(collapsedPill) { setExpanded(true) }

        expandedCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(5), dp(9), dp(7))
            background = roundedRect(bgColor, dp(14), borderColor, dp(1))
            elevation = dp(10).toFloat()
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(244), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        // Header
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }
        cardDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
            background = circle(goldColor)
        }
        cardTitle = TextView(context).apply {
            text = "SMC"
            setTextColor(goldColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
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
            contentDescription = "Collapse bubble"
            setOnClickListener { setExpanded(false) }
        }
        headerRow.addView(cardDot)
        headerRow.addView(cardTitle)
        headerRow.addView(collapseBtn)
        attachDragOrClickListener(headerRow, null)
        expandedCard.addView(headerRow)

        // Tabs: Signal | TFs | Tools
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
        }
        tabSignalBtn = miniButton("Signal", goldColor, Color.parseColor("#1A1405"), goldColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { activeTab = Tab.SIGNAL; refreshTabUi(); resetAutoCloseTimer() }
        }
        tabTfsBtn = miniButton("TFs", surfaceBtn, textPrimary, borderColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { activeTab = Tab.TFS; refreshTabUi(); resetAutoCloseTimer() }
        }
        tabToolsBtn = miniButton("Tools", surfaceBtn, textPrimary, borderColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { activeTab = Tab.TOOLS; refreshTabUi(); resetAutoCloseTimer() }
        }
        tabRow.addView(tabSignalBtn)
        tabRow.addView(tabTfsBtn)
        tabRow.addView(tabToolsBtn)
        expandedCard.addView(tabRow)

        // --- Signal Pane ---
        signalPane = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        warningBanner = TextView(context).apply {
            setTextColor(Color.parseColor("#FCA5A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = roundedRect(crimsonBg, dp(8), crimsonColor, dp(1))
            setPadding(dp(7), dp(5), dp(7), dp(5))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            }
        }
        signalRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(3))
            setOnClickListener {
                showFullWhy = !showFullWhy
                reasonText.maxLines = if (showFullWhy) 6 else 2
                resetAutoCloseTimer()
            }
        }
        signalBadge = TextView(context).apply {
            text = "WAIT"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = roundedRect(surfaceBtn, dp(6), borderColor, dp(1))
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        checklistText = TextView(context).apply {
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(7), 0, 0, 0)
        }
        signalRow.addView(signalBadge)
        signalRow.addView(checklistText)

        levelsText = TextView(context).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.3f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(4), dp(3), dp(4), dp(3))
            background = roundedRect(Color.parseColor("#162032"), dp(6), borderColor, dp(1))
            visibility = View.GONE
            setOnClickListener {
                showFullWhy = !showFullWhy
                reasonText.maxLines = if (showFullWhy) 6 else 2
                resetAutoCloseTimer()
            }
        }
        reasonText = TextView(context).apply {
            text = "Waiting for chart…"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            maxLines = 2
            setPadding(0, dp(3), 0, dp(3))
        }
        closeTradeBtn = miniButton("Close active trade", crimsonBg, Color.parseColor("#FCA5A5"), crimsonColor).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { bottomMargin = dp(4) }
            visibility = View.GONE
            setOnClickListener { OverlayStateHolder.closeActiveTradeManually(); resetAutoCloseTimer() }
        }
        signalPane.addView(warningBanner)
        signalPane.addView(signalRow)
        signalPane.addView(levelsText)
        signalPane.addView(reasonText)
        signalPane.addView(closeTradeBtn)
        expandedCard.addView(signalPane)

        // --- TFs Pane ---
        tfsPane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(2), 0, dp(4))
        }
        expandedCard.addView(tfsPane)

        // --- Tools Pane ---
        toolsPane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val stratRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
        }
        smcBtn = miniButton("SMC", tealColor, Color.parseColor("#042F2E"), tealColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { OverlayStateHolder.toggleSmc(); resetAutoCloseTimer() }
        }
        ictBtn = miniButton("ICT", tealColor, Color.parseColor("#042F2E"), tealColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { OverlayStateHolder.toggleIct(); resetAutoCloseTimer() }
        }
        srBtn = miniButton("S/R", tealColor, Color.parseColor("#042F2E"), tealColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { OverlayStateHolder.toggleSr(); resetAutoCloseTimer() }
        }
        stratRow.addView(smcBtn); stratRow.addView(ictBtn); stratRow.addView(srBtn)
        toolsPane.addView(stratRow)

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
        }
        modeBtn = miniButton("NORMAL", goldColor, Color.parseColor("#1A1405"), goldColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener {
                val cur = OverlayStateHolder.state.value.settings.signalMode
                OverlayStateHolder.setSignalMode(if (cur == SignalMode.NORMAL) SignalMode.SCALP else SignalMode.NORMAL)
                resetAutoCloseTimer()
            }
        }
        alertsBtn = miniButton("Alerts ON", tealColor, Color.parseColor("#042F2E"), tealColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { OverlayStateHolder.toggleAlerts(); resetAutoCloseTimer() }
        }
        modeRow.addView(modeBtn); modeRow.addView(alertsBtn)
        toolsPane.addView(modeRow)

        val drawRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
        }
        drawLineBtn = miniButton("Draw line", surfaceBtn, Color.parseColor("#93C5FD"), blueColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { onToggleDrawLine(); setExpanded(false) }
        }
        deleteLineBtn = miniButton("Del line", surfaceBtn, textPrimary, borderColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { onDeleteLastLine(); resetAutoCloseTimer() }
        }
        drawRow.addView(drawLineBtn); drawRow.addView(deleteLineBtn)
        toolsPane.addView(drawRow)
        expandedCard.addView(toolsPane)

        // Footer stats
        statsText = TextView(context).apply {
            text = "0 candles · 0 ms"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2), 0, dp(5))
        }
        expandedCard.addView(statsText)

        // Controls row
        val ctrlRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        showHideBtn = miniButton("Hide", surfaceBtn, textPrimary, borderColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { onToggleVisibility() }
        }
        pauseResumeBtn = miniButton("Pause", goldColor, Color.parseColor("#1A1405"), goldColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(3) }
            setOnClickListener { onTogglePause() }
        }
        val stopBtn = miniButton("Stop", crimsonBg, Color.parseColor("#FCA5A5"), crimsonColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { onStop() }
        }
        ctrlRow.addView(showHideBtn); ctrlRow.addView(pauseResumeBtn); ctrlRow.addView(stopBtn)
        expandedCard.addView(ctrlRow)

        rootView.addView(collapsedPill)
        rootView.addView(expandedCard)
    }

    fun updateState(telemetry: OverlayTelemetry) {
        val analysis = telemetry.analysis
        val active = telemetry.activeTrade
        val signal = analysis.signal
        val settings = telemetry.settings

        val dotColor = when {
            telemetry.isBlackFrame -> crimsonColor
            telemetry.drawLineMode != DrawLineMode.OFF -> blueColor
            telemetry.status == MonitorStatus.PAUSED -> amberColor
            telemetry.isReReadingChart -> blueColor
            analysis.status == AnalysisStatus.CANNOT_READ -> amberColor
            active?.direction == SignalDirection.BUY || signal?.direction == SignalDirection.BUY -> tealColor
            active?.direction == SignalDirection.SELL || signal?.direction == SignalDirection.SELL -> crimsonColor
            else -> goldColor
        }
        (collapsedDot.background as? GradientDrawable)?.setColor(dotColor)
        (cardDot.background as? GradientDrawable)?.setColor(dotColor)

        val msTag = if (analysis.processingTimeMs > 0) " ${analysis.processingTimeMs}ms" else ""
        collapsedText.text = when {
            telemetry.isBlackFrame -> "BLACK"
            telemetry.drawLineMode == DrawLineMode.WAITING_FIRST_POINT -> "TAP P1"
            telemetry.drawLineMode == DrawLineMode.WAITING_SECOND_POINT -> "TAP P2"
            telemetry.status == MonitorStatus.PAUSED -> "PAUSED"
            telemetry.isReReadingChart -> "SYNC"
            analysis.status == AnalysisStatus.CANNOT_READ -> "NO READ"
            active != null -> "${active.direction.name} LIVE"
            signal == null -> "SMC$msTag"
            else -> "${signal.direction.name}$msTag"
        }

        val titleParts = listOfNotNull(analysis.symbol, analysis.timeframe)
        cardTitle.text = if (titleParts.isNotEmpty()) "${titleParts.joinToString(" · ")} · ${settings.signalMode.label}" else "SMC · ${settings.signalMode.label}"

        val warnText = when {
            telemetry.isBlackFrame -> "BLACK FRAME WARNING"
            telemetry.isReReadingChart -> "Stabilizing…"
            telemetry.captureMode == CaptureMode.WHOLE_SCREEN_MASKED ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    "Whole screen shared — restart & choose MT5 app"
                } else {
                    "Overlay masking active (Android < 14)"
                }
            analysis.status == AnalysisStatus.CANNOT_READ -> analysis.message ?: "Cannot read chart - zoom in"
            else -> null
        }
        warningBanner.visibility = if (warnText != null) View.VISIBLE else View.GONE
        warningBanner.text = warnText ?: ""

        if (active != null) {
            signalRow.visibility = View.VISIBLE
            signalBadge.text = "${active.direction.name} LIVE"
            val isBuy = active.direction == SignalDirection.BUY
            signalBadge.background = roundedRect(if (isBuy) Color.parseColor("#0F3B36") else crimsonBg, dp(6), if (isBuy) tealColor else crimsonColor, dp(1))
            signalBadge.setTextColor(Color.parseColor(if (isBuy) "#5EEAD4" else "#FCA5A5"))
            checklistText.text = "Tap for why · ${active.mode.label}"
            val rrStr = active.riskRewardTp1?.let { String.format(Locale.US, " 1:%.1f", it) } ?: ""
            levelsText.text = "E:${fmt(active.entryPrice)} SL:${fmt(active.stopLoss)} R:R$rrStr\nTP1:${fmt(active.tp1)}${if (active.tp1Hit) "✓" else ""} TP2:${fmt(active.tp2)}${if (active.tp2Hit) "✓" else ""} TP3:${fmt(active.tp3)}"
            levelsText.visibility = View.VISIBLE
            reasonText.text = active.reason
            closeTradeBtn.visibility = View.VISIBLE
        } else if (signal != null) {
            signalRow.visibility = View.VISIBLE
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
            checklistText.text = "${signal.checklistScore}/${signal.checklistMax} · W:${telemetry.journalSummary.wins} L:${telemetry.journalSummary.losses}"
            levelsText.visibility = View.GONE
            reasonText.text = telemetry.statusNote ?: signal.reason
            closeTradeBtn.visibility = View.GONE
        } else {
            signalRow.visibility = View.GONE
            levelsText.visibility = View.GONE
            closeTradeBtn.visibility = View.GONE
            reasonText.text = telemetry.statusNote ?: analysis.message ?: "Waiting for chart…"
        }

        // TFs pane
        tfsPane.removeAllViews()
        for (row in telemetry.dashboardRows) {
            tfsPane.addView(TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(2), dp(2), dp(2), dp(2))
                if (!row.isRead) {
                    text = "${row.timeframe.padEnd(3)} · Not read"
                    setTextColor(Color.parseColor("#64748B"))
                } else {
                    text = "${row.timeframe.padEnd(3)} · ${row.bias?.label ?: "Range"} · ${row.lastStructure ?: "—"} · ${row.ageText}"
                    setTextColor(
                        when (row.bias) {
                            MarketBias.BULLISH -> Color.parseColor("#5EEAD4")
                            MarketBias.BEARISH -> Color.parseColor("#FCA5A5")
                            else -> goldColor
                        }
                    )
                }
            })
        }

        // Tools pane toggle states
        styleToggle(smcBtn, "SMC", settings.smcEnabled)
        styleToggle(ictBtn, "ICT", settings.ictEnabled)
        styleToggle(srBtn, "S/R", settings.srEnabled)
        styleToggle(alertsBtn, if (settings.alertsEnabled) "Alerts ON" else "Alerts OFF", settings.alertsEnabled)
        modeBtn.text = settings.signalMode.label

        val kz = analysis.killZone?.let { " · ${it.name}" } ?: ""
        val themeTag = when (analysis.chartRegion?.isDarkChart ?: telemetry.isDarkChartDetected) {
            true -> "Dark"
            false -> "Light"
            null -> ""
        }
        val themeSuffix = if (themeTag.isNotEmpty()) " · $themeTag" else ""
        statsText.text = "${analysis.candleCount} bars · ${analysis.processingTimeMs}ms$themeSuffix · SR:${analysis.supportZones.size}/${analysis.resistanceZones.size}$kz"

        if (telemetry.drawLineMode != DrawLineMode.OFF) {
            drawLineBtn.text = "Cancel"
            drawLineBtn.background = roundedRect(blueColor, dp(8), blueColor, dp(1))
            drawLineBtn.setTextColor(Color.WHITE)
        } else {
            drawLineBtn.text = "Draw line"
            drawLineBtn.background = roundedRect(surfaceBtn, dp(8), blueColor, dp(1))
            drawLineBtn.setTextColor(Color.parseColor("#93C5FD"))
        }
        deleteLineBtn.isEnabled = telemetry.userTrendLines.isNotEmpty()
        deleteLineBtn.alpha = if (telemetry.userTrendLines.isNotEmpty()) 1f else 0.45f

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

        refreshTabUi()
    }

    private fun styleToggle(btn: Button, label: String, on: Boolean) {
        btn.text = label
        if (on) {
            btn.background = roundedRect(tealColor, dp(8), tealColor, dp(1))
            btn.setTextColor(Color.parseColor("#042F2E"))
        } else {
            btn.background = roundedRect(surfaceBtn, dp(8), borderColor, dp(1))
            btn.setTextColor(textSecondary)
        }
    }

    private fun refreshTabUi() {
        signalPane.visibility = if (activeTab == Tab.SIGNAL) View.VISIBLE else View.GONE
        tfsPane.visibility = if (activeTab == Tab.TFS) View.VISIBLE else View.GONE
        toolsPane.visibility = if (activeTab == Tab.TOOLS) View.VISIBLE else View.GONE

        fun setTabStyle(btn: Button, active: Boolean) {
            if (active) {
                btn.background = roundedRect(goldColor, dp(8), goldColor, dp(1))
                btn.setTextColor(Color.parseColor("#1A1405"))
            } else {
                btn.background = roundedRect(surfaceBtn, dp(8), borderColor, dp(1))
                btn.setTextColor(textPrimary)
            }
        }
        setTabStyle(tabSignalBtn, activeTab == Tab.SIGNAL)
        setTabStyle(tabTfsBtn, activeTab == Tab.TFS)
        setTabStyle(tabToolsBtn, activeTab == Tab.TOOLS)
    }

    private fun setExpanded(expanded: Boolean) {
        isPanelExpanded = expanded
        collapsedPill.visibility = if (expanded) View.GONE else View.VISIBLE
        expandedCard.visibility = if (expanded) View.VISIBLE else View.GONE
        currentBorderRgb = if (expanded) borderColor else goldColor
        if (expanded) {
            resetAutoCloseTimer()
        } else {
            uiHandler.removeCallbacks(autoCloseRunnable)
        }
        clampAndUpdateLayout()
    }

    private fun resetAutoCloseTimer() {
        uiHandler.removeCallbacks(autoCloseRunnable)
        if (isPanelExpanded) {
            uiHandler.postDelayed(autoCloseRunnable, AUTO_CLOSE_MS)
        }
    }

    /**
     * Returns the bubble/panel's current rectangle in screen coordinates so the capture pipeline
     * can detect whole-screen vs single-app capture and mask out our own UI pixels.
     */
    fun getScreenBoundsRect(): MaskRect? {
        if (rootView.visibility != View.VISIBLE || !rootView.isAttachedToWindow) return null
        val w = rootView.width
        val h = rootView.height
        if (w <= 0 || h <= 0) return null
        val loc = IntArray(2)
        rootView.getLocationOnScreen(loc)
        return MaskRect(loc[0], loc[1], loc[0] + w, loc[1] + h)
    }

    fun dispose() {
        uiHandler.removeCallbacks(autoCloseRunnable)
    }

    private fun miniButton(label: String, bg: Int, fg: Int, stroke: Int): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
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
                    if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) moved = true
                    layoutParams.x = initialX + dx
                    layoutParams.y = initialY + dy
                    clampAndUpdateLayout()
                    resetAutoCloseTimer()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && onClick != null) onClick()
                    else resetAutoCloseTimer()
                    true
                }
                else -> false
            }
        }
    }

    private fun clampAndUpdateLayout() {
        val dm = context.resources.displayMetrics
        val minY = (dm.heightPixels * 0.165f).roundToInt()
        val maxY = (dm.heightPixels * 0.84f - rootView.height.coerceAtLeast(dp(48))).roundToInt().coerceAtLeast(minY)
        // Stay safely left of right-edge recent candles and price axis (~72% width when collapsed/expanded)
        val safeRightBound = (dm.widthPixels * 0.72f).roundToInt()
        val maxX = (safeRightBound - rootView.width.coerceAtLeast(dp(72))).coerceAtLeast(0)
        layoutParams.x = layoutParams.x.coerceIn(0, maxX)
        layoutParams.y = layoutParams.y.coerceIn(minY, maxY)
        try {
            if (rootView.isAttachedToWindow) windowManager.updateViewLayout(rootView, layoutParams)
        } catch (_: IllegalArgumentException) { }
    }

    companion object {
        const val AUTO_CLOSE_MS = 4000L
    }
}
