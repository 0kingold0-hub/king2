package com.example.state

import com.example.analysis.ChartAnalysisResult
import com.example.analysis.TimeframeBias
import com.example.analysis.TimeframeBiasStore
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

data class OverlayTelemetry(
    val status: MonitorStatus = MonitorStatus.IDLE,
    val isOverlayVisible: Boolean = true,
    val overlayAlpha: Float = AppConstants.DEFAULT_OVERLAY_ALPHA,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val frameCount: Long = 0L,
    val changeCount: Long = 0L,
    val resizeCount: Int = 0,
    val avgLuma: Double = 0.0,
    val isBlackFrame: Boolean = false,
    val consecutiveBlackFrames: Int = 0,
    val isChartMoving: Boolean = false,
    val analysis: ChartAnalysisResult = ChartAnalysisResult(),
    val savedBiases: List<TimeframeBias> = emptyList(),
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

    fun update(transform: (OverlayTelemetry) -> OverlayTelemetry) {
        _state.update(transform)
    }

    fun setAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(AppConstants.MIN_OVERLAY_ALPHA, AppConstants.MAX_OVERLAY_ALPHA)
        _state.update { it.copy(overlayAlpha = clamped) }
    }

    fun clearDrawings(reason: String = "Chart changing — stabilizing…") {
        _state.update { current ->
            current.copy(
                isChartMoving = true,
                analysis = ChartAnalysisResult(
                    signal = current.analysis.signal.copy(reason = reason)
                )
            )
        }
    }

    private var failedReads = 0

    fun publishAnalysis(result: ChartAnalysisResult) {
        val ok = result.status == com.example.analysis.AnalysisStatus.ANALYZED
        failedReads = if (ok) 0 else failedReads + 1
        // Keep the last good drawing through up to two failed reads.
        if (!ok && failedReads <= 2 &&
            _state.value.analysis.status == com.example.analysis.AnalysisStatus.ANALYZED
        ) return
        if (result.status == com.example.analysis.AnalysisStatus.ANALYZED) {
            val structLabel = result.latestChoch?.type?.name
                ?: result.latestBos?.type?.name
                ?: result.trendBias.name
            biasStore.record(
                symbol = result.symbol,
                timeframe = result.timeframe,
                bias = result.trendBias,
                lastStructure = structLabel,
                nowMs = result.analyzedAtMs
            )
        }
        val biases = biasStore.allForSymbol(result.symbol)
        _state.update { current ->
            current.copy(
                isChartMoving = false,
                analysis = result,
                savedBiases = biases
            )
        }
    }

    fun setError(message: String) {
        _state.update {
            it.copy(
                status = MonitorStatus.ERROR,
                errorMessage = message
            )
        }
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
                savedBiases = current.savedBiases,
                errorMessage = if (keepError) current.errorMessage else null
            )
        }
    }
}
