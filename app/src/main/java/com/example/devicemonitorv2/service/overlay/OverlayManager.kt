package com.example.devicemonitorv2.service.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Context.WINDOW_SERVICE
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.data.repository.TelemetryRepository
import kotlin.math.hypot

class OverlayManager(
    private val telemetryRepository: TelemetryRepository,
    private val settingsRepository: SettingsRepository,
    private val onToggleRecording: () -> Unit = {},
    private val onTogglePin: () -> Unit = {},
    private val onLockOverlay: () -> Unit = {},
    private val onCloseOverlay: () -> Unit = {},
) {
    private var windowManager: WindowManager? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var params: WindowManager.LayoutParams? = null
    private var rootContainer: DragInterceptFrameLayout? = null
    private var prefs: SharedPreferences? = null

    private val isExpandedState = mutableStateOf(false)
    private var isLockedFlag: Boolean = false

    val isShowing: Boolean
        get() = rootContainer != null

    val isLocked: Boolean
        get() = isLockedFlag

    fun show(context: Context): Boolean {
        if (isShowing) return true
        if (!Settings.canDrawOverlays(context)) return false

        val wm = context.getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        windowManager = wm
        val preferences = context.applicationContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE,
        )
        prefs = preferences

        val owner = OverlayLifecycleOwner().apply { start() }
        val layoutParams = buildLayoutParams(preferences)
        isLockedFlag = false
        isExpandedState.value = false

        val composeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val telemetry by telemetryRepository.liveTelemetry.collectAsStateWithLifecycle()
                val controls by telemetryRepository.controlState.collectAsStateWithLifecycle()
                val activeAlert by telemetryRepository.activeAlert.collectAsStateWithLifecycle()
                val settings by settingsRepository.settings.collectAsStateWithLifecycle()
                val startedAt = controls.recordingStartedAtMillis
                val elapsedMillis = if (controls.isRecording && startedAt != null) {
                    (telemetry.timestampMillis - startedAt).coerceAtLeast(0L)
                } else {
                    0L
                }

                val selfPackageName = context.packageName
                val canPinCurrentApp = !telemetry.foregroundApp.isNullOrBlank() &&
                    telemetry.foregroundApp != selfPackageName

                OverlayHud(
                    fps = telemetry.fps,
                    onePercentLowFps = telemetry.onePercentLowFps,
                    batteryTempCelsius = telemetry.batteryTempCelsius,
                    powerWatts = telemetry.powerWatts,
                    isCharging = telemetry.isCharging,
                    batteryPercent = telemetry.batteryPercent,
                    foregroundApp = telemetry.foregroundApp,
                    pinnedPackage = controls.pinnedPackage,
                    isPinnedTargetOnScreen = telemetry.isPinnedTargetOnScreen,
                    canPinCurrentApp = canPinCurrentApp,
                    isRecording = controls.isRecording,
                    recordingElapsedMillis = elapsedMillis,
                    isLocked = controls.isOverlayLocked,
                    isExpanded = isExpandedState.value,
                    temperatureUnit = settings.temperatureUnit,
                    hudOpacity = settings.hudOpacity,
                    hudSize = settings.hudSize,
                    showPower = settings.hudShowPower,
                    showAppName = settings.hudShowAppName,
                    activeAlert = activeAlert,
                    onToggleExpanded = {
                        isExpandedState.value = !isExpandedState.value
                    },
                    onToggleRecording = onToggleRecording,
                    onTogglePin = onTogglePin,
                    onLockOverlay = onLockOverlay,
                    onCloseOverlay = onCloseOverlay,
                )
            }
        }

        val container = DragInterceptFrameLayout(context, layoutParams).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            addView(composeView)
            addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val newW = right - left
                val newH = bottom - top
                val oldW = oldRight - oldLeft
                val oldH = oldBottom - oldTop
                if (newW > oldW || newH > oldH) {
                    val (screenWidth, screenHeight) = currentScreenSize()
                    if (screenWidth > 0 && screenHeight > 0) {
                        val maxX = (screenWidth - newW).coerceAtLeast(0)
                        val maxY = (screenHeight - newH).coerceAtLeast(0)
                        if (layoutParams.x > maxX || layoutParams.y > maxY) {
                            view.post { clampToCurrentScreen() }
                        }
                    }
                }
            }
        }

        return try {
            wm.addView(container, layoutParams)
            lifecycleOwner = owner
            params = layoutParams
            rootContainer = container
            container.post { clampToCurrentScreen() }
            true
        } catch (_: Exception) {
            owner.destroy()
            windowManager = null
            prefs = null
            false
        }
    }

    fun setLocked(locked: Boolean): Boolean {
        val view = rootContainer ?: return false
        val layoutParams = params ?: return false
        isLockedFlag = locked
        if (locked) {
            isExpandedState.value = false
            layoutParams.flags = layoutParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            layoutParams.flags = layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        try {
            windowManager?.updateViewLayout(view, layoutParams)
        } catch (_: Exception) {
            // Ignore if view was concurrently detached.
        }
        return true
    }

    fun hide() {
        val view = rootContainer ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
            // Ignore if view was already detached.
        }
        lifecycleOwner?.destroy()

        rootContainer = null
        lifecycleOwner = null
        params = null
        windowManager = null
        isLockedFlag = false
        isExpandedState.value = false
    }

    fun clampToCurrentScreen() {
        val view = rootContainer ?: return
        val layoutParams = params ?: return
        val (screenWidth, screenHeight) = currentScreenSize()
        if (screenWidth <= 0 || screenHeight <= 0) return

        val maxX = (screenWidth - view.width).coerceAtLeast(0)
        val maxY = (screenHeight - view.height).coerceAtLeast(0)

        val clampedX = layoutParams.x.coerceIn(0, maxX)
        val clampedY = layoutParams.y.coerceIn(0, maxY)
        if (clampedX == layoutParams.x && clampedY == layoutParams.y) return

        layoutParams.x = clampedX
        layoutParams.y = clampedY

        try {
            windowManager?.updateViewLayout(view, layoutParams)
        } catch (_: Exception) {
            // Ignore if view was concurrently detached.
        }
    }

    private fun buildLayoutParams(preferences: SharedPreferences): WindowManager.LayoutParams {
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val savedX = preferences.getInt(KEY_OVERLAY_X, DEFAULT_X)
        val savedY = preferences.getInt(KEY_OVERLAY_Y, DEFAULT_Y)

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX.coerceAtLeast(0)
            y = savedY.coerceAtLeast(0)
        }
    }

    private fun savePosition(x: Int, y: Int) {
        prefs?.edit {
            putInt(KEY_OVERLAY_X, x)
            putInt(KEY_OVERLAY_Y, y)
        }
    }

    private fun currentScreenSize(): Pair<Int, Int> {
        val wm = windowManager ?: return 0 to 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    /**
     * Distinguishes taps (forwarded to Compose buttons inside the HUD) from drags (intercepted
     * once pointer movement exceeds [touchSlop] and translated smoothly via raw screen coords).
     */
    private inner class DragInterceptFrameLayout(
        context: Context,
        private val layoutParams: WindowManager.LayoutParams,
    ) : FrameLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var startParamX = 0
        private var startParamY = 0
        private var startTouchX = 0f
        private var startTouchY = 0f
        private var isDragging = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (isLockedFlag) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startParamX = layoutParams.x
                    startParamY = layoutParams.y
                    startTouchX = event.rawX
                    startTouchY = event.rawY
                    isDragging = false
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startTouchX
                    val dy = event.rawY - startTouchY
                    if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        isDragging = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isLockedFlag) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startParamX = layoutParams.x
                    startParamY = layoutParams.y
                    startTouchX = event.rawX
                    startTouchY = event.rawY
                    isDragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isDragging) {
                        val dx = event.rawX - startTouchX
                        val dy = event.rawY - startTouchY
                        if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                            isDragging = true
                        }
                    }
                    if (isDragging) {
                        val (screenWidth, screenHeight) = currentScreenSize()
                        val maxX = (screenWidth - width).coerceAtLeast(0)
                        val maxY = (screenHeight - height).coerceAtLeast(0)

                        val newX = startParamX + (event.rawX - startTouchX).toInt()
                        val newY = startParamY + (event.rawY - startTouchY).toInt()

                        layoutParams.x = newX.coerceIn(0, maxX)
                        layoutParams.y = newY.coerceIn(0, maxY)
                        try {
                            windowManager?.updateViewLayout(this, layoutParams)
                        } catch (_: Exception) {
                            // Ignore if view was concurrently detached.
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        isDragging = false
                        savePosition(layoutParams.x, layoutParams.y)
                        return true
                    }
                }
            }
            return super.onTouchEvent(event)
        }
    }

    companion object {
        private const val PREFS_NAME = "device_monitor_overlay"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
        private const val DEFAULT_X = 48
        private const val DEFAULT_Y = 140
    }
}
