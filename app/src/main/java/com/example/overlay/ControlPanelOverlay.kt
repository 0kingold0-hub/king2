package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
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
import android.widget.SeekBar
import android.widget.TextView
import com.example.state.AppConstants
import com.example.state.MonitorStatus
import com.example.state.OverlayTelemetry
import kotlin.math.roundToInt

/**
 * Small separate touchable & draggable TYPE_APPLICATION_OVERLAY control panel.
 * Provides Show/Hide, Pause/Resume, Transparency slider, and Stop while leaving MT5 interactive.
 */
class ControlPanelOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val onToggleVisibility: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onAlphaChanged: (Float) -> Unit,
    private val onStop: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * density).roundToInt()

    private val bgColor = Color.parseColor("#EB131922")
    private val goldColor = Color.parseColor("#E5B84B")
    private val goldDarkColor = Color.parseColor("#1A1405")
    private val surfaceBtnColor = Color.parseColor("#222C3B")
    private val borderColor = Color.parseColor("#334155")
    private val crimsonColor = Color.parseColor("#EF4444")
    private val crimsonBgColor = Color.parseColor("#471717")
    private val emeraldColor = Color.parseColor("#22C55E")
    private val amberColor = Color.parseColor("#F59E0B")
    private val textPrimaryColor = Color.parseColor("#E8ECF1")
    private val textSecondaryColor = Color.parseColor("#94A3B8")

    private var isCollapsed = false
    private var isDraggingSeekBar = false

    private val statusDotView: View
    private val headerTitle: TextView
    private val collapseButton: TextView
    private val bodyContainer: LinearLayout
    private val metricsText: TextView
    private val warningText: TextView
    private val showHideButton: Button
    private val pauseResumeButton: Button
    private val alphaLabel: TextView
    private val alphaSeekBar: SeekBar

    val rootView: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedRect(bgColor, dp(16), goldColor, dp(1))
        elevation = dp(10).toFloat()
        setPadding(dp(10), dp(8), dp(10), dp(10))
    }

    init {
        // Header row (drag handle)
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            contentDescription = "Drag handle for floating panel"
        }

        statusDotView = View(context).apply {
            val size = dp(9)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(emeraldColor)
            }
        }

        headerTitle = TextView(context).apply {
            text = "OVERLAY CTRL"
            setTextColor(goldColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        collapseButton = TextView(context).apply {
            text = "—"
            gravity = Gravity.CENTER
            setTextColor(textPrimaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Collapse or expand floating control panel"
            background = roundedRect(surfaceBtnColor, dp(10), borderColor, dp(1))
            setOnClickListener {
                isCollapsed = !isCollapsed
                bodyContainer.visibility = if (isCollapsed) View.GONE else View.VISIBLE
                text = if (isCollapsed) "+" else "—"
                updatePanelLayout()
            }
        }

        headerRow.addView(statusDotView)
        headerRow.addView(headerTitle)
        headerRow.addView(collapseButton)
        attachDragListener(headerRow)
        rootView.addView(headerRow)

        // Collapsible body
        bodyContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }

        metricsText = TextView(context).apply {
            text = "— · F:0 · Δ:0"
            setTextColor(textSecondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        bodyContainer.addView(metricsText)

        warningText = TextView(context).apply {
            text = "⚠ BLACK FRAME"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FCA5A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = roundedRect(crimsonBgColor, dp(8), crimsonColor, dp(1))
            setPadding(dp(6), dp(4), dp(6), dp(4))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        bodyContainer.addView(warningText)

        // Row 1: Show/Hide + Pause/Resume
        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        showHideButton = createPanelButton("Hide", surfaceBtnColor, textPrimaryColor, borderColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { onToggleVisibility() }
        }

        pauseResumeButton = createPanelButton("Pause", goldColor, goldDarkColor, goldColor).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { onTogglePause() }
        }

        buttonRow.addView(showHideButton)
        buttonRow.addView(pauseResumeButton)
        bodyContainer.addView(buttonRow)

        // Transparency slider row
        alphaLabel = TextView(context).apply {
            text = "Transparency: 80%"
            setTextColor(textSecondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(2), 0, dp(2), dp(2))
        }
        bodyContainer.addView(alphaLabel)

        alphaSeekBar = SeekBar(context).apply {
            max = 80 // maps 0..80 -> 0.20f..1.00f
            progress = 60 // default 0.80f
            minimumHeight = dp(48)
            contentDescription = "Overlay transparency slider"
            progressTintList = ColorStateList.valueOf(goldColor)
            thumbTintList = ColorStateList.valueOf(goldColor)
            progressBackgroundTintList = ColorStateList.valueOf(borderColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val alpha = (AppConstants.MIN_OVERLAY_ALPHA + progress / 100f)
                        .coerceIn(AppConstants.MIN_OVERLAY_ALPHA, AppConstants.MAX_OVERLAY_ALPHA)
                    alphaLabel.text = "Transparency: ${(alpha * 100).roundToInt()}%"
                    if (fromUser) {
                        onAlphaChanged(alpha)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    isDraggingSeekBar = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isDraggingSeekBar = false
                }
            })
        }
        bodyContainer.addView(alphaSeekBar)

        // Stop button
        val stopButton = createPanelButton("Stop", crimsonBgColor, Color.parseColor("#FCA5A5"), crimsonColor).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(4) }
            setOnClickListener { onStop() }
        }
        bodyContainer.addView(stopButton)

        rootView.addView(bodyContainer)
    }

    fun updateState(telemetry: OverlayTelemetry) {
        val dotColor = when {
            telemetry.isBlackFrame -> crimsonColor
            telemetry.status == MonitorStatus.PAUSED -> amberColor
            telemetry.status == MonitorStatus.RUNNING -> emeraldColor
            else -> goldColor
        }
        (statusDotView.background as? GradientDrawable)?.setColor(dotColor)

        metricsText.text = "${telemetry.formattedFrameSize} · F:${telemetry.frameCount} · Δ:${telemetry.changeCount}"
        warningText.visibility = if (telemetry.isBlackFrame) View.VISIBLE else View.GONE

        showHideButton.text = if (telemetry.isOverlayVisible) "Hide" else "Show"
        if (telemetry.status == MonitorStatus.PAUSED) {
            pauseResumeButton.text = "Resume"
            pauseResumeButton.background = roundedRect(emeraldColor, dp(10), emeraldColor, dp(1))
            pauseResumeButton.setTextColor(Color.parseColor("#052E16"))
        } else {
            pauseResumeButton.text = "Pause"
            pauseResumeButton.background = roundedRect(goldColor, dp(10), goldColor, dp(1))
            pauseResumeButton.setTextColor(goldDarkColor)
        }

        if (!isDraggingSeekBar) {
            val pct = (telemetry.overlayAlpha * 100).roundToInt()
            alphaLabel.text = "Transparency: $pct%"
            val expectedProgress = ((telemetry.overlayAlpha - AppConstants.MIN_OVERLAY_ALPHA) * 100f)
                .roundToInt()
                .coerceIn(0, 80)
            if (alphaSeekBar.progress != expectedProgress) {
                alphaSeekBar.progress = expectedProgress
            }
        }
    }

    private fun createPanelButton(
        label: String,
        bg: Int,
        fg: Int,
        stroke: Int
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = roundedRect(bg, dp(10), stroke, dp(1))
        setPadding(dp(8), 0, dp(8), 0)
        stateListAnimator = null
    }

    private fun roundedRect(fill: Int, radiusPx: Int, stroke: Int, strokeWidthPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fill)
            setStroke(strokeWidthPx, stroke)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(handle: View) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dm = context.resources.displayMetrics
                    val maxX = (dm.widthPixels - rootView.width).coerceAtLeast(0)
                    val maxY = (dm.heightPixels - rootView.height).coerceAtLeast(0)
                    layoutParams.x = (initialX + (event.rawX - initialTouchX).roundToInt()).coerceIn(0, maxX)
                    layoutParams.y = (initialY + (event.rawY - initialTouchY).roundToInt()).coerceIn(0, maxY)
                    updatePanelLayout()
                    true
                }

                else -> false
            }
        }
    }

    private fun updatePanelLayout() {
        try {
            if (rootView.isAttachedToWindow) {
                windowManager.updateViewLayout(rootView, layoutParams)
            }
        } catch (_: IllegalArgumentException) {
            // View already removed from WindowManager
        }
    }
}
