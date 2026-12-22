package com.example.state

import android.content.Context
import com.example.analysis.ActiveTrade
import com.example.analysis.AnalysisStatus
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.DrawLineMode
import com.example.analysis.JournalEntry
import com.example.analysis.JournalSummary
import com.example.analysis.MarketBias
import com.example.analysis.SettingsStore
import com.example.analysis.SignalMode
import com.example.analysis.StrategySettings
import com.example.analysis.TimeframeBias
import com.example.analysis.TimeframeBiasStore
import com.example.analysis.TimeframeDashboardRow
import com.example.analysis.TradeJournalStore
import com.example.analysis.TrendLineStore
import com.example.analysis.UserTrendLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class MonitorStatus {
    IDLE,
    STARTING,
    RUNNING,
    PAUSED,
    ERROR
}

data class PendingLinePoint(
    val x: Float,
    val y: Float,
    val price: Double,
    val offsetFromLastCandle: Float
)

enum class CaptureMode {
    UNKNOWN,
    SINGLE_APP,
    WHOLE_SCREEN_MASKED
}

data class OverlayTelemetry(
    val status: MonitorStatus = MonitorStatus.IDLE,
    val isOverlayVisible: Boolean = true,
    val overlayAlpha: Float = AppConstants.DEFAULT_OVERLAY_ALPHA,
    val captureMode: CaptureMode = CaptureMode.UNKNOWN,
    val isDarkChartDetected: Boolean? = null,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val frameCount: Long = 0L,
    val changeCount: Long = 0L,
    val resizeCount: Int = 0,
    val isBlackFrame: Boolean = false,
    val consecutiveBlackFrames: Int = 0,
    val isReReadingChart: Boolean = false,
    val drawLineMode: DrawLineMode = DrawLineMode.OFF,
    val pendingLinePoint: PendingLinePoint? = null,
    val settings: StrategySettings = StrategySettings(),
    val analysis: ChartAnalysisResult = ChartAnalysisResult(),
    val activeTrade: ActiveTrade? = null,
    val journalEntries: List<JournalEntry> = emptyList(),
    val journalSummary: JournalSummary = JournalSummary(0, 0, 0, 0.0),
    val userTrendLines: List<UserTrendLine> = emptyList(),
    val savedBiases: List<TimeframeBias> = emptyList(),
    val dashboardRows: List<TimeframeDashboardRow> = emptyList(),
    val statusNote: String? = null,
    val errorMessage: String? = null
) {
    val isServiceActive: Boolean
        get() = status == MonitorStatus.STARTING ||
            status == MonitorStatus.RUNNING ||
            status == MonitorStatus.PAUSED

    val formattedFrameSize: String
        get() = if (frameWidth > 0 && frameHeight > 0) "${frameWidth}×${frameHeight}" else "—"
}

object OverlayStateHolder {
    private val _state = MutableStateFlow(OverlayTelemetry())
    val state: StateFlow<OverlayTelemetry> = _state.asStateFlow()

    val biasStore = TimeframeBiasStore()

    @Volatile
    private var trendLineStore: TrendLineStore = TrendLineStore(null)
    @Volatile
    private var settingsStore: SettingsStore = SettingsStore(null)
    @Volatile
    var journalStore: TradeJournalStore = TradeJournalStore(null)
        private set

    private var persistenceInitialized = false

    init {
        _state.update { it.copy(dashboardRows = biasStore.dashboardRows(null)) }
    }

    fun initPersistence(context: Context) {
        if (!persistenceInitialized) {
            val appCtx = context.applicationContext
            trendLineStore = TrendLineStore(appCtx)
            settingsStore = SettingsStore(appCtx)
            journalStore = TradeJournalStore(appCtx)
            persistenceInitialized = true
            _state.update { current ->
                current.copy(
                    settings = settingsStore.load(),
                    activeTrade = journalStore.getActiveTrade(),
                    journalEntries = journalStore.getEntries(),
                    journalSummary = journalStore.getSummary()
                )
            }
        }
    }

    fun update(transform: (OverlayTelemetry) -> OverlayTelemetry) {
        _state.update(transform)
    }

    fun setAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(AppConstants.MIN_OVERLAY_ALPHA, AppConstants.MAX_OVERLAY_ALPHA)
        _state.update { it.copy(overlayAlpha = clamped) }
    }

    fun updateSettings(transform: (StrategySettings) -> StrategySettings) {
        val next = transform(_state.value.settings)
        settingsStore.save(next)
        _state.update { it.copy(settings = next) }
    }

    fun toggleSmc() = updateSettings { it.copy(smcEnabled = !it.smcEnabled) }
    fun toggleIct() = updateSettings { it.copy(ictEnabled = !it.ictEnabled) }
    fun toggleSr() = updateSettings { it.copy(srEnabled = !it.srEnabled) }
    fun toggleAlerts() = updateSettings { it.copy(alertsEnabled = !it.alertsEnabled) }
    fun setSignalMode(mode: SignalMode) = updateSettings { it.copy(signalMode = mode) }

    fun getHigherTimeframeBias(symbol: String?, timeframe: String?): Pair<MarketBias?, String?> {
        val tf = TimeframeBiasStore.normalizeTimeframe(timeframe) ?: return null to null
        val chain = when (tf) {
            "M1" -> listOf("M15", "H1", "H4")
            "M5" -> listOf("H1", "H4", "D1")
            "M15" -> listOf("H1", "H4", "D1")
            "M30" -> listOf("H4", "D1")
            "H1" -> listOf("H4", "D1")
            "H4" -> listOf("D1")
            else -> emptyList()
        }
        for (higher in chain) {
            val saved = biasStore.get(symbol, higher)
            if (saved != null) return saved.bias to higher
        }
        return null to chain.firstOrNull()
    }

    fun syncJournalState() {
        _state.update { current ->
            current.copy(
                activeTrade = journalStore.getActiveTrade(),
                journalEntries = journalStore.getEntries(),
                journalSummary = journalStore.getSummary()
            )
        }
    }

    fun closeActiveTradeManually() {
        val lastClose = _state.value.analysis.signal?.entryPrice
        journalStore.closeActiveManually(exitPrice = lastClose)
        syncJournalState()
    }

    fun clearJournal() {
        journalStore.clearJournal()
        syncJournalState()
    }

    fun startDrawLineMode() {
        val current = _state.value
        val hasAnchor = current.analysis.status == AnalysisStatus.ANALYZED &&
            current.analysis.priceAxisFit?.isReliable == true &&
            current.analysis.candleAnchor != null
        if (!hasAnchor) {
            _state.update { it.copy(statusNote = "Open a readable chart to draw a line") }
            return
        }
        _state.update {
            it.copy(
                drawLineMode = DrawLineMode.WAITING_FIRST_POINT,
                pendingLinePoint = null,
                statusNote = "Tap point 1 on chart"
            )
        }
    }

    fun cancelDrawLineMode() {
        _state.update { it.copy(drawLineMode = DrawLineMode.OFF, pendingLinePoint = null, statusNote = null) }
    }

    fun recordLineTap(x: Float, y: Float) {
        val current = _state.value
        val analysis = current.analysis
        val fit = analysis.priceAxisFit ?: return
        val anchor = analysis.candleAnchor ?: return
        if (anchor.candleSpacingPx <= 0.1f) return

        val price = fit.priceAtY(y)
        val offsetBars = (x - anchor.lastCandleX) / anchor.candleSpacingPx

        when (current.drawLineMode) {
            DrawLineMode.WAITING_FIRST_POINT -> {
                _state.update {
                    it.copy(
                        drawLineMode = DrawLineMode.WAITING_SECOND_POINT,
                        pendingLinePoint = PendingLinePoint(x, y, price, offsetBars),
                        statusNote = "Tap point 2 on chart"
                    )
                }
            }
            DrawLineMode.WAITING_SECOND_POINT -> {
                val p1 = current.pendingLinePoint
                if (p1 != null) {
                    val sym = analysis.symbol ?: "UNKNOWN"
                    val tf = analysis.timeframe ?: "M5"
                    trendLineStore.addLine(sym, tf, p1.price, p1.offsetFromLastCandle, price, offsetBars)
                    _state.update {
                        it.copy(
                            drawLineMode = DrawLineMode.OFF,
                            pendingLinePoint = null,
                            userTrendLines = trendLineStore.getLines(sym, tf),
                            statusNote = "Trend line saved for $sym $tf"
                        )
                    }
                } else {
                    cancelDrawLineMode()
                }
            }
            DrawLineMode.OFF -> Unit
        }
    }

    fun deleteLastTrendLine() {
        val analysis = _state.value.analysis
        val sym = analysis.symbol ?: "UNKNOWN"
        val tf = analysis.timeframe ?: "M5"
        val removed = trendLineStore.deleteLastLine(sym, tf)
        _state.update {
            it.copy(
                userTrendLines = trendLineStore.getLines(sym, tf),
                statusNote = if (removed) "Deleted last trend line" else "No lines on $sym $tf"
            )
        }
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (_state.value.captureMode != mode) {
            _state.update { it.copy(captureMode = mode) }
        }
    }

    fun setDarkChartDetected(isDark: Boolean) {
        if (_state.value.isDarkChartDetected != isDark) {
            _state.update { it.copy(isDarkChartDetected = isDark) }
        }
    }

    /**
     * Called immediately on pan, zoom, symbol, or timeframe switch so stale drawings vanish at once
     * while waiting 220ms for stability before re-reading.
     */
    fun clearDrawingsForPendingReread(reason: String = "Chart moved — stabilizing…") {
        _state.update { current ->
            current.copy(
                isReReadingChart = true,
                drawLineMode = DrawLineMode.OFF,
                pendingLinePoint = null,
                analysis = current.analysis.copy(
                    status = AnalysisStatus.IDLE,
                    message = reason
                ),
                userTrendLines = emptyList(),
                statusNote = reason
            )
        }
    }

    /**
     * Keeps the last valid drawings visible if a transient notification or popup briefly blocks a read
     * without the user actually panning, zooming, or switching charts.
     */
    fun preserveDrawingsOnTransientReadFailure(reason: String) {
        _state.update { current ->
            if (current.analysis.status == AnalysisStatus.ANALYZED) {
                current.copy(isReReadingChart = false, statusNote = reason)
            } else {
                current
            }
        }
    }

    fun publishAnalysis(result: ChartAnalysisResult) {
        if (result.status == AnalysisStatus.ANALYZED) {
            val structLabel = result.latestChoch?.shortLabel ?: result.latestBos?.shortLabel ?: "—"
            biasStore.record(
                symbol = result.symbol,
                timeframe = result.timeframe,
                bias = result.trendBias,
                lastStructure = structLabel,
                nowMs = result.analyzedAtMs
            )
        }
        val lines = if (result.status == AnalysisStatus.ANALYZED) {
            trendLineStore.getLines(result.symbol, result.timeframe)
        } else {
            emptyList()
        }
        val rows = biasStore.dashboardRows(result.symbol, result.analyzedAtMs)
        val biases = biasStore.allForSymbol(result.symbol)

        _state.update { current ->
            current.copy(
                isReReadingChart = false,
                isDarkChartDetected = result.chartRegion?.isDarkChart ?: current.isDarkChartDetected,
                analysis = result,
                activeTrade = journalStore.getActiveTrade(),
                journalEntries = journalStore.getEntries(),
                journalSummary = journalStore.getSummary(),
                userTrendLines = lines,
                savedBiases = biases,
                dashboardRows = rows,
                statusNote = null
            )
        }
    }

    fun refreshDashboardAges(nowMs: Long = System.currentTimeMillis()) {
        _state.update { current ->
            current.copy(dashboardRows = biasStore.dashboardRows(current.analysis.symbol, nowMs))
        }
    }

    fun clearDrawingsIfUnanchorable(reason: String) {
        _state.update { current ->
            current.copy(
                isReReadingChart = false,
                drawLineMode = DrawLineMode.OFF,
                pendingLinePoint = null,
                analysis = ChartAnalysisResult(
                    status = AnalysisStatus.CANNOT_READ,
                    message = reason,
                    symbol = current.analysis.symbol,
                    timeframe = current.analysis.timeframe,
                    signal = null,
                    analyzedAtMs = System.currentTimeMillis()
                ),
                userTrendLines = emptyList(),
                statusNote = null
            )
        }
    }

    fun setError(message: String) {
        _state.update { it.copy(status = MonitorStatus.ERROR, errorMessage = message) }
    }

    fun clearError() {
        _state.update {
            val nextStatus = if (it.status == MonitorStatus.ERROR) MonitorStatus.IDLE else it.status
            it.copy(status = nextStatus, errorMessage = null)
        }
    }

    fun resetSession(keepError: Boolean = false) {
        _state.update { current ->
            OverlayTelemetry(
                status = if (keepError && current.errorMessage != null) MonitorStatus.ERROR else MonitorStatus.IDLE,
                isOverlayVisible = true,
                overlayAlpha = current.overlayAlpha,
                settings = current.settings,
                activeTrade = journalStore.getActiveTrade(),
                journalEntries = journalStore.getEntries(),
                journalSummary = journalStore.getSummary(),
                savedBiases = current.savedBiases,
                dashboardRows = biasStore.dashboardRows(current.analysis.symbol),
                errorMessage = if (keepError) current.errorMessage else null
            )
        }
    }
}
