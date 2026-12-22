package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.example.R
import com.example.service.OverlayMonitorService
import com.example.state.AppConstants
import com.example.state.OverlayStateHolder
import com.example.state.OverlayTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DeviceChecks(
    val hasOverlayPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isMt5Installed: Boolean = false,
    val transientMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val telemetry: StateFlow<OverlayTelemetry> = OverlayStateHolder.state

    private val _checks = MutableStateFlow(DeviceChecks())
    val checks: StateFlow<DeviceChecks> = _checks.asStateFlow()

    init {
        OverlayStateHolder.initPersistence(application)
        refreshChecks()
    }

    fun refreshChecks() {
        val ctx = getApplication<Application>()
        val overlayGranted = Settings.canDrawOverlays(ctx)
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val mt5Installed = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.packageManager.getPackageInfo(
                    AppConstants.MT5_PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getPackageInfo(AppConstants.MT5_PACKAGE_NAME, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

        _checks.update {
            it.copy(
                hasOverlayPermission = overlayGranted,
                hasNotificationPermission = notifGranted,
                isMt5Installed = mt5Installed
            )
        }
    }

    fun startMonitoring(resultCode: Int, data: Intent) {
        val ctx = getApplication<Application>()
        OverlayStateHolder.clearError()
        val intent = Intent(ctx, OverlayMonitorService::class.java).apply {
            action = AppConstants.ACTION_START
            putExtra(AppConstants.EXTRA_RESULT_CODE, resultCode)
            putExtra(AppConstants.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun stopMonitoring() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, OverlayMonitorService::class.java).apply {
            action = AppConstants.ACTION_STOP
        }
        ctx.startService(intent)
    }

    fun toggleVisibility() {
        val ctx = getApplication<Application>()
        if (telemetry.value.isServiceActive) {
            ctx.startService(Intent(ctx, OverlayMonitorService::class.java).apply {
                action = AppConstants.ACTION_TOGGLE_VISIBILITY
            })
        }
    }

    fun togglePause() {
        val ctx = getApplication<Application>()
        if (telemetry.value.isServiceActive) {
            ctx.startService(Intent(ctx, OverlayMonitorService::class.java).apply {
                action = AppConstants.ACTION_TOGGLE_PAUSE
            })
        }
    }

    fun setOverlayAlpha(alpha: Float) {
        OverlayStateHolder.setAlpha(alpha)
        val ctx = getApplication<Application>()
        if (telemetry.value.isServiceActive) {
            ctx.startService(Intent(ctx, OverlayMonitorService::class.java).apply {
                action = AppConstants.ACTION_SET_ALPHA
                putExtra(AppConstants.EXTRA_ALPHA, alpha)
            })
        }
    }

    fun openMetaTrader5() {
        val ctx = getApplication<Application>()
        val launchIntent = ctx.packageManager.getLaunchIntentForPackage(AppConstants.MT5_PACKAGE_NAME)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(launchIntent)
            clearMessage()
        } else {
            showMessage(ctx.getString(R.string.error_mt5_not_installed))
        }
    }

    fun showMessage(message: String) {
        _checks.update { it.copy(transientMessage = message) }
    }

    fun clearMessage() {
        _checks.update { it.copy(transientMessage = null) }
        OverlayStateHolder.clearError()
    }

    fun toggleSmc() = OverlayStateHolder.toggleSmc()
    fun toggleIct() = OverlayStateHolder.toggleIct()
    fun toggleSr() = OverlayStateHolder.toggleSr()
    fun toggleAlerts() = OverlayStateHolder.toggleAlerts()
    fun setSignalMode(mode: com.example.analysis.SignalMode) = OverlayStateHolder.setSignalMode(mode)
    fun closeActiveTrade() = OverlayStateHolder.closeActiveTradeManually()
    fun clearJournal() = OverlayStateHolder.clearJournal()
}
