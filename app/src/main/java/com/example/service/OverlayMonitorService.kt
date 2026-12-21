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
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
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
import com.example.analysis.AnalysisStatus
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.SmcAnalyzer
import com.example.analysis.TradeSignal
import com.example.overlay.ControlBubbleOverlay
import com.example.overlay.DrawingOverlayView
import com.example.reading.CandlePixelReader
import com.example.reading.ChartRegionDetector
import com.example.reading.PriceAxisOcrReader
import com.example.reading.PriceLinearFitter
import com.example.state.AppConstants
import com.example.state.MonitorStatus
import com.example.state.OverlayStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service (foregroundServiceType="mediaProjection") managing:
 * 1. Strict MediaProjection lifecycle (startForeground -> getMediaProjection -> registerCallback -> single VirtualDisplay).
 * 2. onCapturedContentResize handling without recreating VirtualDisplay.
 * 3. Change/stability gating: clears drawings immediately when chart zooms/scrolls/switches,
 *    waits until chart stabilizes, hides our overlay briefly (~90ms) so we never read our own drawings,
 *    grabs a clean frame, and runs on-device pixel candle reading + ML Kit OCR + deterministic SMC analysis.
 */
class OverlayMonitorService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private val frameAnalyzer = FrameAnalyzer()
    private val ocrReader = PriceAxisOcrReader()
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
    private var controlBubbleOverlay: ControlBubbleOverlay? = null
    private var stateObserverStarted = false
    private var isShuttingDown = false

    private val isAnalysisInFlight = AtomicBoolean(false)
    private var stableStreak = 0
    private var needsAnalysis = true
    private var lastAnalysisTimeMs = 0L
    private var lastSymbolTfKey: String? = null

    private val mediaProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (!isShuttingDown) shutdownService(keepError = false)
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            handleCapturedContentResize(width, height)
        }
    }

    private val framePollRunnable = object : Runnable {
        override fun run() {
            val currentState = OverlayStateHolder.state.value
            if (!isShuttingDown && currentState.status == MonitorStatus.RUNNING) {
                pollMotionAndScheduleAnalysis()
            }
            if (!isShuttingDown) {
                captureHandler?.postDelayed(this, POLL_INTERVAL_MS)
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
                OverlayStateHolder.setAlpha(alpha)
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

        if (mediaProjection != null && virtualDisplayCreated) return

        isShuttingDown = false
        stableStreak = 0
        needsAnalysis = true
        lastAnalysisTimeMs = 0L
        lastSymbolTfKey = null
        frameAnalyzer.reset()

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
                isChartMoving = false,
                analysis = ChartAnalysisResult(),
                errorMessage = null
            )
        }

        val projection = try {
            mediaProjectionManager.getMediaProjection(resultCode, resultData)
        } catch (_: Exception) {
            null
        }
        if (projection == null) {
            OverlayStateHolder.setError(getString(R.string.error_service_start))
            shutdownService(keepError = true)
            return
        }

        mediaProjection = projection
        projection.registerCallback(mediaProjectionCallback, mainHandler)

        val (initialWidth, initialHeight, densityDpi) = getInitialCaptureSize()
        captureWidth = initialWidth
        captureHeight = initialHeight
        captureDensityDpi = densityDpi

        ensureCaptureThread()
        val reader = ImageReader.newInstance(initialWidth, initialHeight, PixelFormat.RGBA_8888, 2)
        synchronized(captureLock) { imageReader = reader }

        // Create VirtualDisplay ONLY ONCE per MediaProjection session
        virtualDisplay = try {
            projection.createVirtualDisplay(
                "MetaSmcCapture",
                initialWidth,
                initialHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                captureHandler
            )
        } catch (_: Exception) {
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
        captureHandler?.postDelayed(framePollRunnable, POLL_INTERVAL_MS)
    }

    private fun handleCapturedContentResize(width: Int, height: Int) {
        if (isShuttingDown || width <= 0 || height <= 0) return
        if (width == captureWidth && height == captureHeight) return

        // Immediately clear drawings on resize/orientation change
        OverlayStateHolder.clearDrawings("Screen resized — stabilizing…")
        needsAnalysis = true
        stableStreak = 0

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

    private fun pollMotionAndScheduleAnalysis() {
        if (isAnalysisInFlight.get()) return

        val motion = synchronized(captureLock) {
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

        val now = System.currentTimeMillis()
        OverlayStateHolder.update { current ->
            val nextBlack = if (motion.isBlackFrame) current.consecutiveBlackFrames + 1 else 0
            current.copy(
                frameWidth = motion.width,
                frameHeight = motion.height,
                frameCount = current.frameCount + 1L,
                changeCount = if (motion.hasChanged) current.changeCount + 1L else current.changeCount,
                avgLuma = motion.avgLuma,
                isBlackFrame = motion.isBlackFrame,
                consecutiveBlackFrames = nextBlack
            )
        }

        if (motion.isBlackFrame) {
            stableStreak = 0
            return
        }

        if (motion.hasChanged) {
            // Immediately clear drawings on zoom, scroll, or chart change
            stableStreak = 0
            needsAnalysis = true
            OverlayStateHolder.clearDrawings("Chart changing — waiting to stabilize…")
        } else {
            stableStreak++
        }

        val periodicRefreshDue = (now - lastAnalysisTimeMs) >= PERIODIC_REANALYZE_MS
        if (stableStreak >= REQUIRED_STABLE_TICKS && (needsAnalysis || periodicRefreshDue)) {
            if (isAnalysisInFlight.compareAndSet(false, true)) {
                needsAnalysis = false
                captureCleanFrameAndAnalyze()
            }
        }
    }

    /**
     * Briefly hides our overlay windows so the compositor renders a pure MT5 frame with zero
     * self-drawings, grabs that clean frame, immediately restores overlays, then analyzes off-main.
     */
    private fun captureCleanFrameAndAnalyze() {
        mainHandler.post {
            if (isShuttingDown) {
                isAnalysisInFlight.set(false)
                return@post
            }

            // Temporarily hide both our drawing overlay & control bubble so they never enter OCR/pixels
            val prevDrawingVis = drawingOverlayView?.visibility ?: View.GONE
            val prevBubbleVis = controlBubbleOverlay?.rootView?.visibility ?: View.VISIBLE
            drawingOverlayView?.visibility = View.INVISIBLE
            controlBubbleOverlay?.rootView?.visibility = View.INVISIBLE

            // Wait briefly for SurfaceFlinger to push a clean frame without our overlays
            mainHandler.postDelayed({
                val bitmap = captureCurrentBitmap()

                // Restore overlay visibility immediately after grabbing the frame
                if (!isShuttingDown) {
                    drawingOverlayView?.visibility = if (OverlayStateHolder.state.value.isOverlayVisible) {
                        View.VISIBLE
                    } else {
                        View.GONE
                    }
                    controlBubbleOverlay?.rootView?.visibility = prevBubbleVis
                } else {
                    drawingOverlayView?.visibility = prevDrawingVis
                }

                if (bitmap == null || isShuttingDown) {
                    bitmap?.recycle()
                    isAnalysisInFlight.set(false)
                    return@postDelayed
                }

                serviceScope.launch {
                    try {
                        val result = runOnDeviceAnalysis(bitmap)
                        lastAnalysisTimeMs = result.analyzedAtMs

                        val newKey = if (!result.symbol.isNullOrBlank() && !result.timeframe.isNullOrBlank()) {
                            "${result.symbol}_${result.timeframe}"
                        } else {
                            null
                        }
                        if (newKey != null && lastSymbolTfKey != null && newKey != lastSymbolTfKey) {
                            // Timeframe or symbol switched: clear stale drawings first before publishing new
                            OverlayStateHolder.clearDrawings("Switched to ${result.symbol} ${result.timeframe}")
                        }
                        if (newKey != null) lastSymbolTfKey = newKey

                        OverlayStateHolder.publishAnalysis(result)
                    } catch (_: Exception) {
                        OverlayStateHolder.publishAnalysis(
                            ChartAnalysisResult(
                                status = AnalysisStatus.CANNOT_READ,
                                message = SmcAnalyzer.CANNOT_READ_MESSAGE,
                                signal = TradeSignal(reason = SmcAnalyzer.CANNOT_READ_MESSAGE),
                                analyzedAtMs = System.currentTimeMillis()
                            )
                        )
                    } finally {
                        bitmap.recycle()
                        isAnalysisInFlight.set(false)
                    }
                }
            }, OVERLAY_HIDE_SETTLE_MS)
        }
    }

    private fun captureCurrentBitmap(): Bitmap? = synchronized(captureLock) {
        val reader = imageReader ?: return null
        val image: Image = try {
            reader.acquireLatestImage()
        } catch (_: IllegalStateException) {
            null
        } ?: return null

        return try {
            val plane = image.planes.firstOrNull() ?: return null
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val width = image.width
            val height = image.height
            val rowPadding = rowStride - pixelStride * width
            val paddedWidth = width + if (pixelStride > 0) rowPadding / pixelStride else 0
            val paddedBitmap = Bitmap.createBitmap(
                paddedWidth.coerceAtLeast(width),
                height,
                Bitmap.Config.ARGB_8888
            )
            buffer.rewind()
            paddedBitmap.copyPixelsFromBuffer(buffer)
            if (paddedBitmap.width == width) {
                paddedBitmap
            } else {
                val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, width, height)
                paddedBitmap.recycle()
                cropped
            }
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private suspend fun runOnDeviceAnalysis(bitmap: Bitmap): ChartAnalysisResult {
        val now = System.currentTimeMillis()
        val width = bitmap.width
        val height = bitmap.height

        val (region, rawCandles) = withContext(Dispatchers.Default) {
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val detectedRegion = ChartRegionDetector.detect(pixels, width, height)
                ?: return@withContext (null to emptyList())
            val candles = CandlePixelReader.readClosedCandles(
                pixels = pixels,
                width = width,
                height = height,
                region = detectedRegion,
                excludeFormingCandle = true
            )
            detectedRegion to candles
        }

        if (region == null) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = SmcAnalyzer.CANNOT_READ_MESSAGE,
                signal = TradeSignal(reason = SmcAnalyzer.CANNOT_READ_MESSAGE),
                analyzedAtMs = now
            )
        }

        // Run free offline ML Kit OCR on price axis + top-left symbol/timeframe crop
        val ocr = ocrReader.readAxisAndHeader(bitmap, region)

        return withContext(Dispatchers.Default) {
            val fit = PriceLinearFitter.fit(ocr.priceSamples)
            SmcAnalyzer.analyzeFromPixels(
                rawCandles = rawCandles,
                priceFit = fit,
                chartRegion = region,
                symbol = ocr.symbol,
                timeframe = ocr.timeframe,
                nowMs = now
            )
        }
    }

    private fun attachOverlayWindows() {
        if (!Settings.canDrawOverlays(this)) return

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Full-screen non-touchable clean SMC drawing layer (alpha 0.8 default)
        if (drawingOverlayView == null) {
            val view = DrawingOverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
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

        // 2. Single small collapsible draggable bubble — bottom-left safe spot above time axis
        if (controlBubbleOverlay == null) {
            val dm = resources.displayMetrics
            val bubbleParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (10 * dm.density).toInt()
                y = (dm.heightPixels * 0.74f).toInt()
            }

            val bubble = ControlBubbleOverlay(
                context = this,
                windowManager = windowManager,
                layoutParams = bubbleParams,
                onToggleVisibility = ::toggleOverlayVisibility,
                onTogglePause = ::togglePause,
                onStop = { shutdownService(keepError = false) }
            )
            try {
                windowManager.addView(bubble.rootView, bubbleParams)
                controlBubbleOverlay = bubble
            } catch (_: Exception) {
                // Keep service running if bubble couldn't attach
            }
        }
    }

    private fun startObservingState() {
        if (stateObserverStarted) return
        stateObserverStarted = true
        serviceScope.launch {
            OverlayStateHolder.state.collectLatest { telemetry ->
                drawingOverlayView?.let { view ->
                    if (!isAnalysisInFlight.get()) {
                        view.visibility = if (telemetry.isOverlayVisible) View.VISIBLE else View.GONE
                    }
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
                controlBubbleOverlay?.updateState(telemetry)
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
        if (!nextPaused) needsAnalysis = true
        updateNotification(isPaused = nextPaused)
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
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, OverlayMonitorService::class.java).apply {
            action = AppConstants.ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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
            } catch (_: Exception) { }
        }
        drawingOverlayView = null
        drawingLayoutParams = null

        controlBubbleOverlay?.let { bubble ->
            try {
                if (bubble.rootView.isAttachedToWindow) windowManager.removeView(bubble.rootView)
            } catch (_: Exception) { }
        }
        controlBubbleOverlay = null
    }

    private fun shutdownService(keepError: Boolean) {
        if (isShuttingDown) return
        isShuttingDown = true

        captureHandler?.removeCallbacks(framePollRunnable)
        removeOverlays()

        try { virtualDisplay?.release() } catch (_: Exception) { }
        virtualDisplay = null
        virtualDisplayCreated = false

        synchronized(captureLock) {
            try { imageReader?.close() } catch (_: Exception) { }
            imageReader = null
        }

        val projection = mediaProjection
        mediaProjection = null
        try {
            projection?.unregisterCallback(mediaProjectionCallback)
            projection?.stop()
        } catch (_: Exception) { }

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
        ocrReader.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val POLL_INTERVAL_MS = 550L
        private const val OVERLAY_HIDE_SETTLE_MS = 90L
        private const val REQUIRED_STABLE_TICKS = 2
        private const val PERIODIC_REANALYZE_MS = 8000L
    }
}
