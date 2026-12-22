package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.theme.MetaSmcTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.startMonitoring(result.resultCode, data)
        } else {
            viewModel.showMessage(getString(R.string.error_capture_cancelled))
        }
    }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshChecks()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshChecks()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            MetaSmcTheme {
                val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
                val checks by viewModel.checks.collectAsStateWithLifecycle()

                MainScreen(
                    telemetry = telemetry,
                    checks = checks,
                    onRequestOverlayPermission = ::openOverlayPermissionSettings,
                    onRequestNotificationPermission = ::requestNotificationPermission,
                    onStartMonitoring = ::requestMediaProjectionAndStart,
                    onOpenMt5 = viewModel::openMetaTrader5,
                    onStopMonitoring = viewModel::stopMonitoring,
                    onToggleVisibility = viewModel::toggleVisibility,
                    onTogglePause = viewModel::togglePause,
                    onAlphaChanged = viewModel::setOverlayAlpha,
                    onDismissBanner = viewModel::clearMessage,
                    onToggleSmc = viewModel::toggleSmc,
                    onToggleIct = viewModel::toggleIct,
                    onToggleSr = viewModel::toggleSr,
                    onToggleAlerts = viewModel::toggleAlerts,
                    onSelectMode = viewModel::setSignalMode,
                    onCloseActiveTrade = viewModel::closeActiveTrade,
                    onClearJournal = viewModel::clearJournal
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshChecks()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlaySettingsLauncher.launch(intent)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestMediaProjectionAndStart() {
        viewModel.refreshChecks()
        if (!Settings.canDrawOverlays(this)) {
            viewModel.showMessage(getString(R.string.error_overlay_permission_required))
            openOverlayPermissionSettings()
            return
        }
        viewModel.clearMessage()
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
        } else {
            manager.createScreenCaptureIntent()
        }
        mediaProjectionLauncher.launch(captureIntent)
    }
}
