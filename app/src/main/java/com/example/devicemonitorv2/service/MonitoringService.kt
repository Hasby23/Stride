package com.example.devicemonitorv2.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.Log
import android.view.Choreographer
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.devicemonitorv2.DeviceMonitorApplication
import com.example.devicemonitorv2.MainActivity
import com.example.devicemonitorv2.R
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.data.repository.TelemetryRepository
import com.example.devicemonitorv2.data.source.BatteryDataSource
import com.example.devicemonitorv2.data.source.ShizukuDataSource
import com.example.devicemonitorv2.data.source.SurfaceComposerDataSource
import com.example.devicemonitorv2.data.source.SurfaceFlingerParser
import com.example.devicemonitorv2.domain.model.BatteryTelemetry
import com.example.devicemonitorv2.domain.model.FpsSource
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.domain.model.TelemetrySnapshot
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import com.example.devicemonitorv2.service.overlay.OverlayManager
import com.example.devicemonitorv2.service.tile.OverlayTileService
import com.example.devicemonitorv2.service.tile.RecordingTileService
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

class MonitoringService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var telemetryRepository: TelemetryRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var sessionRecorder: IncrementalSessionRecorder
    private lateinit var batteryDataSource: BatteryDataSource
    private lateinit var shizukuDataSource: ShizukuDataSource
    private lateinit var surfaceComposerDataSource: SurfaceComposerDataSource
    private lateinit var overlayManager: OverlayManager

    private val alertEvaluator = TelemetryAlertEvaluator()
    private val autoRecordController = AutoRecordController()

    private var samplingJob: Job? = null
    private var isInForeground = false

    private var choreographerActive = false
    private var frameCount = 0
    private var lastFrameResetNanos = 0L
    private var lastChoreographerFrameNanos = 0L
    private val choreographerFrameDeltasNs = ArrayList<Long>(160)
    private var consecutiveShizukuFailures = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!choreographerActive) return
            if (lastChoreographerFrameNanos > 0L) {
                val delta = frameTimeNanos - lastChoreographerFrameNanos
                if (delta > 0L && choreographerFrameDeltasNs.size < MAX_BUFFERED_FRAME_DELTAS) {
                    choreographerFrameDeltasNs.add(delta)
                }
            }
            lastChoreographerFrameNanos = frameTimeNanos
            frameCount++
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val container = (application as DeviceMonitorApplication).container
        telemetryRepository = container.telemetryRepository
        settingsRepository = container.settingsRepository
        sessionRecorder = container.sessionRecorder
        batteryDataSource = container.batteryDataSource
        shizukuDataSource = container.shizukuDataSource
        surfaceComposerDataSource = container.surfaceComposerDataSource
        overlayManager = OverlayManager(
            telemetryRepository = telemetryRepository,
            settingsRepository = settingsRepository,
            onToggleRecording = ::toggleRecording,
            onTogglePin = ::togglePinCurrentApp,
            onLockOverlay = { setOverlayLocked(true) },
            onCloseOverlay = { stopOverlay(fromAutoRecord = false) },
        )

        createNotificationChannels()
        shizukuDataSource.startListening()
        sessionRecorder.recoverUnfinishedSessions()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedViaForegroundApi =
            intent?.getBooleanExtra(EXTRA_PROMOTED_FOREGROUND, false) == true
        if (startedViaForegroundApi && !isInForeground) {
            val controls = telemetryRepository.controlState.value
            val currentSettings = settingsRepository.settings.value
            promoteToForeground(
                buildNotification(
                    isOverlayActive = controls.isOverlayActive,
                    isOverlayLocked = controls.isOverlayLocked,
                    isRecording = controls.isRecording,
                    isFinalizing = sessionRecorder.hasPendingFinalization(),
                    autoRecordWatchedCount = if (currentSettings.isAutoRecordArmed) {
                        currentSettings.autoRecordPackages.size
                    } else {
                        0
                    },
                    pinnedPackage = controls.pinnedPackage,
                    isPinnedTargetOnScreen = telemetryRepository.liveTelemetry.value.isPinnedTargetOnScreen,
                ),
            )
        }

        when (intent?.action) {
            ACTION_START_MONITORING -> startMonitoringLoop()
            ACTION_START_OVERLAY -> {
                startMonitoringLoop()
                startOverlay()
            }
            ACTION_STOP_OVERLAY -> stopOverlay(fromAutoRecord = false)
            ACTION_TOGGLE_OVERLAY -> {
                if (telemetryRepository.controlState.value.isOverlayActive) {
                    stopOverlay(fromAutoRecord = false)
                } else {
                    startMonitoringLoop()
                    startOverlay()
                }
            }
            ACTION_LOCK_OVERLAY -> setOverlayLocked(true)
            ACTION_UNLOCK_OVERLAY -> setOverlayLocked(false)
            ACTION_TOGGLE_OVERLAY_LOCK -> {
                setOverlayLocked(!telemetryRepository.controlState.value.isOverlayLocked)
            }
            ACTION_START_RECORDING -> {
                startMonitoringLoop()
                startRecording(fromAutoRecord = false)
            }
            ACTION_STOP_RECORDING -> stopRecording(fromAutoRecord = false)
            ACTION_TOGGLE_RECORDING -> toggleRecording()
            ACTION_PIN_APP -> setPinnedPackage(intent.getStringExtra(EXTRA_PACKAGE_NAME))
            ACTION_UNPIN_APP -> setPinnedPackage(null)
            ACTION_TOGGLE_PIN_CURRENT -> togglePinCurrentApp()
            ACTION_SYNC_AUTOMATION -> syncAutomationState(startId)
            ACTION_STOP_ALL -> stopAllAndSelf(startId)
            ACTION_STOP_IF_IDLE -> stopIfIdle(startId)
            ACTION_REQUEST_SHIZUKU_PERMISSION -> shizukuDataSource.requestPermission()
        }

        if (startedViaForegroundApi && isIdle()) {
            updateForegroundState()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (overlayManager.isShowing) {
            overlayManager.clampToCurrentScreen()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val controls = telemetryRepository.controlState.value
        val autoArmed = settingsRepository.settings.value.isAutoRecordArmed
        if (controls.isOverlayActive || controls.isRecording || autoArmed) return

        val pendingFinalization = sessionRecorder.currentPendingFinalizationJob()
        if (pendingFinalization != null) {
            serviceScope.launch {
                pendingFinalization.join()
                if (isIdle()) {
                    stopSelf()
                }
            }
        } else if (isIdle()) {
            stopSelf()
        }
    }

    private fun isIdle(): Boolean {
        val controls = telemetryRepository.controlState.value
        val autoArmed = settingsRepository.settings.value.isAutoRecordArmed
        return !controls.isOverlayActive &&
            !controls.isRecording &&
            !autoArmed &&
            !sessionRecorder.hasPendingFinalization()
    }

    /**
     * Stops the service when neither the HUD nor recording needs it. Uses [stopSelf] with the
     * start id so that a newer start request (e.g. the user immediately returning to the app)
     * that is already queued keeps the service alive.
     */
    private fun stopIfIdle(startId: Int) {
        val controls = telemetryRepository.controlState.value
        val autoArmed = settingsRepository.settings.value.isAutoRecordArmed
        if (controls.isOverlayActive || controls.isRecording || autoArmed) return

        val pendingFinalization = sessionRecorder.currentPendingFinalizationJob()
        if (pendingFinalization != null) {
            serviceScope.launch {
                pendingFinalization.join()
                if (isIdle()) {
                    stopSelf(startId)
                }
            }
        } else if (isIdle()) {
            stopSelf(startId)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopChoreographer()
        sessionRecorder.stopRecording()
        overlayManager.hide()
        telemetryRepository.setOverlayActive(false)
        telemetryRepository.setRecordingState(false)
        telemetryRepository.setActiveAlert(null)
        alertEvaluator.reset()
        autoRecordController.reset()
        cancelAlertNotification()
        requestTileUpdates(this)
        surfaceComposerDataSource.reset()
        shizukuDataSource.stopListening()
        serviceScope.cancel()
    }

    private fun startMonitoringLoop() {
        if (samplingJob?.isActive == true) return

        samplingJob = serviceScope.launch {
            while (isActive) {
                val loopStartMs = SystemClock.elapsedRealtime()
                val settings = settingsRepository.settings.value
                val previousPinnedVisible = telemetryRepository.liveTelemetry.value.isPinnedTargetOnScreen
                val captured = captureTelemetrySnapshot()
                val snapshot = captured.snapshot
                telemetryRepository.publishTelemetry(snapshot)

                if (telemetryRepository.controlState.value.pinnedPackage != null &&
                    previousPinnedVisible != snapshot.isPinnedTargetOnScreen
                ) {
                    updateForegroundState()
                }

                handleSmartAutomation(captured = captured, settings = settings, nowElapsedMs = loopStartMs)

                if (telemetryRepository.controlState.value.isRecording) {
                    val pinned = telemetryRepository.controlState.value.pinnedPackage
                    val sampleApp = when {
                        pinned != null && !snapshot.isPinnedTargetOnScreen ->
                            RecordingSessionDetail.IN_BACKGROUND_APP
                        pinned != null -> pinned
                        else -> snapshot.foregroundApp ?: LOCAL_APP_LABEL
                    }
                    sessionRecorder.recordSample(
                        TelemetrySample(
                            timestampMillis = snapshot.timestampMillis,
                            fps = snapshot.fps,
                            batteryPercent = snapshot.batteryPercent,
                            batteryTempCelsius = snapshot.batteryTempCelsius,
                            foregroundApp = sampleApp,
                            frameTimeMs = snapshot.frameTimeMs,
                            onePercentLowFps = snapshot.onePercentLowFps,
                            powerWatts = snapshot.powerWatts,
                        ),
                    )
                }

                val targetIntervalMs = settingsRepository.settings.value.samplingInterval.intervalMillis
                val elapsedMs = SystemClock.elapsedRealtime() - loopStartMs
                val remainingMs = targetIntervalMs - elapsedMs
                if (remainingMs > 0L) {
                    delay(remainingMs.milliseconds)
                }
            }
        }
    }

    private fun handleSmartAutomation(
        captured: CapturedTelemetry,
        settings: com.example.devicemonitorv2.domain.model.UserSettings,
        nowElapsedMs: Long,
    ) {
        val snapshot = captured.snapshot
        val alertResult = alertEvaluator.evaluate(
            snapshot = snapshot,
            settings = settings,
            nowElapsedMillis = nowElapsedMs,
        )
        telemetryRepository.setActiveAlert(alertResult.activeAlert)
        alertResult.notificationToEmit?.let { alert ->
            postAlertNotification(alert, settings.temperatureUnit)
        }

        val controls = telemetryRepository.controlState.value
        val activeAutoPackage = autoRecordController.activeWatchedPackage
        // Keep an active auto-record session alive when a floating window or notification shade
        // takes focus while the watched game's SurfaceFlinger layers are still rendering on screen.
        val foregroundForAutoRecord = if (
            activeAutoPackage != null &&
            controls.pinnedPackage == null &&
            captured.isEffectiveTargetOnScreen
        ) {
            activeAutoPackage
        } else {
            captured.detectedFocusedApp
        }

        when (
            val command = autoRecordController.evaluate(
                foregroundPackage = foregroundForAutoRecord,
                settings = settings,
                isCurrentlyRecording = controls.isRecording,
                isOverlayCurrentlyActive = controls.isOverlayActive,
            )
        ) {
            AutoRecordCommand.None -> Unit
            is AutoRecordCommand.StartAutoSession -> {
                startRecording(fromAutoRecord = true)
                if (command.showHud && Settings.canDrawOverlays(this)) {
                    startOverlay()
                }
            }
            is AutoRecordCommand.StopAutoSession -> {
                stopRecording(fromAutoRecord = true)
                if (command.hideHud) {
                    stopOverlay(fromAutoRecord = true)
                }
            }
        }
    }

    private fun syncAutomationState(startId: Int) {
        val settings = settingsRepository.settings.value
        val controls = telemetryRepository.controlState.value
        if (settings.isAutoRecordArmed) {
            startMonitoringLoop()
            updateForegroundState()
            return
        }

        val stopCommand = autoRecordController.evaluate(
            foregroundPackage = telemetryRepository.liveTelemetry.value.foregroundApp,
            settings = settings,
            isCurrentlyRecording = controls.isRecording,
            isOverlayCurrentlyActive = controls.isOverlayActive,
        )
        if (stopCommand is AutoRecordCommand.StopAutoSession) {
            stopRecording(fromAutoRecord = true)
            if (stopCommand.hideHud) {
                stopOverlay(fromAutoRecord = true)
            }
        }
        updateForegroundState()
        if (isIdle()) {
            stopIfIdle(startId)
        }
    }

    private data class CapturedTelemetry(
        val snapshot: TelemetrySnapshot,
        val detectedFocusedApp: String?,
        val isEffectiveTargetOnScreen: Boolean,
    )

    private suspend fun captureTelemetrySnapshot(): CapturedTelemetry {
        val battery = batteryDataSource.readBatteryTelemetry()
        val shizukuReady = shizukuDataSource.checkConnection()

        return if (shizukuReady) {
            captureShizukuTelemetry(battery = battery)
        } else {
            consecutiveShizukuFailures = 0
            surfaceComposerDataSource.reset()
            captureChoreographerSnapshot(battery = battery)
        }
    }

    private suspend fun captureShizukuTelemetry(
        battery: BatteryTelemetry,
    ): CapturedTelemetry {
        val manualPinned = telemetryRepository.controlState.value.pinnedPackage
        val activeAutoPkg = autoRecordController.activeWatchedPackage
        val effectiveTarget = manualPinned ?: activeAutoPkg

        val reading = withTimeoutOrNull(SHIZUKU_TIMEOUT_MS.milliseconds) {
            surfaceComposerDataSource.sampleTelemetry(pinnedPackage = effectiveTarget)
        }

        if (reading != null) {
            consecutiveShizukuFailures = 0
            stopChoreographer()
            val isManualPinnedOnScreen = if (manualPinned != null) reading.isTargetOnScreen else true
            val snapshot = TelemetrySnapshot(
                timestampMillis = System.currentTimeMillis(),
                fps = reading.fps.coerceAtLeast(0),
                frameTimeMs = reading.frameTimeMs,
                onePercentLowFps = reading.onePercentLowFps,
                displayRefreshRateHz = reading.displayRefreshRateHz ?: readDisplayRefreshRateHz(),
                batteryPercent = battery.percentage,
                batteryTempCelsius = battery.temperatureCelsius,
                powerWatts = battery.powerWatts,
                batteryCurrentMa = battery.currentMilliamps,
                isCharging = battery.isCharging,
                foregroundApp = manualPinned ?: reading.foregroundApp,
                isPinnedTargetOnScreen = isManualPinnedOnScreen,
                fpsSource = reading.source,
            )
            return CapturedTelemetry(
                snapshot = snapshot,
                detectedFocusedApp = reading.detectedFocusedApp,
                isEffectiveTargetOnScreen = reading.isTargetOnScreen,
            )
        }

        consecutiveShizukuFailures++
        val stillConnected = shizukuDataSource.checkConnection()
        if (!stillConnected || consecutiveShizukuFailures >= MAX_CONSECUTIVE_SHIZUKU_FAILURES) {
            surfaceComposerDataSource.reset()
            return captureChoreographerSnapshot(battery = battery)
        }

        val lastSnapshot = telemetryRepository.liveTelemetry.value
        val snapshot = TelemetrySnapshot(
            timestampMillis = System.currentTimeMillis(),
            fps = lastSnapshot.fps.coerceAtLeast(0),
            frameTimeMs = lastSnapshot.frameTimeMs,
            onePercentLowFps = lastSnapshot.onePercentLowFps,
            displayRefreshRateHz = lastSnapshot.displayRefreshRateHz ?: readDisplayRefreshRateHz(),
            batteryPercent = battery.percentage,
            batteryTempCelsius = battery.temperatureCelsius,
            powerWatts = battery.powerWatts,
            batteryCurrentMa = battery.currentMilliamps,
            isCharging = battery.isCharging,
            foregroundApp = manualPinned ?: lastSnapshot.foregroundApp,
            isPinnedTargetOnScreen = if (manualPinned != null) lastSnapshot.isPinnedTargetOnScreen else true,
            fpsSource = lastSnapshot.fpsSource,
        )
        return CapturedTelemetry(
            snapshot = snapshot,
            detectedFocusedApp = lastSnapshot.foregroundApp,
            isEffectiveTargetOnScreen = lastSnapshot.isPinnedTargetOnScreen,
        )
    }

    private fun captureChoreographerSnapshot(
        battery: BatteryTelemetry,
    ): CapturedTelemetry {
        startChoreographerIfNeeded()
        val (fps, timing) = consumeChoreographerMetrics()
        val snapshot = TelemetrySnapshot(
            timestampMillis = System.currentTimeMillis(),
            fps = fps,
            frameTimeMs = timing.avgFrameTimeMs,
            onePercentLowFps = timing.onePercentLowFps,
            displayRefreshRateHz = readDisplayRefreshRateHz(),
            batteryPercent = battery.percentage,
            batteryTempCelsius = battery.temperatureCelsius,
            powerWatts = battery.powerWatts,
            batteryCurrentMa = battery.currentMilliamps,
            isCharging = battery.isCharging,
            foregroundApp = null,
            isPinnedTargetOnScreen = true,
            fpsSource = FpsSource.CHOREOGRAPHER,
        )
        return CapturedTelemetry(
            snapshot = snapshot,
            detectedFocusedApp = null,
            isEffectiveTargetOnScreen = true,
        )
    }

    private fun readDisplayRefreshRateHz(): Float? {
        return runCatching {
            val dm = getSystemService(DisplayManager::class.java)
            dm?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.refreshRate
                ?.takeIf { it.isFinite() && it > 0f }
        }.getOrNull()
    }

    private fun startChoreographerIfNeeded() {
        if (choreographerActive) return
        choreographerActive = true
        frameCount = 0
        lastChoreographerFrameNanos = 0L
        choreographerFrameDeltasNs.clear()
        lastFrameResetNanos = SystemClock.elapsedRealtimeNanos()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopChoreographer() {
        if (!choreographerActive) return
        choreographerActive = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        frameCount = 0
        lastChoreographerFrameNanos = 0L
        choreographerFrameDeltasNs.clear()
    }

    private fun consumeChoreographerMetrics(): Pair<Int, com.example.devicemonitorv2.data.source.FrameTimingMetrics> {
        val nowNanos = SystemClock.elapsedRealtimeNanos()
        val elapsedNanos = (nowNanos - lastFrameResetNanos).coerceAtLeast(1L)
        val capturedFrames = frameCount
        val capturedDeltas = choreographerFrameDeltasNs.toList()
        frameCount = 0
        choreographerFrameDeltasNs.clear()
        lastFrameResetNanos = nowNanos

        if (elapsedNanos < MIN_VALID_WINDOW_NANOS) {
            return 0 to com.example.devicemonitorv2.data.source.FrameTimingMetrics(
                avgFrameTimeMs = null,
                onePercentLowFps = null,
            )
        }
        val exactFps = (capturedFrames * 1_000_000_000.0) / elapsedNanos
        val roundedFps = exactFps.roundToInt().coerceAtLeast(0)
        val timing = SurfaceFlingerParser.computeFrameTimingMetrics(
            frameDeltasNs = capturedDeltas,
            reportedFps = exactFps,
        )
        return roundedFps to timing
    }

    private fun startOverlay() {
        val shown = overlayManager.show(this)
        telemetryRepository.setOverlayActive(shown)
        updateForegroundState()
        requestTileUpdates(this)
    }

    private fun stopOverlay(fromAutoRecord: Boolean = false) {
        if (!fromAutoRecord) {
            autoRecordController.onManualOverlayStopped()
        }
        overlayManager.hide()
        telemetryRepository.setOverlayActive(false)
        updateForegroundState()
        requestTileUpdates(this)
    }

    private fun setOverlayLocked(locked: Boolean) {
        if (!overlayManager.isShowing) {
            telemetryRepository.setOverlayLocked(false)
            return
        }
        overlayManager.setLocked(locked)
        telemetryRepository.setOverlayLocked(locked)
        updateForegroundState()
        requestTileUpdates(this)
    }

    private fun setPinnedPackage(targetPackage: String?) {
        val normalized = targetPackage?.trim()?.takeIf { it.isNotEmpty() && it != packageName }
        telemetryRepository.setPinnedPackage(normalized)
        updateForegroundState()
    }

    private fun togglePinCurrentApp() {
        val currentlyPinned = telemetryRepository.controlState.value.pinnedPackage
        if (currentlyPinned != null) {
            setPinnedPackage(null)
        } else {
            val currentApp = telemetryRepository.liveTelemetry.value.foregroundApp
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != packageName }
            if (currentApp != null) {
                setPinnedPackage(currentApp)
            }
        }
    }

    private fun toggleRecording() {
        if (telemetryRepository.controlState.value.isRecording) {
            stopRecording(fromAutoRecord = false)
        } else {
            startMonitoringLoop()
            startRecording(fromAutoRecord = false)
        }
    }

    private fun startRecording(fromAutoRecord: Boolean = false) {
        if (telemetryRepository.controlState.value.isRecording) return
        if (!fromAutoRecord) {
            autoRecordController.onManualRecordingStarted()
        }
        val startedAtMillis = System.currentTimeMillis()
        sessionRecorder.startRecording(startedAtMillis)
        telemetryRepository.setRecordingState(
            recording = true,
            startedAtMillis = startedAtMillis,
        )
        updateForegroundState()
        requestTileUpdates(this)
    }

    private fun stopRecording(fromAutoRecord: Boolean = false) {
        if (!fromAutoRecord) {
            autoRecordController.onManualRecordingStopped(
                currentForegroundPackage = telemetryRepository.liveTelemetry.value.foregroundApp,
            )
        }
        telemetryRepository.setRecordingState(recording = false)
        requestTileUpdates(this)
        val finalizeJob = sessionRecorder.stopRecording()
        if (finalizeJob != null) {
            serviceScope.launch {
                finalizeJob.join()
                updateForegroundState()
            }
        } else {
            updateForegroundState()
        }
    }

    private fun stopAllAndSelf(startId: Int) {
        samplingJob?.cancel()
        samplingJob = null
        stopChoreographer()
        overlayManager.hide()
        if (settingsRepository.settings.value.autoRecordEnabled) {
            settingsRepository.setAutoRecordEnabled(false)
        }
        autoRecordController.reset()
        alertEvaluator.reset()
        telemetryRepository.setActiveAlert(null)
        cancelAlertNotification()
        telemetryRepository.setOverlayActive(false)
        telemetryRepository.setRecordingState(recording = false)
        telemetryRepository.setPinnedPackage(null)
        requestTileUpdates(this)

        val finalizeJob = sessionRecorder.stopRecording()
            ?: sessionRecorder.currentPendingFinalizationJob()

        if (finalizeJob != null) {
            serviceScope.launch {
                finalizeJob.join()
                updateForegroundState()
                if (isIdle()) {
                    stopSelf(startId)
                }
            }
        } else {
            updateForegroundState()
            if (isIdle()) {
                stopSelf(startId)
            }
        }
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isInForeground = true
    }

    private fun updateForegroundState() {
        val controls = telemetryRepository.controlState.value
        val currentSettings = settingsRepository.settings.value
        val isAutoArmed = currentSettings.isAutoRecordArmed
        val isFinalizing = sessionRecorder.hasPendingFinalization()
        val needsForeground = controls.isOverlayActive || controls.isRecording || isAutoArmed || isFinalizing

        if (needsForeground) {
            val notification = buildNotification(
                isOverlayActive = controls.isOverlayActive,
                isOverlayLocked = controls.isOverlayLocked,
                isRecording = controls.isRecording,
                isFinalizing = isFinalizing,
                autoRecordWatchedCount = if (isAutoArmed) currentSettings.autoRecordPackages.size else 0,
                pinnedPackage = controls.pinnedPackage,
                isPinnedTargetOnScreen = telemetryRepository.liveTelemetry.value.isPinnedTargetOnScreen,
            )
            if (!isInForeground) {
                promoteToForeground(notification)
            } else {
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, notification)
            }
        } else if (isInForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isInForeground = false
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val monitoringChannel = NotificationChannel(
                CHANNEL_ID,
                "Stride Monitoring",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Active while Stride HUD, recording, or auto-record watch is running."
                setShowBadge(false)
            }
            val alertsChannel = NotificationChannel(
                ALERTS_CHANNEL_ID,
                "Stride Alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Thermal and FPS drop warnings triggered by user thresholds."
            }
            manager.createNotificationChannel(monitoringChannel)
            manager.createNotificationChannel(alertsChannel)
        }
    }

    private fun postAlertNotification(
        alert: TelemetryAlert,
        temperatureUnit: TemperatureUnit,
    ) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val (title, body) = when (alert) {
            is TelemetryAlert.ThermalWarning -> {
                val current = TelemetryFormatters.formatTemperature(alert.currentTempCelsius, temperatureUnit)
                val limit = TelemetryFormatters.formatTemperature(alert.thresholdCelsius, temperatureUnit)
                "High Temperature Warning" to "Battery reached $current (limit $limit)."
            }
            is TelemetryAlert.FpsDropWarning -> {
                "FPS Drop Detected" to "Frame rate dropped to ${alert.currentFps} FPS (below ${alert.thresholdFps} FPS)."
            }
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, ALERTS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_monitor)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openAppIntent)
            .build()

        manager.notify(ALERT_NOTIFICATION_ID, notification)
    }

    private fun cancelAlertNotification() {
        getSystemService(NotificationManager::class.java)?.cancel(ALERT_NOTIFICATION_ID)
    }

    private fun buildNotification(
        isOverlayActive: Boolean,
        isOverlayLocked: Boolean,
        isRecording: Boolean,
        isFinalizing: Boolean,
        autoRecordWatchedCount: Int = 0,
        pinnedPackage: String? = null,
        isPinnedTargetOnScreen: Boolean = true,
    ): Notification {
        val pinnedLabel = pinnedPackage?.let { TelemetryFormatters.formatAppLabel(it) }
        val statusText = when {
            pinnedLabel != null && !isPinnedTargetOnScreen && isRecording ->
                "Recording $pinnedLabel (in background)"
            pinnedLabel != null && !isPinnedTargetOnScreen ->
                "Pinned to $pinnedLabel (in background)"
            pinnedLabel != null && isRecording ->
                "Recording $pinnedLabel (pinned)"
            pinnedLabel != null && isOverlayActive ->
                "Pinned to $pinnedLabel"
            isOverlayActive && isOverlayLocked && isRecording ->
                "Recording & HUD locked (touch-through)"
            isOverlayActive && isRecording ->
                "Recording session & showing HUD overlay"
            isOverlayActive && isOverlayLocked ->
                "Floating HUD locked (touch-through)"
            isRecording ->
                "Recording live device telemetry"
            isOverlayActive ->
                "Floating telemetry HUD active (tap HUD for controls)"
            autoRecordWatchedCount > 0 ->
                "Auto-record armed for $autoRecordWatchedCount app${if (autoRecordWatchedCount == 1) "" else "s"}"
            isFinalizing ->
                "Saving recorded session..."
            else ->
                "Device monitoring active"
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val recordToggleIntent = serviceActionPendingIntent(
            requestCode = 2,
            action = if (isRecording) ACTION_STOP_RECORDING else ACTION_START_RECORDING,
        )

        val stopIntent = serviceActionPendingIntent(
            requestCode = 1,
            action = ACTION_STOP_ALL,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_monitor)
            .setContentTitle("Stride")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(
                0,
                if (isRecording) "Stop Rec" else "Record",
                recordToggleIntent,
            )

        if (isOverlayActive) {
            val lockToggleIntent = serviceActionPendingIntent(
                requestCode = 3,
                action = if (isOverlayLocked) ACTION_UNLOCK_OVERLAY else ACTION_LOCK_OVERLAY,
            )
            builder.addAction(
                0,
                if (isOverlayLocked) "Unlock HUD" else "Lock HUD",
                lockToggleIntent,
            )
        } else if (Settings.canDrawOverlays(this)) {
            val showHudIntent = serviceActionPendingIntent(
                requestCode = 4,
                action = ACTION_START_OVERLAY,
            )
            builder.addAction(0, "Show HUD", showHudIntent)
        }

        builder.addAction(0, "Stop", stopIntent)
        return builder.build()
    }

    private fun serviceActionPendingIntent(requestCode: Int, action: String): PendingIntent {
        return PendingIntent.getService(
            this,
            requestCode,
            Intent(this, MonitoringService::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_START_MONITORING = "com.example.devicemonitorv2.action.START_MONITORING"
        const val ACTION_START_OVERLAY = "com.example.devicemonitorv2.action.START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.devicemonitorv2.action.STOP_OVERLAY"
        const val ACTION_TOGGLE_OVERLAY = "com.example.devicemonitorv2.action.TOGGLE_OVERLAY"
        const val ACTION_LOCK_OVERLAY = "com.example.devicemonitorv2.action.LOCK_OVERLAY"
        const val ACTION_UNLOCK_OVERLAY = "com.example.devicemonitorv2.action.UNLOCK_OVERLAY"
        const val ACTION_TOGGLE_OVERLAY_LOCK = "com.example.devicemonitorv2.action.TOGGLE_OVERLAY_LOCK"
        const val ACTION_START_RECORDING = "com.example.devicemonitorv2.action.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.example.devicemonitorv2.action.STOP_RECORDING"
        const val ACTION_TOGGLE_RECORDING = "com.example.devicemonitorv2.action.TOGGLE_RECORDING"
        const val ACTION_PIN_APP = "com.example.devicemonitorv2.action.PIN_APP"
        const val ACTION_UNPIN_APP = "com.example.devicemonitorv2.action.UNPIN_APP"
        const val ACTION_TOGGLE_PIN_CURRENT = "com.example.devicemonitorv2.action.TOGGLE_PIN_CURRENT"
        const val ACTION_SYNC_AUTOMATION = "com.example.devicemonitorv2.action.SYNC_AUTOMATION"
        const val ACTION_STOP_ALL = "com.example.devicemonitorv2.action.STOP_ALL"
        const val ACTION_STOP_IF_IDLE = "com.example.devicemonitorv2.action.STOP_IF_IDLE"
        const val ACTION_REQUEST_SHIZUKU_PERMISSION = "com.example.devicemonitorv2.action.REQUEST_SHIZUKU"

        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        private const val EXTRA_PROMOTED_FOREGROUND = "extra_promoted_foreground"
        private const val CHANNEL_ID = "device_monitor_active"
        private const val ALERTS_CHANNEL_ID = "device_monitor_alerts"
        private const val NOTIFICATION_ID = 2001
        private const val ALERT_NOTIFICATION_ID = 2002
        private const val SHIZUKU_TIMEOUT_MS = 2000L
        private const val MAX_CONSECUTIVE_SHIZUKU_FAILURES = 2
        private const val MIN_VALID_WINDOW_NANOS = 100_000_000L
        private const val MAX_BUFFERED_FRAME_DELTAS = 512
        private const val LOCAL_APP_LABEL = "Local Frame Monitor"
        private const val TAG = "MonitoringService"

        fun requestTileUpdates(context: Context) {
            val appContext = context.applicationContext
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, OverlayTileService::class.java),
                )
            } catch (_: Throwable) {
                // Ignore if tile host is unavailable on this device/OS state.
            }
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, RecordingTileService::class.java),
                )
            } catch (_: Throwable) {
                // Ignore if tile host is unavailable on this device/OS state.
            }
        }

        fun pinApp(context: Context, packageName: String?) {
            val trimmed = packageName?.trim()?.takeIf { it.isNotEmpty() }
            val intent = Intent(context, MonitoringService::class.java).apply {
                if (trimmed != null) {
                    action = ACTION_PIN_APP
                    putExtra(EXTRA_PACKAGE_NAME, trimmed)
                } else {
                    action = ACTION_UNPIN_APP
                }
            }
            try {
                context.startService(intent)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Unable to start MonitoringService for pin update", e)
            }
        }

        fun sendAction(context: Context, action: String, promoteForeground: Boolean = false) {
            val intent = Intent(context, MonitoringService::class.java).apply {
                this.action = action
                if (promoteForeground) {
                    putExtra(EXTRA_PROMOTED_FOREGROUND, true)
                }
            }
            try {
                if (promoteForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: IllegalStateException) {
                // Background start restrictions (API 26+) or ForegroundServiceStartNotAllowed
                // (API 31+, a subclass) when called while the app is not in the foreground.
                Log.w(TAG, "Unable to start MonitoringService for action $action", e)
            }
        }
    }
}
