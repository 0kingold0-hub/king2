package com.example.state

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

    fun update(transform: (OverlayTelemetry) -> OverlayTelemetry) {
        _state.update(transform)
    }

    fun setAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(AppConstants.MIN_OVERLAY_ALPHA, AppConstants.MAX_OVERLAY_ALPHA)
        _state.update { it.copy(overlayAlpha = clamped) }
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
                errorMessage = if (keepError) current.errorMessage else null
            )
        }
    }
}
