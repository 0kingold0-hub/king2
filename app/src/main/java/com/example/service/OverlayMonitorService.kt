package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.example.MainActivity
import com.example.R
import com.example.overlay.ControlPanelOverlay
import com.example.overlay.DrawingOverlayView
import com.example.state.AppConstants
import com.example.state.MonitorStatus
import com.example.state.OverlayStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service (foregroundServiceType="mediaProjection") managing:
 * 1. MediaProjection lifecycle (startForeground -> getMediaProjection -> registerCallback -> createVirtualDisplay once).
 * 2. onCapturedContentResize handling (recreates ImageReader, calls virtualDisplay.resize & setSurface).
 * 3. 1-FPS frame sampling via ImageReader on a background HandlerThread.
 * 4. Full-screen non-touchable DrawingOverlayView (alpha 0.8f default) + small separate touchable ControlPanelOverlay.
 */
class OverlayMonitorService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private val frameAnalyzer = FrameAnalyzer()
    private val captureLock = Any()

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private var captureDensityDpi: Int = 0
    private var virtualDisplayCreated: Boolean = false

    private var drawingOverlayView: DrawingOverlayView? = null
    private var drawingLayoutParams: WindowManager.LayoutParams? = null
    private var controlPanelOverlay: ControlPanelOverlay? = null
    private var stateObserverStarted = false
    private var isShuttingDown = false

    private val mediaProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (!isShuttingDown) {
                shutdownService(keepError = false)
            }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            handleCapturedContentResize(width, height)
        }
    }

    private val framePollRunnable = object : Runnable {
        override fun run() {
            val currentState = OverlayStateHolder.state.value
            if (!isShuttingDown && currentState.status == MonitorStatus.RUNNING) {
                readLatestFrame()
            }
            if (!isShuttingDown) {
                captureHandler?.postDelayed(this, AppConstants.FRAME_INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AppConstants.ACTION_START -> handleStartIntent(intent)
            AppConstants.ACTION_STOP -> shutdownService(keepError = false)
            AppConstants.ACTION_TOGGLE_VISIBILITY -> toggleOverlayVisibility()
            AppConstants.ACTION_TOGGLE_PAUSE -> togglePause()
            AppConstants.ACTION_SET_ALPHA -> {
                val alpha = intent.getFloatExtra(AppConstants.EXTRA_ALPHA, AppConstants.DEFAULT_OVERLAY_ALPHA)
                applyOverlayAlpha(alpha)
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStartIntent(intent: Intent) {
        val resultCode = intent.getIntExtra(AppConstants.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = IntentCompat.getParcelableExtra(
            intent,
            AppConstants.EXTRA_RESULT_DATA,
            Intent::class.java
        )

        // MUST call startForeground with mediaProjection type BEFORE getMediaProjection (Android 14+ requirement)
        startForegroundCompat(isPaused = false)

        if (!Settings.canDrawOverlays(this)) {
            OverlayStateHolder.setError(getString(R.string.error_overlay_permission_required))
            shutdownService(keepError = true)
            return
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            OverlayStateHolder.setError(getString(R.string.error_capture_cancelled))
            shutdownService(keepError = true)
            return
        }

        // Prevent duplicate virtual displays if user taps Start while active
        if (mediaProjection != null && virtualDisplayCreated) {
            return
        }

        isShuttingDown = false
        OverlayStateHolder.update {
            it.copy(
                status = MonitorStatus.STARTING,
                isOverlayVisible = true,
                frameCount = 0L,
                changeCount = 0L,
                resizeCount = 0,
                avgLuma = 0.0,
                isBlackFrame = false,
                consecutiveBlackFrames = 0,
                errorMessage = null
            )
        }
        frameAnalyzer.reset()

        val projection = try {
            mediaProjectionManager.getMediaProjection(resultCode, resultData)
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

        if (projection == null) {
            OverlayStateHolder.setError(getString(R.string.error_service_start))
            shutdownService(keepError = true)
            return
        }

        mediaProjection = projection
        // Register callback BEFORE calling createVirtualDisplay (strict API 34+ requirement)
        projection.registerCallback(mediaProjectionCallback, mainHandler)

        val (initialWidth, initialHeight, densityDpi) = getInitialCaptureSize()
        captureWidth = initialWidth
        captureHeight = initialHeight
        captureDensityDpi = densityDpi

        ensureCaptureThread()
        val reader = ImageReader.newInstance(
            initialWidth,
            initialHeight,
            PixelFormat.RGBA_8888,
            2
        )
        synchronized(captureLock) {
            imageReader = reader
        }

        // Create VirtualDisplay ONLY ONCE per MediaProjection session
        virtualDisplay = try {
            projection.createVirtualDisplay(
                "MetaSmcTestCapture",
                initialWidth,
                initialHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                captureHandler
            )
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

        if (virtualDisplay == null) {
            OverlayStateHolder.setError(getString(R.string.error_service_start))
            shutdownService(keepError = true)
            return
        }

        virtualDisplayCreated = true

        attachOverlayWindows()
        startObservingState()

        OverlayStateHolder.update {
            it.copy(
                status = MonitorStatus.RUNNING,
                frameWidth = initialWidth,
                frameHeight = initialHeight,
                errorMessage = null
            )
        }

        captureHandler?.removeCallbacks(framePollRunnable)
        captureHandler?.postDelayed(framePollRunnable, AppConstants.FRAME_INTERVAL_MS)
    }

    private fun handleCapturedContentResize(width: Int, height: Int) {
        if (isShuttingDown || width <= 0 || height <= 0) return
        if (width == captureWidth && height == captureHeight) return

        captureHandler?.post {
            if (isShuttingDown) return@post
            val display = virtualDisplay ?: return@post
            val densityDpi = captureDensityDpi.takeIf { it > 0 } ?: resources.displayMetrics.densityDpi

            val newReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            val oldReader: ImageReader?
            synchronized(captureLock) {
                oldReader = imageReader
                imageReader = newReader
                captureWidth = width
                captureHeight = height
            }

            try {
                // Resize the EXISTING VirtualDisplay and swap its surface; never call createVirtualDisplay again
                display.resize(width, height, densityDpi)
                display.setSurface(newReader.surface)
            } catch (_: IllegalStateException) {
                newReader.close()
                return@post
            }

            try {
                oldReader?.close()
            } catch (_: IllegalStateException) {
                // Already closed
            }

            OverlayStateHolder.update {
                it.copy(
                    frameWidth = width,
                    frameHeight = height,
                    resizeCount = it.resizeCount + 1
                )
            }
        }
    }

    private fun readLatestFrame() {
        val result = synchronized(captureLock) {
            val reader = imageReader ?: return
            val image = try {
                reader.acquireLatestImage()
            } catch (_: IllegalStateException) {
                null
            } ?: return

            try {
                frameAnalyzer.analyze(image)
            } finally {
                image.close()
            }
        }

        OverlayStateHolder.update { current ->
            val nextConsecutiveBlack = if (result.isBlackFrame) current.consecutiveBlackFrames + 1 else 0
            current.copy(
                frameWidth = result.width,
                frameHeight = result.height,
                frameCount = current.frameCount + 1L,
                changeCount = if (result.hasChanged) current.changeCount + 1L else current.changeCount,
                avgLuma = result.avgLuma,
                isBlackFrame = result.isBlackFrame,
                consecutiveBlackFrames = nextConsecutiveBlack
            )
        }
    }

    private fun attachOverlayWindows() {
        if (!Settings.canDrawOverlays(this)) return

        val overlayWindowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Full-screen non-touchable drawing layer (alpha 0.8 default so MT5 stays visible and touchable)
        if (drawingOverlayView == null) {
            val view = DrawingOverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                alpha = OverlayStateHolder.state.value.overlayAlpha
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try {
                windowManager.addView(view, params)
                drawingOverlayView = view
                drawingLayoutParams = params
            } catch (_: Exception) {
                OverlayStateHolder.setError(getString(R.string.error_overlay_permission_required))
            }
        }

        // 2. Small separate touchable & draggable control panel
        if (controlPanelOverlay == null) {
            val panelWidthPx = (232 * resources.displayMetrics.density).toInt()
            val panelParams = WindowManager.LayoutParams(
                panelWidthPx,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (16 * resources.displayMetrics.density).toInt()
                y = (130 * resources.displayMetrics.density).toInt()
            }

            val panel = ControlPanelOverlay(
                context = this,
                windowManager = windowManager,
                layoutParams = panelParams,
                onToggleVisibility = ::toggleOverlayVisibility,
                onTogglePause = ::togglePause,
                onAlphaChanged = ::applyOverlayAlpha,
                onStop = { shutdownService(keepError = false) }
            )
            try {
                windowManager.addView(panel.rootView, panelParams)
                controlPanelOverlay = panel
            } catch (_: Exception) {
                // Keep service running if panel couldn't attach
            }
        }
    }

    private fun startObservingState() {
        if (stateObserverStarted) return
        stateObserverStarted = true
        serviceScope.launch {
            OverlayStateHolder.state.collectLatest { telemetry ->
                drawingOverlayView?.let { view ->
                    view.visibility = if (telemetry.isOverlayVisible) View.VISIBLE else View.GONE
                    view.updateTelemetry(telemetry)
                    drawingLayoutParams?.let { params ->
                        if (params.alpha != telemetry.overlayAlpha && view.isAttachedToWindow) {
                            params.alpha = telemetry.overlayAlpha
                            try {
                                windowManager.updateViewLayout(view, params)
                            } catch (_: IllegalArgumentException) {
                                // Ignored
                            }
                        }
                    }
                }
                controlPanelOverlay?.updateState(telemetry)
            }
        }
    }

    private fun toggleOverlayVisibility() {
        OverlayStateHolder.update { it.copy(isOverlayVisible = !it.isOverlayVisible) }
    }

    private fun togglePause() {
        val current = OverlayStateHolder.state.value
        val nextPaused = current.status != MonitorStatus.PAUSED
        OverlayStateHolder.update {
            it.copy(status = if (nextPaused) MonitorStatus.PAUSED else MonitorStatus.RUNNING)
        }
        updateNotification(isPaused = nextPaused)
    }

    private fun applyOverlayAlpha(alpha: Float) {
        OverlayStateHolder.setAlpha(alpha)
    }

    private fun ensureCaptureThread() {
        if (captureThread == null) {
            val thread = HandlerThread("SmcFrameCapture").apply { start() }
            captureThread = thread
            captureHandler = Handler(thread.looper)
        }
    }

    private fun getInitialCaptureSize(): Triple<Int, Int, Int> {
        val densityDpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), metrics.densityDpi)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                AppConstants.NOTIFICATION_CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(isPaused: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, OverlayMonitorService::class.java).apply {
            action = AppConstants.ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val textRes = if (isPaused) R.string.notif_text_paused else R.string.notif_text_running

        return NotificationCompat.Builder(this, AppConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_overlay)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(textRes))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.btn_stop_monitoring), stopPending)
            .build()
    }

    private fun startForegroundCompat(isPaused: Boolean) {
        val notification = buildNotification(isPaused)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, AppConstants.NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateNotification(isPaused: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(AppConstants.NOTIFICATION_ID, buildNotification(isPaused))
    }

    private fun removeOverlays() {
        drawingOverlayView?.let { view ->
            try {
                if (view.isAttachedToWindow) windowManager.removeView(view)
            } catch (_: Exception) {
                // Ignore detach races
            }
        }
        drawingOverlayView = null
        drawingLayoutParams = null

        controlPanelOverlay?.let { panel ->
            try {
                if (panel.rootView.isAttachedToWindow) windowManager.removeView(panel.rootView)
            } catch (_: Exception) {
                // Ignore detach races
            }
        }
        controlPanelOverlay = null
    }

    private fun shutdownService(keepError: Boolean) {
        if (isShuttingDown) return
        isShuttingDown = true

        captureHandler?.removeCallbacks(framePollRunnable)
        removeOverlays()

        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
            // Ignored
        }
        virtualDisplay = null
        virtualDisplayCreated = false

        synchronized(captureLock) {
            try {
                imageReader?.close()
            } catch (_: Exception) {
                // Ignored
            }
            imageReader = null
        }

        val projection = mediaProjection
        mediaProjection = null
        try {
            projection?.unregisterCallback(mediaProjectionCallback)
            projection?.stop()
        } catch (_: Exception) {
            // Ignored
        }

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        frameAnalyzer.reset()
        OverlayStateHolder.resetSession(keepError = keepError)

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shutdownService(keepError = OverlayStateHolder.state.value.errorMessage != null)
        serviceScope.cancel()
        super.onDestroy()
    }
}
