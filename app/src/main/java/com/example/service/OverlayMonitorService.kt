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
import android.os.SystemClock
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
import com.example.analysis.Candle
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.DrawLineMode
import com.example.analysis.SignalDirection
import com.example.analysis.SmcAnalyzer
import com.example.analysis.StrategySettings
import com.example.analysis.TradeEventType
import com.example.overlay.ControlBubbleOverlay
import com.example.overlay.DrawingOverlayView
import com.example.reading.CandlePixelReader
import com.example.reading.ChartChangeDetector
import com.example.reading.ChartChangeType
import com.example.reading.ChartRegionDetector
import com.example.reading.MaskRect
import com.example.reading.OverlayPixelMasker
import com.example.reading.PriceAxisOcrReader
import com.example.reading.PriceLinearFitter
import com.example.state.AppConstants
import com.example.state.CaptureMode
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
 * High-speed MediaProjection overlay service:
 * - NEVER hides or flickers the overlay or bubble to capture frames.
 * - Detects single-app MT5 capture vs whole-screen capture; when whole-screen is captured
 *   (or on Android < 14), masks our own bubble & overlay pixels out of the working buffer.
 * - Polls at 80ms off the main thread; price ticks, countdown, notifications, and popups
 *   NEVER clear drawings.
 * - On pan/zoom/symbol/timeframe switch: clears old drawings AT ONCE and redraws within 1s.
 */
class OverlayMonitorService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private val changeDetector = ChartChangeDetector()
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
    private var currentOverlayTouchable = false

    private val isAnalysisInFlight = AtomicBoolean(false)
    private var hasCompletedInitialAnalysis = false
    private var pendingRereadDeadlineMs = 0L
    private var pendingNeedsHeaderOcr = true
    private var lastAgeRefreshMs = 0L
    private var lastObservedSettings = StrategySettings()
    private var cachedSymbol: String? = null
    private var cachedTimeframe: String? = null
    private var consecutiveMissingRegions = 0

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
            if (!isShuttingDown && currentState.status == MonitorStatus.RUNNING &&
                currentState.drawLineMode == DrawLineMode.OFF
            ) {
                if (currentState.settings != lastObservedSettings) {
                    lastObservedSettings = currentState.settings
                    // Re-analyze immediately when user toggles SMC/ICT/S&R or SCALP/NORMAL!
                    pendingNeedsHeaderOcr = false
                    pendingRereadDeadlineMs = SystemClock.elapsedRealtime()
                }
                checkChartChangeAndAnalyzeIfNeeded()
            }
            if (!isShuttingDown) {
                captureHandler?.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        OverlayStateHolder.initPersistence(this)
        lastObservedSettings = OverlayStateHolder.state.value.settings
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
        val resultData = IntentCompat.getParcelableExtra(intent, AppConstants.EXTRA_RESULT_DATA, Intent::class.java)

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
        hasCompletedInitialAnalysis = false
        pendingRereadDeadlineMs = 0L
        pendingNeedsHeaderOcr = true
        lastAgeRefreshMs = 0L
        cachedSymbol = null
        cachedTimeframe = null
        consecutiveMissingRegions = 0
        changeDetector.reset()

        OverlayStateHolder.update {
            it.copy(
                status = MonitorStatus.STARTING,
                isOverlayVisible = true,
                captureMode = CaptureMode.UNKNOWN,
                isDarkChartDetected = null,
                frameCount = 0L,
                changeCount = 0L,
                resizeCount = 0,
                isBlackFrame = false,
                consecutiveBlackFrames = 0,
                isReReadingChart = false,
                drawLineMode = DrawLineMode.OFF,
                pendingLinePoint = null,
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
        captureHandler?.postDelayed(framePollRunnable, INITIAL_DELAY_MS)
    }

    private fun handleCapturedContentResize(width: Int, height: Int) {
        if (isShuttingDown || width <= 0 || height <= 0) return
        if (width == captureWidth && height == captureHeight) return

        changeDetector.reset()
        hasCompletedInitialAnalysis = false
        pendingNeedsHeaderOcr = true
        pendingRereadDeadlineMs = SystemClock.elapsedRealtime() + STABILITY_DEBOUNCE_MS
        OverlayStateHolder.clearDrawingsForPendingReread("Screen resized — stabilizing…")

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
            try { oldReader?.close() } catch (_: IllegalStateException) { }

            OverlayStateHolder.update {
                it.copy(frameWidth = width, frameHeight = height, resizeCount = it.resizeCount + 1)
            }
        }
    }

    private fun checkChartChangeAndAnalyzeIfNeeded() {
        if (isAnalysisInFlight.get()) return

        val checkBmp = captureCurrentBitmap() ?: return
        val w = checkBmp.width
        val h = checkBmp.height
        val isBlack: Boolean
        val changeType: ChartChangeType
        val bubbleRect = controlBubbleOverlay?.getScreenBoundsRect()
        val bubbleBg = controlBubbleOverlay?.bubbleBgRgb ?: 0x111720
        val bubbleBorder = controlBubbleOverlay?.bubbleBorderRgb ?: 0xE5B84B
        val drawnRects = drawingOverlayView?.lastDrawnMaskRects ?: emptyList()

        try {
            val pixels = IntArray(w * h)
            checkBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            isBlack = isBlackBitmap(pixels, w, h)
            if (isBlack) {
                changeType = ChartChangeType.NONE
            } else {
                val bg = OverlayPixelMasker.sampleChartBackground(pixels, w, h)
                val fillArgb = bg?.argb ?: 0xFFFFFFFF.toInt()
                if (bg != null) {
                    OverlayStateHolder.setDarkChartDetected(bg.isDarkChart)
                }

                // Detect whether MediaProjection is capturing only MT5 (single-app) or whole screen.
                val overlayInFrame = if (bubbleRect != null) {
                    OverlayPixelMasker.isOverlayBubbleVisibleInFrame(
                        pixels = pixels,
                        width = w,
                        height = h,
                        bubbleRect = bubbleRect,
                        expectedBgRgb = bubbleBg,
                        expectedBorderRgb = bubbleBorder
                    )
                } else {
                    false
                }
                val detectedMode = when {
                    overlayInFrame -> CaptureMode.WHOLE_SCREEN_MASKED
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> CaptureMode.WHOLE_SCREEN_MASKED
                    bubbleRect != null -> CaptureMode.SINGLE_APP
                    else -> OverlayStateHolder.state.value.captureMode
                }
                OverlayStateHolder.setCaptureMode(detectedMode)

                // Mask our own bubble + label pills in the working buffer so we NEVER read our own UI
                // and NEVER need to hide the overlay!
                if (detectedMode == CaptureMode.WHOLE_SCREEN_MASKED) {
                    if (bubbleRect != null) {
                        OverlayPixelMasker.maskRect(pixels, w, h, bubbleRect, fillArgb, paddingPx = 4)
                    }
                    if (drawnRects.isNotEmpty()) {
                        OverlayPixelMasker.maskRects(pixels, w, h, drawnRects, fillArgb, paddingPx = 2)
                    }
                }

                val region = ChartRegionDetector.detect(pixels, w, h)
                if (region != null) {
                    consecutiveMissingRegions = 0
                    changeType = changeDetector.detectChange(
                        pixels = pixels,
                        width = w,
                        height = h,
                        region = region,
                        closedCandleCountHint = OverlayStateHolder.state.value.analysis.candleCount.takeIf { it > 0 }
                    )
                } else {
                    // Brief notification/popup/app transition: DO NOT clear drawings immediately!
                    consecutiveMissingRegions++
                    changeType = ChartChangeType.NONE
                }
            }
        } finally {
            checkBmp.recycle()
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        OverlayStateHolder.update { current ->
            val nextBlack = if (isBlack) current.consecutiveBlackFrames + 1 else 0
            current.copy(
                frameWidth = w,
                frameHeight = h,
                frameCount = current.frameCount + 1L,
                changeCount = if (changeType != ChartChangeType.NONE) current.changeCount + 1L else current.changeCount,
                isBlackFrame = isBlack,
                consecutiveBlackFrames = nextBlack
            )
        }

        if (isBlack) return

        // Refresh dashboard age text once per second without disturbing drawings
        if (nowWall - lastAgeRefreshMs >= 1000L) {
            lastAgeRefreshMs = nowWall
            OverlayStateHolder.refreshDashboardAges(nowWall)
        }

        when {
            !hasCompletedInitialAnalysis -> {
                pendingNeedsHeaderOcr = true
                if (isAnalysisInFlight.compareAndSet(false, true)) {
                    captureFrameAndAnalyze(readHeader = true, clearedByChartChange = false)
                }
            }
            changeType == ChartChangeType.PAN_ZOOM_OR_SWITCH -> {
                // Remove old drawings AT ONCE and schedule re-read after 220ms stability!
                pendingNeedsHeaderOcr = true
                pendingRereadDeadlineMs = nowElapsed + STABILITY_DEBOUNCE_MS
                if (!OverlayStateHolder.state.value.isReReadingChart) {
                    OverlayStateHolder.clearDrawingsForPendingReread("Chart changed — updating…")
                }
            }
            changeType == ChartChangeType.NEW_CANDLE_CLOSED -> {
                // Keep existing drawings visible while quickly re-reading closed candles!
                if (pendingRereadDeadlineMs == 0L) {
                    pendingNeedsHeaderOcr = false
                    pendingRereadDeadlineMs = nowElapsed + STABILITY_DEBOUNCE_MS
                }
            }
            pendingRereadDeadlineMs > 0L && nowElapsed >= pendingRereadDeadlineMs -> {
                val readHeader = pendingNeedsHeaderOcr || cachedSymbol == null || cachedTimeframe == null
                val wasCleared = OverlayStateHolder.state.value.isReReadingChart
                pendingRereadDeadlineMs = 0L
                if (isAnalysisInFlight.compareAndSet(false, true)) {
                    captureFrameAndAnalyze(readHeader = readHeader, clearedByChartChange = wasCleared)
                }
            }
        }
    }

    /**
     * Grabs the latest frame directly from ImageReader WITHOUT hiding or flickering any overlay.
     * When whole-screen capture is active, masks our own bubble & label pixels off-thread.
     */
    private fun captureFrameAndAnalyze(readHeader: Boolean, clearedByChartChange: Boolean) {
        val startMs = SystemClock.elapsedRealtime()
        val bitmap = captureCurrentBitmap()
        if (bitmap == null || isShuttingDown) {
            bitmap?.recycle()
            isAnalysisInFlight.set(false)
            return
        }

        val bubbleRect = controlBubbleOverlay?.getScreenBoundsRect()
        val drawnRects = drawingOverlayView?.lastDrawnMaskRects ?: emptyList()
        val shouldMask = OverlayStateHolder.state.value.captureMode == CaptureMode.WHOLE_SCREEN_MASKED

        serviceScope.launch {
            try {
                val result = runOnDeviceAnalysis(
                    bitmap = bitmap,
                    readHeader = readHeader,
                    startElapsedMs = startMs,
                    bubbleRect = if (shouldMask) bubbleRect else null,
                    drawnRects = if (shouldMask) drawnRects else emptyList()
                )
                if (result.status == AnalysisStatus.CANNOT_READ &&
                    !clearedByChartChange &&
                    hasCompletedInitialAnalysis &&
                    OverlayStateHolder.state.value.analysis.status == AnalysisStatus.ANALYZED
                ) {
                    // Notification/popup temporarily blocked this frame: keep last valid drawings!
                    OverlayStateHolder.preserveDrawingsOnTransientReadFailure(result.message ?: "View blocked — keeping last drawings")
                } else {
                    hasCompletedInitialAnalysis = result.status == AnalysisStatus.ANALYZED || hasCompletedInitialAnalysis
                    result.symbol?.let { cachedSymbol = it }
                    result.timeframe?.let { cachedTimeframe = it }
                    OverlayStateHolder.publishAnalysis(result)
                }
            } catch (e: Exception) {
                if (!clearedByChartChange && OverlayStateHolder.state.value.analysis.status == AnalysisStatus.ANALYZED) {
                    OverlayStateHolder.preserveDrawingsOnTransientReadFailure("Read error — keeping last drawings")
                } else {
                    val elapsed = SystemClock.elapsedRealtime() - startMs
                    OverlayStateHolder.publishAnalysis(
                        ChartAnalysisResult(
                            status = AnalysisStatus.CANNOT_READ,
                            message = "Analysis error: ${e.javaClass.simpleName}",
                            processingTimeMs = elapsed,
                            signal = null,
                            analyzedAtMs = System.currentTimeMillis()
                        )
                    )
                }
            } finally {
                bitmap.recycle()
                isAnalysisInFlight.set(false)
            }
        }
    }

    private suspend fun runOnDeviceAnalysis(
        bitmap: Bitmap,
        readHeader: Boolean,
        startElapsedMs: Long,
        bubbleRect: MaskRect?,
        drawnRects: List<MaskRect>
    ): ChartAnalysisResult {
        val now = System.currentTimeMillis()
        val width = bitmap.width
        val height = bitmap.height
        val settings = OverlayStateHolder.state.value.settings

        val (region, candleOutcome) = withContext(Dispatchers.Default) {
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val bg = OverlayPixelMasker.sampleChartBackground(pixels, width, height)
            val fillArgb = bg?.argb ?: 0xFFFFFFFF.toInt()
            if (bubbleRect != null) {
                OverlayPixelMasker.maskRect(pixels, width, height, bubbleRect, fillArgb, paddingPx = 4)
            }
            if (drawnRects.isNotEmpty()) {
                OverlayPixelMasker.maskRects(pixels, width, height, drawnRects, fillArgb, paddingPx = 2)
            }
            val detectedRegion = ChartRegionDetector.detect(pixels, width, height)
                ?: return@withContext (null to null)
            val outcome = CandlePixelReader.readClosedCandlesWithDiagnostics(
                pixels = pixels,
                width = width,
                height = height,
                region = detectedRegion,
                excludeFormingCandle = true
            )
            detectedRegion to outcome
        }

        if (region == null) {
            return ChartAnalysisResult(
                status = AnalysisStatus.CANNOT_READ,
                message = "No MT5 chart region detected on screen",
                processingTimeMs = SystemClock.elapsedRealtime() - startElapsedMs,
                signal = null,
                analyzedAtMs = now
            )
        }

        val ocr = ocrReader.readNeededRegions(
            fullBitmap = bitmap,
            region = region,
            readHeader = readHeader,
            readTimeAxis = settings.ictEnabled,
            cachedSymbol = cachedSymbol,
            cachedTimeframe = cachedTimeframe
        )

        return withContext(Dispatchers.Default) {
            val fit = PriceLinearFitter.fit(ocr.priceSamples)
            val (htfBias, htfLabel) = OverlayStateHolder.getHigherTimeframeBias(ocr.symbol, ocr.timeframe)

            // Evaluate active trade against the newest closed candle (never move Entry/SL/TP1-3!)
            val rawCandles = candleOutcome?.candles ?: emptyList()
            if (fit != null && fit.isReliable && rawCandles.isNotEmpty()) {
                val lastRaw = rawCandles.last()
                val lastCandle = Candle(
                    index = lastRaw.index,
                    xCenter = lastRaw.xCenter,
                    xLeft = lastRaw.xLeft,
                    xRight = lastRaw.xRight,
                    openY = lastRaw.openY,
                    closeY = lastRaw.closeY,
                    highY = lastRaw.highY,
                    lowY = lastRaw.lowY,
                    openPrice = fit.priceAtY(lastRaw.openY),
                    closePrice = fit.priceAtY(lastRaw.closeY),
                    highPrice = fit.priceAtY(lastRaw.highY),
                    lowPrice = fit.priceAtY(lastRaw.lowY),
                    isBullish = lastRaw.isBullish
                )
                val eval = OverlayStateHolder.journalStore.evaluateCandle(lastCandle, now)
                if (settings.alertsEnabled && eval.event != TradeEventType.NONE) {
                    val kind = when (eval.event) {
                        TradeEventType.SL_LOSS -> AlertKind.SL_HIT
                        TradeEventType.TP1_HIT, TradeEventType.TP2_HIT, TradeEventType.TP3_WIN -> AlertKind.TP_HIT
                        TradeEventType.NONE -> null
                    }
                    kind?.let { AlertNotifier.trigger(applicationContext, it) }
                }
            }

            val elapsed = SystemClock.elapsedRealtime() - startElapsedMs
            val result = SmcAnalyzer.analyzeFromPixels(
                rawCandles = rawCandles,
                priceFit = fit,
                chartRegion = region,
                symbol = ocr.symbol,
                timeframe = ocr.timeframe,
                settings = settings,
                higherTimeframeBias = htfBias,
                higherTimeframeLabel = htfLabel,
                readableTimeText = ocr.timeAxisText,
                processingTimeMs = elapsed,
                candleDiagnostic = candleOutcome?.diagnosticReason,
                ocrSampleCount = ocr.priceSamples.size,
                nowMs = now
            )

            // Open a new single ActiveTrade only if none is active and setup is valid BUY/SELL
            val sig = result.signal
            if (result.status == AnalysisStatus.ANALYZED &&
                sig != null &&
                (sig.direction == SignalDirection.BUY || sig.direction == SignalDirection.SELL) &&
                OverlayStateHolder.journalStore.getActiveTrade() == null
            ) {
                val opened = OverlayStateHolder.journalStore.openTradeIfNone(
                    symbol = result.symbol ?: "UNKNOWN",
                    timeframe = result.timeframe ?: "M5",
                    signal = sig,
                    nowMs = now
                )
                if (opened != null && settings.alertsEnabled) {
                    AlertNotifier.trigger(applicationContext, AlertKind.NEW_SIGNAL)
                }
            }

            result
        }
    }

    private fun isBlackBitmap(pixels: IntArray, width: Int, height: Int): Boolean {
        var lumaSum = 0.0
        var count = 0
        val stepX = (width / 16).coerceAtLeast(1)
        val stepY = (height / 16).coerceAtLeast(1)
        var y = stepY
        while (y < height) {
            val rowOff = y * width
            var x = stepX
            while (x < width) {
                val c = pixels[rowOff + x]
                lumaSum += 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
                count++
                x += stepX
            }
            y += stepY
        }
        return count > 0 && (lumaSum / count) < 3.0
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
            val paddedBitmap = Bitmap.createBitmap(paddedWidth.coerceAtLeast(width), height, Bitmap.Config.ARGB_8888)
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

    private fun attachOverlayWindows() {
        if (!Settings.canDrawOverlays(this)) return

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        if (drawingOverlayView == null) {
            val view = DrawingOverlayView(this) { x, y -> OverlayStateHolder.recordLineTap(x, y) }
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
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try {
                windowManager.addView(view, params)
                drawingOverlayView = view
                drawingLayoutParams = params
                currentOverlayTouchable = false
            } catch (_: Exception) {
                OverlayStateHolder.setError(getString(R.string.error_overlay_permission_required))
            }
        }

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
                onToggleDrawLine = {
                    val mode = OverlayStateHolder.state.value.drawLineMode
                    if (mode == DrawLineMode.OFF) OverlayStateHolder.startDrawLineMode()
                    else OverlayStateHolder.cancelDrawLineMode()
                },
                onDeleteLastLine = { OverlayStateHolder.deleteLastTrendLine() },
                onStop = { shutdownService(keepError = false) }
            )
            try {
                windowManager.addView(bubble.rootView, bubbleParams)
                controlBubbleOverlay = bubble
            } catch (_: Exception) { }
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
                        val wantTouchable = telemetry.drawLineMode != DrawLineMode.OFF
                        var changed = false
                        if (params.alpha != telemetry.overlayAlpha) {
                            params.alpha = telemetry.overlayAlpha
                            changed = true
                        }
                        if (wantTouchable != currentOverlayTouchable) {
                            params.flags = if (wantTouchable) {
                                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                            } else {
                                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            }
                            currentOverlayTouchable = wantTouchable
                            changed = true
                        }
                        if (changed && view.isAttachedToWindow) {
                            try { windowManager.updateViewLayout(view, params) } catch (_: IllegalArgumentException) { }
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
        val nextPaused = OverlayStateHolder.state.value.status != MonitorStatus.PAUSED
        OverlayStateHolder.update { it.copy(status = if (nextPaused) MonitorStatus.PAUSED else MonitorStatus.RUNNING) }
        if (!nextPaused) {
            pendingRereadDeadlineMs = SystemClock.elapsedRealtime()
        }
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
            val channel = NotificationChannel(
                AppConstants.NOTIFICATION_CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(isPaused: Boolean): Notification {
        val openPending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this, 1,
            Intent(this, OverlayMonitorService::class.java).apply { action = AppConstants.ACTION_STOP },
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
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else 0
        ServiceCompat.startForeground(this, AppConstants.NOTIFICATION_ID, buildNotification(isPaused), serviceType)
    }

    private fun updateNotification(isPaused: Boolean) {
        getSystemService(NotificationManager::class.java)?.notify(AppConstants.NOTIFICATION_ID, buildNotification(isPaused))
    }

    private fun removeOverlays() {
        drawingOverlayView?.let { v ->
            try { if (v.isAttachedToWindow) windowManager.removeView(v) } catch (_: Exception) { }
        }
        drawingOverlayView = null
        drawingLayoutParams = null
        controlBubbleOverlay?.let { b ->
            b.dispose()
            try { if (b.rootView.isAttachedToWindow) windowManager.removeView(b.rootView) } catch (_: Exception) { }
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
        changeDetector.reset()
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
        private const val POLL_INTERVAL_MS = 80L
        private const val STABILITY_DEBOUNCE_MS = 220L
        private const val INITIAL_DELAY_MS = 120L
    }
}
