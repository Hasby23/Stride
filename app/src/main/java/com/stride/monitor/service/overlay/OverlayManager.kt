package com.stride.monitor.service.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Context.WINDOW_SERVICE
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.input.InputManager
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.stride.monitor.data.repository.SettingsRepository
import com.stride.monitor.data.repository.TelemetryRepository
import com.stride.monitor.domain.model.FpsSource
import kotlin.math.hypot

class OverlayManager(
    private val telemetryRepository: TelemetryRepository,
    private val settingsRepository: SettingsRepository,
    private val onToggleRecording: () -> Unit = {},
    private val onTogglePin: () -> Unit = {},
    private val onLockOverlay: () -> Unit = {},
    private val onCloseOverlay: () -> Unit = {},
    private val prefsName: String = PREFS_NAME,
) {
    private var windowManager: WindowManager? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var params: WindowManager.LayoutParams? = null
    private var rootContainer: DragInterceptFrameLayout? = null
    private var prefs: SharedPreferences? = null

    // Dedicated popup window for expanded HUD controls so the pill window itself never resizes
    // or jumps vertically/horizontally when opening, closing, or locking near screen edges.
    private var controlsLifecycleOwner: OverlayLifecycleOwner? = null
    private var controlsParams: WindowManager.LayoutParams? = null
    private var controlsContainer: FrameLayout? = null
    private var controlsPositioned: Boolean = false
    private var controlsPendingReveal: Boolean = false

    private val controlsVisibleState = mutableStateOf(false)
    private val controlsExpandAboveState = mutableStateOf(false)
    private val controlsPivotXState = mutableFloatStateOf(0.5f)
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
            prefsName,
            Context.MODE_PRIVATE,
        )
        prefs = preferences

        val owner = OverlayLifecycleOwner().apply { start() }
        val layoutParams = buildPillLayoutParams(preferences)
        isLockedFlag = false
        controlsVisibleState.value = false
        controlsExpandAboveState.value = false
        controlsPivotXState.value = 0.5f
        controlsPositioned = false
        controlsPendingReveal = false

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

                OverlayHud(
                    fps = telemetry.fps,
                    batteryTempCelsius = telemetry.batteryTempCelsius,
                    powerWatts = telemetry.powerWatts,
                    isCharging = telemetry.isCharging,
                    isPlugged = telemetry.isPlugged,
                    batteryPercent = telemetry.batteryPercent,
                    foregroundApp = telemetry.foregroundApp,
                    pinnedPackage = controls.pinnedPackage,
                    isPinnedTargetOnScreen = telemetry.isPinnedTargetOnScreen,
                    isLocalFallback = telemetry.fpsSource == FpsSource.CHOREOGRAPHER,
                    isRecording = controls.isRecording,
                    isLocked = controls.isOverlayLocked,
                    temperatureUnit = settings.temperatureUnit,
                    hudOpacity = settings.hudOpacity,
                    hudSize = settings.hudSize,
                    showPower = settings.hudShowPower,
                    showAppName = settings.hudShowAppName,
                    activeAlert = activeAlert,
                    onToggleExpanded = {
                        toggleControlsPopup()
                    },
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
                if (newW == oldW && newH == oldH) return@addOnLayoutChangeListener

                var postedClamp = false
                val usable = currentUsableBounds()
                if (!usable.isEmpty) {
                    val maxX = (usable.right - newW).coerceAtLeast(usable.left)
                    val maxY = (usable.bottom - newH).coerceAtLeast(usable.top)
                    if (layoutParams.x < usable.left || layoutParams.x > maxX ||
                        layoutParams.y < usable.top || layoutParams.y > maxY
                    ) {
                        postedClamp = true
                        view.post { clampToCurrentScreen() }
                    }
                }
                if (!postedClamp && controlsContainer != null) {
                    view.post { reanchorControlsPopupIfOpen() }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setOnApplyWindowInsetsListener { view, insets ->
                    view.post { clampToCurrentScreen() }
                    insets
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
            dismissControlsPopup()
            layoutParams.flags = layoutParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            layoutParams.alpha = resolveLockedWindowAlpha(view.context)
        } else {
            layoutParams.flags = layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            layoutParams.alpha = UNLOCKED_WINDOW_ALPHA
        }
        try {
            windowManager?.updateViewLayout(view, layoutParams)
        } catch (_: Exception) {
            // Ignore if view was concurrently detached.
        }
        return true
    }

    fun hide() {
        removeControlsWindowImmediately()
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
    }

    fun clampToCurrentScreen() {
        val view = rootContainer ?: return
        val layoutParams = params ?: return
        val usable = currentUsableBounds()
        if (usable.isEmpty) return

        val maxX = (usable.right - view.width).coerceAtLeast(usable.left)
        val maxY = (usable.bottom - view.height).coerceAtLeast(usable.top)

        val clampedX = layoutParams.x.coerceIn(usable.left, maxX)
        val clampedY = layoutParams.y.coerceIn(usable.top, maxY)
        if (clampedX != layoutParams.x || clampedY != layoutParams.y) {
            layoutParams.x = clampedX
            layoutParams.y = clampedY
            try {
                windowManager?.updateViewLayout(view, layoutParams)
            } catch (_: Exception) {
                // Ignore if view was concurrently detached.
            }
        }

        // Re-anchor popup if open when screen geometry/orientation/insets change.
        reanchorControlsPopupIfOpen()
    }

    internal fun getPillScreenRect(): Rect? {
        val view = rootContainer ?: return null
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    internal fun getControlsScreenRect(): Rect? {
        val view = controlsContainer ?: return null
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    internal fun isControlsVisible(): Boolean =
        controlsContainer != null && controlsVisibleState.value

    internal fun isControlsAttached(): Boolean = controlsContainer != null

    internal fun getUsableBoundsForTest(): Rect = currentUsableBounds()

    internal fun moveToScreenPosition(x: Int, y: Int) {
        val view = rootContainer ?: return
        val layoutParams = params ?: return
        val usable = currentUsableBounds()
        if (usable.isEmpty) return

        val maxX = (usable.right - view.width).coerceAtLeast(usable.left)
        val maxY = (usable.bottom - view.height).coerceAtLeast(usable.top)
        layoutParams.x = x.coerceIn(usable.left, maxX)
        layoutParams.y = y.coerceIn(usable.top, maxY)
        try {
            windowManager?.updateViewLayout(view, layoutParams)
        } catch (_: Exception) {
            return
        }
        reanchorControlsPopupIfOpen()
    }

    private fun reanchorControlsPopupIfOpen() {
        val popup = controlsContainer ?: return
        if (popup.width > 0 && popup.height > 0) {
            positionControlsWindow(popup, popup.width, popup.height)
        }
    }

    private fun toggleControlsPopup() {
        if (isLockedFlag) return
        if (controlsContainer != null &&
            (controlsVisibleState.value || controlsPendingReveal || !controlsPositioned)
        ) {
            dismissControlsPopup()
        } else {
            showControlsPopup()
        }
    }

    private fun showControlsPopup() {
        val pillView = rootContainer ?: return
        val wm = windowManager ?: return

        // If popup is already attached (e.g. reversing mid-exit animation), reuse it smoothly
        // and always flush the cleared FLAG_NOT_TOUCHABLE back to WindowManager.
        val existingPopup = controlsContainer
        val existingParams = controlsParams
        if (existingPopup != null && existingParams != null) {
            val updatedFlags = existingParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            val flagsChanged = existingParams.flags != updatedFlags
            existingParams.flags = updatedFlags
            if (existingPopup.width > 0 && existingPopup.height > 0) {
                positionControlsWindow(
                    popupView = existingPopup,
                    controlsW = existingPopup.width,
                    controlsH = existingPopup.height,
                    forceLayoutUpdate = flagsChanged,
                )
            } else if (flagsChanged) {
                try {
                    wm.updateViewLayout(existingPopup, existingParams)
                } catch (_: Exception) {
                }
            }
            if (controlsPositioned) {
                controlsPendingReveal = false
                controlsVisibleState.value = true
            }
            return
        }

        val context = pillView.context
        val popupOwner = OverlayLifecycleOwner().apply { start() }
        val popupParams = buildControlsLayoutParams()
        controlsPositioned = false
        controlsPendingReveal = false
        controlsVisibleState.value = false

        val popupCompose = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(popupOwner)
            setViewTreeSavedStateRegistryOwner(popupOwner)
            setViewTreeViewModelStoreOwner(popupOwner)
            setContent {
                val telemetry by telemetryRepository.liveTelemetry.collectAsStateWithLifecycle()
                val controls by telemetryRepository.controlState.collectAsStateWithLifecycle()
                val settings by settingsRepository.settings.collectAsStateWithLifecycle()
                val elapsedMillis = controls.recordingElapsedMillis(telemetry)
                val selfPackageName = context.packageName
                val canPinCurrentApp = !telemetry.foregroundApp.isNullOrBlank() &&
                    telemetry.foregroundApp != selfPackageName

                OverlayHudControlsPopup(
                    isVisible = controlsVisibleState.value,
                    expandAbove = controlsExpandAboveState.value,
                    pivotFractionX = controlsPivotXState.value,
                    onePercentLowFps = telemetry.onePercentLowFps,
                    pinnedPackage = controls.pinnedPackage,
                    isPinnedTargetOnScreen = telemetry.isPinnedTargetOnScreen,
                    isLocalFallback = telemetry.fpsSource == FpsSource.CHOREOGRAPHER,
                    canPinCurrentApp = canPinCurrentApp,
                    isRecording = controls.isRecording,
                    recordingElapsedMillis = elapsedMillis,
                    hudOpacity = settings.hudOpacity,
                    hudSize = settings.hudSize,
                    onToggleRecording = onToggleRecording,
                    onTogglePin = onTogglePin,
                    onLockOverlay = onLockOverlay,
                    onCloseOverlay = onCloseOverlay,
                    onExitFinished = {
                        if (!controlsVisibleState.value) {
                            removeControlsWindowImmediately()
                        }
                    },
                )
            }
        }

        val popupContainer = FrameLayout(context).apply {
            setViewTreeLifecycleOwner(popupOwner)
            setViewTreeSavedStateRegistryOwner(popupOwner)
            setViewTreeViewModelStoreOwner(popupOwner)
            addView(popupCompose)
            addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val newW = right - left
                val newH = bottom - top
                val oldW = oldRight - oldLeft
                val oldH = oldBottom - oldTop
                if (newW <= 0 || newH <= 0) return@addOnLayoutChangeListener
                if (!controlsPositioned || newW != oldW || newH != oldH) {
                    // Always post updateViewLayout() outside ViewRootImpl.performLayout() so
                    // WindowManager reliably schedules relayoutWindow() with the new (x, y).
                    view.post {
                        if (controlsContainer === view && view.width > 0 && view.height > 0) {
                            positionControlsWindow(view, view.width, view.height)
                        }
                    }
                }
            }
        }

        try {
            wm.addView(popupContainer, popupParams)
            controlsLifecycleOwner = popupOwner
            controlsParams = popupParams
            controlsContainer = popupContainer
        } catch (_: Exception) {
            popupOwner.destroy()
        }
    }

    private fun positionControlsWindow(
        popupView: android.view.View,
        controlsW: Int,
        controlsH: Int,
        forceLayoutUpdate: Boolean = false,
    ) {
        if (popupView !== controlsContainer) return
        val pillView = rootContainer ?: return
        val pillParams = params ?: return
        val popupParams = controlsParams ?: return
        val usable = currentUsableBounds()
        if (usable.isEmpty) return

        val density = pillView.resources.displayMetrics.density
        val gapPx = (CONTROLS_GAP_DP * density).toInt()
        val bottomMarginPx = (CONTROLS_BOTTOM_SAFETY_MARGIN_DP * density).toInt()

        // Anchor against the pill's actual on-screen coordinates (not just requested params)
        // so the popup never overlaps the pill even if the window manager nudged it slightly.
        val pillLoc = IntArray(2)
        val (actualPillX, actualPillY) = if (
            pillView.isAttachedToWindow && pillView.width > 0 && pillView.height > 0
        ) {
            pillView.getLocationOnScreen(pillLoc)
            pillLoc[0] to pillLoc[1]
        } else {
            pillParams.x to pillParams.y
        }

        val placement = computeControlsPopupPlacement(
            pillX = actualPillX,
            pillY = actualPillY,
            pillWidth = pillView.width,
            pillHeight = pillView.height,
            controlsWidth = controlsW,
            controlsHeight = controlsH,
            boundsLeft = usable.left,
            boundsTop = usable.top,
            boundsRight = usable.right,
            boundsBottom = usable.bottom,
            gapPx = gapPx,
            bottomSafetyMarginPx = bottomMarginPx,
        )

        controlsExpandAboveState.value = placement.expandAbove
        controlsPivotXState.value = placement.pivotFractionX

        val needsLayoutUpdate = forceLayoutUpdate ||
            !controlsPositioned ||
            popupParams.x != placement.x ||
            popupParams.y != placement.y ||
            popupParams.alpha != UNLOCKED_WINDOW_ALPHA

        if (needsLayoutUpdate) {
            popupParams.x = placement.x
            popupParams.y = placement.y
            popupParams.alpha = UNLOCKED_WINDOW_ALPHA
            try {
                windowManager?.updateViewLayout(popupView, popupParams)
            } catch (_: Exception) {
                return
            }
        }

        if (!controlsPositioned) {
            controlsPositioned = true
            controlsPendingReveal = true
            // Start the scale/fade-in after the positioned layout update has been dispatched
            // so the popup never flashes for even a single frame at (0, 0).
            popupView.post {
                if (controlsContainer === popupView && controlsPendingReveal && !isLockedFlag) {
                    controlsPendingReveal = false
                    controlsVisibleState.value = true
                }
            }
        }
    }

    private fun dismissControlsPopup() {
        val popupView = controlsContainer ?: return
        if (!controlsPositioned || !controlsVisibleState.value) {
            // Popup has not started its visible reveal yet (still measuring or waiting on
            // the posted reveal Runnable). Remove immediately so it can neither leak invisibly
            // nor materialize mid-drag/lock.
            removeControlsWindowImmediately()
            return
        }
        // Always make the dismissing popup non-touchable immediately so taps pass through to
        // underlying apps and cannot trigger ghost clicks on fading buttons.
        controlsParams?.let { lp ->
            val updatedFlags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (lp.flags != updatedFlags) {
                lp.flags = updatedFlags
                try {
                    windowManager?.updateViewLayout(popupView, lp)
                } catch (_: Exception) {
                }
            }
        }
        controlsVisibleState.value = false
    }

    private fun removeControlsWindowImmediately() {
        val popupView = controlsContainer
        controlsContainer = null
        controlsParams = null
        controlsPositioned = false
        controlsPendingReveal = false
        controlsVisibleState.value = false
        if (popupView != null) {
            try {
                windowManager?.removeView(popupView)
            } catch (_: Exception) {
                // Ignore if already detached.
            }
        }
        controlsLifecycleOwner?.destroy()
        controlsLifecycleOwner = null
    }

    private fun buildBaseOverlayParams(): WindowManager.LayoutParams {
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Raw screen coordinates (event.rawX) always increase left-to-right even in RTL locales.
            @SuppressLint("RtlHardcoded")
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Opt out of WindowManager's implicit system-bar offset and clamping so (x, y)
                // match raw screen coordinates 1:1 while we clamp explicitly to currentUsableBounds().
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun buildPillLayoutParams(preferences: SharedPreferences): WindowManager.LayoutParams {
        val savedX = preferences.getInt(KEY_OVERLAY_X, DEFAULT_X)
        val savedY = preferences.getInt(KEY_OVERLAY_Y, DEFAULT_Y)

        return buildBaseOverlayParams().apply {
            alpha = UNLOCKED_WINDOW_ALPHA
            x = savedX.coerceAtLeast(0)
            y = savedY.coerceAtLeast(0)
        }
    }

    private fun buildControlsLayoutParams(): WindowManager.LayoutParams {
        return buildBaseOverlayParams().apply {
            // Keep invisible during the single measurement frame so placement is exact before showing.
            alpha = 0f
            x = 0
            y = 0
        }
    }

    private fun resolveLockedWindowAlpha(context: Context): Float {
        val maxOpacity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
            }.getOrNull()
        } else {
            null
        }
        return computeLockedWindowAlpha(maxOpacity)
    }

    private fun savePosition(x: Int, y: Int) {
        prefs?.edit {
            putInt(KEY_OVERLAY_X, x)
            putInt(KEY_OVERLAY_Y, y)
        }
    }

    private fun currentUsableBounds(): Rect {
        val wm = windowManager ?: return Rect()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val full = metrics.bounds
            // Always query currentWindowMetrics.windowInsets (full display coordinates) rather
            // than rootContainer.rootWindowInsets, which is cropped to the pill's small rect.
            val insetTypes = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            val insets = metrics.windowInsets.getInsets(insetTypes)
            val left = (full.left + insets.left).coerceAtMost(full.right)
            val top = (full.top + insets.top).coerceAtMost(full.bottom)
            val right = (full.right - insets.right).coerceAtLeast(left)
            val bottom = (full.bottom - insets.bottom).coerceAtLeast(top)
            Rect(left, top, right, bottom)
        } else {
            // On API 24–29, getMetrics() returns the usable display area excluding the
            // system navigation bar, avoiding bottom-edge popup overlap on 3-button nav phones.
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getMetrics(metrics)
            Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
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
        private var activePointerId = MotionEvent.INVALID_POINTER_ID
        private var startParamX = 0
        private var startParamY = 0
        private var startTouchX = 0f
        private var startTouchY = 0f
        private var isDragging = false

        private fun pointerRawX(event: MotionEvent, pointerIndex: Int): Float {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.getRawX(pointerIndex)
            } else {
                (event.rawX - event.x) + event.getX(pointerIndex)
            }
        }

        private fun pointerRawY(event: MotionEvent, pointerIndex: Int): Float {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.getRawY(pointerIndex)
            } else {
                (event.rawY - event.y) + event.getY(pointerIndex)
            }
        }

        private fun anchorToPointer(event: MotionEvent, pointerIndex: Int) {
            activePointerId = event.getPointerId(pointerIndex)
            if (isAttachedToWindow && width > 0 && height > 0) {
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                layoutParams.x = loc[0]
                layoutParams.y = loc[1]
            }
            startParamX = layoutParams.x
            startParamY = layoutParams.y
            startTouchX = pointerRawX(event, pointerIndex)
            startTouchY = pointerRawY(event, pointerIndex)
        }

        private fun handlePointerUp(event: MotionEvent) {
            val liftedIndex = event.actionIndex
            val liftedId = event.getPointerId(liftedIndex)
            if (liftedId != activePointerId) return

            val newIndex = if (liftedIndex == 0) 1 else 0
            if (newIndex < event.pointerCount) {
                anchorToPointer(event, newIndex)
            } else {
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (isLockedFlag) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anchorToPointer(event, 0)
                    isDragging = false
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val pointerIndex = event.findPointerIndex(activePointerId)
                    if (pointerIndex < 0) return false
                    val dx = pointerRawX(event, pointerIndex) - startTouchX
                    val dy = pointerRawY(event, pointerIndex) - startTouchY
                    if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        isDragging = true
                        dismissControlsPopup()
                        return true
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    handlePointerUp(event)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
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
                    anchorToPointer(event, 0)
                    isDragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val pointerIndex = event.findPointerIndex(activePointerId)
                    if (pointerIndex < 0) return false
                    val rawX = pointerRawX(event, pointerIndex)
                    val rawY = pointerRawY(event, pointerIndex)
                    if (!isDragging) {
                        val dx = rawX - startTouchX
                        val dy = rawY - startTouchY
                        if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                            isDragging = true
                            dismissControlsPopup()
                        }
                    }
                    if (isDragging) {
                        val usable = currentUsableBounds()
                        if (!usable.isEmpty) {
                            val maxX = (usable.right - width).coerceAtLeast(usable.left)
                            val maxY = (usable.bottom - height).coerceAtLeast(usable.top)

                            val newX = startParamX + (rawX - startTouchX).toInt()
                            val newY = startParamY + (rawY - startTouchY).toInt()

                            layoutParams.x = newX.coerceIn(usable.left, maxX)
                            layoutParams.y = newY.coerceIn(usable.top, maxY)
                            try {
                                windowManager?.updateViewLayout(this, layoutParams)
                            } catch (_: Exception) {
                                // Ignore if view was concurrently detached.
                            }
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    handlePointerUp(event)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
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

    internal data class ControlsPopupPlacement(
        val x: Int,
        val y: Int,
        val expandAbove: Boolean,
        val pivotFractionX: Float,
    )

    companion object {
        private const val PREFS_NAME = "stride_overlay"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
        private const val DEFAULT_X = 48
        private const val DEFAULT_Y = 140
        private const val UNLOCKED_WINDOW_ALPHA = 1.0f
        private const val LOCKED_WINDOW_ALPHA = 0.78f
        private const val DEFAULT_MAX_OBSCURING_OPACITY = 0.8f
        private const val TOUCH_THROUGH_EPSILON = 0.02f
        private const val MIN_LOCKED_WINDOW_ALPHA = 0.05f
        private const val CONTROLS_GAP_DP = 4f
        private const val CONTROLS_BOTTOM_SAFETY_MARGIN_DP = 4f

        /**
         * Places the detached controls popup directly below the HUD pill when there is enough
         * room, or directly above it when near the bottom edge, while computing the horizontal
         * transform pivot aligned with the pill center so the popup springs cleanly out of it.
         */
        internal fun computeControlsPopupPlacement(
            pillX: Int,
            pillY: Int,
            pillWidth: Int,
            pillHeight: Int,
            controlsWidth: Int,
            controlsHeight: Int,
            screenWidth: Int,
            screenHeight: Int,
            gapPx: Int,
            bottomSafetyMarginPx: Int = 0,
        ): ControlsPopupPlacement = computeControlsPopupPlacement(
            pillX = pillX,
            pillY = pillY,
            pillWidth = pillWidth,
            pillHeight = pillHeight,
            controlsWidth = controlsWidth,
            controlsHeight = controlsHeight,
            boundsLeft = 0,
            boundsTop = 0,
            boundsRight = screenWidth,
            boundsBottom = screenHeight,
            gapPx = gapPx,
            bottomSafetyMarginPx = bottomSafetyMarginPx,
        )

        internal fun computeControlsPopupPlacement(
            pillX: Int,
            pillY: Int,
            pillWidth: Int,
            pillHeight: Int,
            controlsWidth: Int,
            controlsHeight: Int,
            boundsLeft: Int,
            boundsTop: Int,
            boundsRight: Int,
            boundsBottom: Int,
            gapPx: Int,
            bottomSafetyMarginPx: Int = 0,
        ): ControlsPopupPlacement {
            val maxX = (boundsRight - controlsWidth).coerceAtLeast(boundsLeft)
            val maxY = (boundsBottom - controlsHeight).coerceAtLeast(boundsTop)

            val spaceBelow = (boundsBottom - (pillY + pillHeight + gapPx + bottomSafetyMarginPx)).coerceAtLeast(0)
            val spaceAbove = (pillY - gapPx - boundsTop).coerceAtLeast(0)
            val expandAbove = controlsHeight > spaceBelow && spaceAbove >= spaceBelow

            val rawY = if (expandAbove) {
                pillY - gapPx - controlsHeight
            } else {
                pillY + pillHeight + gapPx
            }
            val boundsCenterX = boundsLeft + (boundsRight - boundsLeft) / 2
            val alignEnd = (pillX + pillWidth / 2) > boundsCenterX
            val rawX = if (alignEnd) {
                pillX + pillWidth - controlsWidth
            } else {
                pillX
            }

            val x = rawX.coerceIn(boundsLeft, maxX)
            val y = rawY.coerceIn(boundsTop, maxY)
            val pillCenterX = pillX + pillWidth * 0.5f
            val pivotX = if (controlsWidth > 0) {
                ((pillCenterX - x) / controlsWidth.toFloat()).coerceIn(0.05f, 0.95f)
            } else {
                0.5f
            }

            return ControlsPopupPlacement(
                x = x,
                y = y,
                expandAbove = expandAbove,
                pivotFractionX = pivotX,
            )
        }

        /**
         * Returns a `WindowManager.LayoutParams.alpha` value strictly within Android 12+'s
         * `InputManager.getMaximumObscuringOpacityForTouch()` limit so `FLAG_NOT_TOUCHABLE`
         * passes touches through to underlying apps instead of being dropped as untrusted.
         */
        internal fun computeLockedWindowAlpha(maxObscuringOpacity: Float?): Float {
            val limit = maxObscuringOpacity
                ?.takeIf { it.isFinite() && it > 0f }
                ?: DEFAULT_MAX_OBSCURING_OPACITY
            val safeUnderLimit = (limit - TOUCH_THROUGH_EPSILON).coerceAtLeast(MIN_LOCKED_WINDOW_ALPHA)
            return minOf(LOCKED_WINDOW_ALPHA, safeUnderLimit).coerceAtMost(limit)
        }
    }
}
