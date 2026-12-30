package com.stride.monitor

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.stride.monitor.data.repository.SettingsRepository
import com.stride.monitor.data.repository.TelemetryRepository
import com.stride.monitor.domain.model.AppThemeMode
import com.stride.monitor.domain.model.FpsSource
import com.stride.monitor.domain.model.HistoryPageSizeOption
import com.stride.monitor.domain.model.HudSizeOption
import com.stride.monitor.domain.model.MonitoringControlState
import com.stride.monitor.domain.model.SamplingIntervalOption
import com.stride.monitor.domain.model.ShizukuState
import com.stride.monitor.domain.model.TelemetryAlert
import com.stride.monitor.domain.model.TelemetrySnapshot
import com.stride.monitor.domain.model.TemperatureUnit
import com.stride.monitor.domain.model.UserSettings
import com.stride.monitor.service.overlay.OverlayManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * End-to-end on-device HUD overlay test exercising real `WindowManager` windows, real touch
 * taps and drags via `UiAutomation`, edge/corner placement (Top, Bottom, Left, Right, Corners,
 * Center), and controls clicks in both Portrait and Landscape orientations.
 */
@RunWith(AndroidJUnit4::class)
class OverlayHudInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val uiAutomation = instrumentation.uiAutomation
    private val targetContext: Context
        get() = instrumentation.targetContext

    private lateinit var telemetryRepo: FakeHudTelemetryRepository
    private lateinit var settingsRepo: FakeHudSettingsRepository
    private lateinit var overlayManager: OverlayManager
    private var scenario: ActivityScenario<MainActivity>? = null

    private val recordClicks = AtomicInteger(0)
    private val pinClicks = AtomicInteger(0)
    private val lockClicks = AtomicInteger(0)
    private val closeClicks = AtomicInteger(0)

    @Before
    fun setUp() {
        ensureAccessibilityWindowsEnabled()
        ensureOverlayPermissionGranted()

        targetContext.deleteSharedPreferences(TEST_OVERLAY_PREFS)
        telemetryRepo = FakeHudTelemetryRepository()
        settingsRepo = FakeHudSettingsRepository()

        overlayManager = OverlayManager(
            telemetryRepository = telemetryRepo,
            settingsRepository = settingsRepo,
            onToggleRecording = {
                recordClicks.incrementAndGet()
                val next = !telemetryRepo.controlState.value.isRecording
                telemetryRepo.setRecordingState(
                    recording = next,
                    startedAtMillis = if (next) 10_000L else null,
                    startedElapsedMillis = if (next) 10_000L else null,
                )
            },
            onTogglePin = {
                pinClicks.incrementAndGet()
                val nextPin = if (telemetryRepo.controlState.value.pinnedPackage == null) {
                    "com.example.game"
                } else {
                    null
                }
                telemetryRepo.setPinnedPackage(nextPin)
            },
            onLockOverlay = {
                lockClicks.incrementAndGet()
            },
            onCloseOverlay = {
                closeClicks.incrementAndGet()
            },
            prefsName = TEST_OVERLAY_PREFS,
        )

        scenario = ActivityScenario.launch(MainActivity::class.java)
        SystemClock.sleep(600L)
    }

    @After
    fun tearDown() {
        runOnMainSync {
            overlayManager.hide()
        }
        scenario?.onActivity { activity ->
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        scenario?.close()
        scenario = null
        targetContext.deleteSharedPreferences(TEST_OVERLAY_PREFS)
    }

    @Test
    fun portrait_allEdgesAndCorners_clickingHudOpensControlsWithoutOverlap() {
        setOrientationAndWait(landscape = false)
        showOverlayAndWaitForLayout()
        verifyNinePositionsSweep(orientationLabel = "Portrait")
    }

    @Test
    fun landscape_allEdgesAndCorners_clickingHudOpensControlsWithoutOverlap() {
        setOrientationAndWait(landscape = true)
        showOverlayAndWaitForLayout()
        verifyNinePositionsSweep(orientationLabel = "Landscape")
    }

    @Test
    fun portrait_realTouchDragToEdgesAndClick_opensControlsOnCorrectSideWithoutStacking() {
        setOrientationAndWait(landscape = false)
        showOverlayAndWaitForLayout()

        val usable = readUsableBounds()

        // 1. Real drag all the way down past the very bottom edge (gesture bar area).
        val pillStart = waitForPillRect()
        injectDrag(
            startX = pillStart.exactCenterX(),
            startY = pillStart.exactCenterY(),
            endX = usable.exactCenterX(),
            endY = usable.bottom + 300f,
        )
        SystemClock.sleep(250L)

        val pillAtBottom = waitForPillRect()
        assertTrue(
            "Expected pill dragged near bottom of usable bounds ($usable), got $pillAtBottom",
            pillAtBottom.bottom >= usable.bottom - 40,
        )
        verifyTapOpenAndCloseAtCurrentPosition(
            label = "Portrait dragged-bottom",
            usable = usable,
            expectAbove = true,
            expectBelow = false,
        )

        // 2. Real drag all the way up past the very top edge.
        val pillBeforeTopDrag = waitForPillRect()
        injectDrag(
            startX = pillBeforeTopDrag.exactCenterX(),
            startY = pillBeforeTopDrag.exactCenterY(),
            endX = usable.exactCenterX(),
            endY = (usable.top - 250).coerceAtLeast(0).toFloat(),
        )
        SystemClock.sleep(250L)

        val pillAtTop = waitForPillRect()
        assertTrue(
            "Expected pill dragged near top of usable bounds ($usable), got $pillAtTop",
            pillAtTop.top <= usable.top + 40,
        )
        verifyTapOpenAndCloseAtCurrentPosition(
            label = "Portrait dragged-top",
            usable = usable,
            expectAbove = false,
            expectBelow = true,
        )

        // 3. Real drag to very right edge.
        val pillBeforeRightDrag = waitForPillRect()
        injectDrag(
            startX = pillBeforeRightDrag.exactCenterX(),
            startY = pillBeforeRightDrag.exactCenterY(),
            endX = usable.right + 200f,
            endY = usable.exactCenterY(),
        )
        SystemClock.sleep(250L)
        verifyTapOpenAndCloseAtCurrentPosition(
            label = "Portrait dragged-right",
            usable = usable,
            expectAbove = false,
            expectBelow = false,
        )

        // 4. Real drag to very left edge.
        val pillBeforeLeftDrag = waitForPillRect()
        injectDrag(
            startX = pillBeforeLeftDrag.exactCenterX(),
            startY = pillBeforeLeftDrag.exactCenterY(),
            endX = (usable.left - 200).coerceAtLeast(0).toFloat(),
            endY = usable.exactCenterY(),
        )
        SystemClock.sleep(250L)
        verifyTapOpenAndCloseAtCurrentPosition(
            label = "Portrait dragged-left",
            usable = usable,
            expectAbove = false,
            expectBelow = false,
        )
    }

    @Test
    fun hudControlsButtons_recordPinLockAndHide_respondToClicksInPortraitAndLandscape() {
        for (landscape in listOf(false, true)) {
            val tag = if (landscape) "Landscape" else "Portrait"
            setOrientationAndWait(landscape = landscape)
            if (!overlayManager.isShowing) {
                showOverlayAndWaitForLayout()
            } else {
                runOnMainSync { overlayManager.clampToCurrentScreen() }
                SystemClock.sleep(250L)
            }

            // Place pill in upper-middle so controls open reliably below with full visibility.
            val usable = readUsableBounds()
            runOnMainSync {
                overlayManager.moveToScreenPosition(usable.centerX(), usable.top + 80)
            }
            SystemClock.sleep(250L)

            val pill = waitForPillRect()
            injectTap(pill.exactCenterX(), pill.exactCenterY())
            val popup = waitForControlsPopupSettled()
            assertFalse("$tag: Popup $popup overlapped pill $pill", Rect.intersects(pill, popup))

            // 1. Click Record -> toggles to Stop.
            val recordBefore = recordClicks.get()
            tapControlChip("Record", popup, "$tag Record")
            assertTrue(
                "$tag: Clicking Record chip did not invoke onToggleRecording",
                waitUntil(2_000L) { recordClicks.get() == recordBefore + 1 },
            )
            // Click Stop -> toggles back to Record.
            tapControlChip("Stop", waitForControlsPopupSettled(), "$tag Stop")
            assertTrue(
                "$tag: Clicking Stop chip did not invoke onToggleRecording",
                waitUntil(2_000L) { recordClicks.get() == recordBefore + 2 },
            )

            // 2. Click Pin -> toggles to Unpin -> click Unpin.
            val pinBefore = pinClicks.get()
            tapControlChip("Pin", waitForControlsPopupSettled(), "$tag Pin")
            assertTrue(
                "$tag: Clicking Pin chip did not invoke onTogglePin",
                waitUntil(2_000L) { pinClicks.get() == pinBefore + 1 },
            )
            tapControlChip("Unpin", waitForControlsPopupSettled(), "$tag Unpin")
            assertTrue(
                "$tag: Clicking Unpin chip did not invoke onTogglePin",
                waitUntil(2_000L) { pinClicks.get() == pinBefore + 2 },
            )

            // 3. Move pill to the VERY BOTTOM, open popup, click Lock -> verify popup dismisses
            //    and pill remains pinned to the exact same bottom screen rect (no jump) + non-clickable.
            injectTap(waitForPillRect().exactCenterX(), waitForPillRect().exactCenterY())
            assertTrue(waitUntil(1_500L) { !overlayManager.isControlsAttached() })

            runOnMainSync {
                overlayManager.moveToScreenPosition(usable.centerX(), usable.bottom + 500)
            }
            SystemClock.sleep(250L)
            val bottomPillBeforeLock = waitForPillRect()
            injectTap(bottomPillBeforeLock.exactCenterX(), bottomPillBeforeLock.exactCenterY())
            val bottomPopup = waitForControlsPopupSettled()
            assertTrue(
                "$tag: At bottom before Lock, popup $bottomPopup must be ABOVE pill $bottomPillBeforeLock",
                bottomPopup.bottom <= bottomPillBeforeLock.top,
            )

            val lockBefore = lockClicks.get()
            tapControlChip("Lock", bottomPopup, "$tag Lock")
            assertTrue(
                "$tag: Clicking Lock chip did not invoke onLockOverlay",
                waitUntil(2_000L) { lockClicks.get() == lockBefore + 1 },
            )
            runOnMainSync {
                telemetryRepo.setOverlayLocked(true)
                overlayManager.setLocked(true)
            }
            assertTrue(
                "$tag: Controls popup did not detach after Lock",
                waitUntil(1_500L) { !overlayManager.isControlsAttached() },
            )
            SystemClock.sleep(150L)
            val bottomPillAfterLock = waitForPillRect()
            assertEquals(
                "$tag: Pill jumped vertically/horizontally after locking at bottom",
                bottomPillBeforeLock.top,
                bottomPillAfterLock.top,
            )

            // Tapping a locked pill must NOT reopen controls.
            injectTap(bottomPillAfterLock.exactCenterX(), bottomPillAfterLock.exactCenterY())
            SystemClock.sleep(300L)
            assertFalse("$tag: Locked pill reopened controls on tap", overlayManager.isControlsAttached())

            // 4. Unlock, open popup, and click Hide.
            runOnMainSync {
                telemetryRepo.setOverlayLocked(false)
                overlayManager.setLocked(false)
            }
            SystemClock.sleep(150L)
            val unlockedPill = waitForPillRect()
            injectTap(unlockedPill.exactCenterX(), unlockedPill.exactCenterY())
            val reopenedPopup = waitForControlsPopupSettled()

            val closeBefore = closeClicks.get()
            tapControlChip("Hide", reopenedPopup, "$tag Hide")
            assertTrue(
                "$tag: Clicking Hide chip did not invoke onCloseOverlay",
                waitUntil(2_000L) { closeClicks.get() == closeBefore + 1 },
            )
            // Dismiss popup before switching orientation.
            injectTap(unlockedPill.exactCenterX(), unlockedPill.exactCenterY())
            assertTrue(waitUntil(1_500L) { !overlayManager.isControlsAttached() })
        }
    }

    private fun verifyNinePositionsSweep(orientationLabel: String) {
        val usable = readUsableBounds()
        val midX = usable.centerX()
        val midY = usable.centerY()
        val farLeft = -500
        val farRight = usable.right + 500
        val farTop = -500
        val farBottom = usable.bottom + 500

        data class PositionCase(
            val name: String,
            val targetX: Int,
            val targetY: Int,
            val expectAbove: Boolean = false,
            val expectBelow: Boolean = false,
        )

        val cases = listOf(
            PositionCase("Top-Left", farLeft, farTop, expectBelow = true),
            PositionCase("Top-Center", midX, farTop, expectBelow = true),
            PositionCase("Top-Right", farRight, farTop, expectBelow = true),
            PositionCase("Middle-Left", farLeft, midY),
            PositionCase("Center", midX, midY),
            PositionCase("Middle-Right", farRight, midY),
            PositionCase("Bottom-Left", farLeft, farBottom, expectAbove = true),
            PositionCase("Bottom-Center", midX, farBottom, expectAbove = true),
            PositionCase("Bottom-Right", farRight, farBottom, expectAbove = true),
        )

        for (case in cases) {
            runOnMainSync {
                overlayManager.moveToScreenPosition(case.targetX, case.targetY)
            }
            SystemClock.sleep(220L)
            verifyTapOpenAndCloseAtCurrentPosition(
                label = "$orientationLabel ${case.name}",
                usable = usable,
                expectAbove = case.expectAbove,
                expectBelow = case.expectBelow,
            )
        }
    }

    private fun verifyTapOpenAndCloseAtCurrentPosition(
        label: String,
        usable: Rect,
        expectAbove: Boolean,
        expectBelow: Boolean,
    ) {
        val pillBefore = waitForPillRect()
        assertFalse("$label: Expected popup closed before tap", overlayManager.isControlsAttached())

        injectTap(pillBefore.exactCenterX(), pillBefore.exactCenterY())
        val popupRect = waitForControlsPopupSettled()
        val pillAfterOpen = waitForPillRect()

        Log.i(TAG, "$label -> usable=$usable pill=$pillAfterOpen popup=$popupRect")

        assertEquals("$label: Pill X shifted when opening popup", pillBefore.left, pillAfterOpen.left)
        assertEquals("$label: Pill Y shifted when opening popup", pillBefore.top, pillAfterOpen.top)
        assertFalse(
            "$label: Controls popup $popupRect overlapped/stacked on pill $pillAfterOpen",
            Rect.intersects(pillAfterOpen, popupRect),
        )

        if (expectAbove) {
            assertTrue(
                "$label: Expected controls popup $popupRect ABOVE pill $pillAfterOpen",
                popupRect.bottom <= pillAfterOpen.top,
            )
        }
        if (expectBelow) {
            assertTrue(
                "$label: Expected controls popup $popupRect BELOW pill $pillAfterOpen",
                popupRect.top >= pillAfterOpen.bottom,
            )
        }

        val tol = 2
        assertTrue(
            "$label: Pill $pillAfterOpen outside usable bounds $usable",
            pillAfterOpen.left >= usable.left - tol &&
                pillAfterOpen.top >= usable.top - tol &&
                pillAfterOpen.right <= usable.right + tol &&
                pillAfterOpen.bottom <= usable.bottom + tol,
        )
        assertTrue(
            "$label: Popup $popupRect outside usable bounds $usable",
            popupRect.left >= usable.left - tol &&
                popupRect.top >= usable.top - tol &&
                popupRect.right <= usable.right + tol &&
                popupRect.bottom <= usable.bottom + tol,
        )

        // Tap pill again to dismiss popup cleanly without moving the pill.
        injectTap(pillAfterOpen.exactCenterX(), pillAfterOpen.exactCenterY())
        assertTrue(
            "$label: Popup did not dismiss after second tap on pill",
            waitUntil(1_500L) { !overlayManager.isControlsAttached() },
        )
        val pillAfterClose = waitForPillRect()
        assertEquals("$label: Pill X shifted when closing popup", pillBefore.left, pillAfterClose.left)
        assertEquals("$label: Pill Y shifted when closing popup", pillBefore.top, pillAfterClose.top)
    }

    private fun tapControlChip(
        labelPrefix: String,
        popupBounds: Rect,
        debugLabel: String,
    ) {
        var chipRect: Rect? = null
        waitUntil(2_000L) {
            chipRect = findNodeBoundsInPopup(labelPrefix, popupBounds)
            chipRect != null
        }
        val target = chipRect
        assertNotNull("$debugLabel: Could not locate '$labelPrefix' chip inside popup $popupBounds", target)
        injectTap(target!!.exactCenterX(), target.exactCenterY())
    }

    private fun findNodeBoundsInPopup(
        labelPrefix: String,
        popupBounds: Rect,
    ): Rect? {
        val windows = uiAutomation.windows
        for (window in windows) {
            val root = window.root ?: continue
            val match = findNodeRecursive(root, labelPrefix, popupBounds)
            if (match != null) return match
        }
        return null
    }

    private fun findNodeRecursive(
        node: AccessibilityNodeInfo,
        labelPrefix: String,
        popupBounds: Rect,
    ): Rect? {
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if (text.startsWith(labelPrefix, ignoreCase = true) ||
            desc.startsWith(labelPrefix, ignoreCase = true)
        ) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty && Rect.intersects(rect, popupBounds)) {
                return rect
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeRecursive(child, labelPrefix, popupBounds)
            if (found != null) return found
        }
        return null
    }

    private fun showOverlayAndWaitForLayout() {
        var shown = false
        runOnMainSync {
            telemetryRepo.setOverlayActive(true)
            shown = overlayManager.show(targetContext)
        }
        assertTrue("OverlayManager.show() failed (check SYSTEM_ALERT_WINDOW permission)", shown)
        assertNotNull("Overlay pill did not lay out in time", waitForPillRect())
        // Allow initial clampToCurrentScreen() post + WindowInsets pass to settle.
        SystemClock.sleep(300L)
    }

    private fun setOrientationAndWait(landscape: Boolean) {
        val requested = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        scenario?.onActivity { activity ->
            activity.requestedOrientation = requested
        }
        assertTrue(
            "Display did not switch to ${if (landscape) "landscape" else "portrait"}",
            waitUntil(4_000L) {
                val metrics = targetContext.resources.displayMetrics
                if (landscape) metrics.widthPixels > metrics.heightPixels
                else metrics.heightPixels > metrics.widthPixels
            },
        )
        // Give WindowManager + insets a moment to settle after rotation.
        SystemClock.sleep(450L)
    }

    private fun readUsableBounds(): Rect {
        var rect = Rect()
        runOnMainSync {
            rect = overlayManager.getUsableBoundsForTest()
        }
        assertFalse("Usable bounds were empty", rect.isEmpty)
        return rect
    }

    private fun waitForPillRect(): Rect {
        var rect: Rect? = null
        assertTrue(
            "Timed out waiting for HUD pill screen rect",
            waitUntil(3_000L) {
                runOnMainSync { rect = overlayManager.getPillScreenRect() }
                rect != null
            },
        )
        return rect!!
    }

    private fun waitForControlsPopupSettled(): Rect {
        var rect: Rect? = null
        assertTrue(
            "Timed out waiting for HUD controls popup to appear",
            waitUntil(2_500L) {
                var visible = false
                runOnMainSync {
                    visible = overlayManager.isControlsVisible()
                    rect = overlayManager.getControlsScreenRect()
                }
                visible && rect != null
            },
        )
        // Let the 150ms scale/fade enter animation finish so screen bounds and accessibility
        // coordinates are completely settled.
        SystemClock.sleep(240L)
        runOnMainSync {
            rect = overlayManager.getControlsScreenRect()
        }
        return requireNotNull(rect) { "Controls popup detached unexpectedly while settling" }
    }

    private fun injectTap(x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        try {
            assertTrue("injectInputEvent(DOWN) failed at ($x, $y)", uiAutomation.injectInputEvent(down, true))
        } finally {
            down.recycle()
        }
        SystemClock.sleep(45L)
        val upTime = SystemClock.uptimeMillis()
        val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        try {
            assertTrue("injectInputEvent(UP) failed at ($x, $y)", uiAutomation.injectInputEvent(up, true))
        } finally {
            up.recycle()
        }
    }

    private fun injectDrag(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        steps: Int = 14,
    ) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        try {
            assertTrue("drag DOWN failed", uiAutomation.injectInputEvent(down, true))
        } finally {
            down.recycle()
        }

        for (step in 1..steps) {
            SystemClock.sleep(16L)
            val t = step.toFloat() / steps.toFloat()
            val x = startX + (endX - startX) * t
            val y = startY + (endY - startY) * t
            val now = SystemClock.uptimeMillis()
            val move = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_MOVE, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try {
                uiAutomation.injectInputEvent(move, true)
            } finally {
                move.recycle()
            }
        }

        SystemClock.sleep(20L)
        val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, endX, endY, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        try {
            assertTrue("drag UP failed", uiAutomation.injectInputEvent(up, true))
        } finally {
            up.recycle()
        }
    }

    private fun ensureAccessibilityWindowsEnabled() {
        val info = uiAutomation.serviceInfo ?: return
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        uiAutomation.setServiceInfo(info)
    }

    private fun ensureOverlayPermissionGranted() {
        if (Settings.canDrawOverlays(targetContext)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            uiAutomation.executeShellCommand(
                "appops set ${targetContext.packageName} SYSTEM_ALERT_WINDOW allow",
            ).close()
            SystemClock.sleep(200L)
        }
    }

    private fun runOnMainSync(block: () -> Unit) {
        instrumentation.runOnMainSync(block)
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return true
            SystemClock.sleep(30L)
        }
        return condition()
    }

    companion object {
        private const val TAG = "OverlayHudTest"
        private const val TEST_OVERLAY_PREFS = "stride_overlay_instrumented_test"
    }
}

private class FakeHudTelemetryRepository : TelemetryRepository {
    private val _liveTelemetry = MutableStateFlow(
        TelemetrySnapshot(
            timestampMillis = 10_000L,
            elapsedRealtimeMillis = 10_000L,
            fps = 60,
            onePercentLowFps = 55,
            batteryTempCelsius = 35.4f,
            powerWatts = -3.8f,
            batteryPercent = 82,
            foregroundApp = "com.example.game",
            fpsSource = FpsSource.ISURFACE_COMPOSER,
        ),
    )
    private val _recentFpsHistory = MutableStateFlow(listOf(60))
    private val _shizukuState = MutableStateFlow(ShizukuState(isBinderAlive = true, hasPermission = true))
    private val _controlState = MutableStateFlow(MonitoringControlState())
    private val _activeAlert = MutableStateFlow<TelemetryAlert?>(null)
    @Volatile
    private var _isUiForeground: Boolean = true

    override val liveTelemetry: StateFlow<TelemetrySnapshot> = _liveTelemetry.asStateFlow()
    override val recentFpsHistory: StateFlow<List<Int>> = _recentFpsHistory.asStateFlow()
    override val shizukuState: StateFlow<ShizukuState> = _shizukuState.asStateFlow()
    override val controlState: StateFlow<MonitoringControlState> = _controlState.asStateFlow()
    override val activeAlert: StateFlow<TelemetryAlert?> = _activeAlert.asStateFlow()
    override val isUiForeground: Boolean
        get() = _isUiForeground

    override fun publishTelemetry(snapshot: TelemetrySnapshot) {
        _liveTelemetry.value = snapshot
    }

    override fun setOverlayActive(active: Boolean) {
        _controlState.update { it.copy(isOverlayActive = active, isOverlayLocked = if (active) it.isOverlayLocked else false) }
    }

    override fun setOverlayLocked(locked: Boolean) {
        _controlState.update { it.copy(isOverlayLocked = locked && it.isOverlayActive) }
    }

    override fun setRecordingState(
        recording: Boolean,
        startedAtMillis: Long?,
        startedElapsedMillis: Long?,
    ) {
        _controlState.update {
            it.copy(
                isRecording = recording,
                recordingStartedAtMillis = if (recording) startedAtMillis ?: 10_000L else null,
                recordingStartedElapsedMillis = if (recording) startedElapsedMillis ?: 10_000L else null,
            )
        }
    }

    override fun setPinnedPackage(packageName: String?) {
        _controlState.update { it.copy(pinnedPackage = packageName) }
    }

    override fun setActiveAlert(alert: TelemetryAlert?) {
        _activeAlert.value = alert
    }

    override fun setUiForeground(foreground: Boolean) {
        _isUiForeground = foreground
    }

    override fun refreshShizukuPermission() = Unit
    override fun requestShizukuPermission() = Unit
}

private class FakeHudSettingsRepository : SettingsRepository {
    private val _settings = MutableStateFlow(UserSettings())
    override val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    override fun updateSettings(transform: (UserSettings) -> UserSettings) {
        _settings.update(transform)
    }

    override fun setThemeMode(mode: AppThemeMode) = updateSettings { it.copy(themeMode = mode) }
    override fun setTemperatureUnit(unit: TemperatureUnit) = updateSettings { it.copy(temperatureUnit = unit) }
    override fun setSamplingInterval(interval: SamplingIntervalOption) = updateSettings { it.copy(samplingInterval = interval) }
    override fun setHistoryPageSize(pageSize: HistoryPageSizeOption) = updateSettings { it.copy(historyPageSize = pageSize) }
    override fun setHudOpacity(opacity: Float) = updateSettings { it.copy(hudOpacity = opacity) }
    override fun setHudSize(size: HudSizeOption) = updateSettings { it.copy(hudSize = size) }
    override fun setHudShowPower(show: Boolean) = updateSettings { it.copy(hudShowPower = show) }
    override fun setHudShowAppName(show: Boolean) = updateSettings { it.copy(hudShowAppName = show) }
    override fun setThermalAlertEnabled(enabled: Boolean) = updateSettings { it.copy(thermalAlertEnabled = enabled) }
    override fun setThermalAlertThresholdCelsius(celsius: Float) = updateSettings { it.copy(thermalAlertThresholdCelsius = celsius) }
    override fun setFpsDropAlertEnabled(enabled: Boolean) = updateSettings { it.copy(fpsDropAlertEnabled = enabled) }
    override fun setFpsDropThreshold(fps: Int) = updateSettings { it.copy(fpsDropThreshold = fps) }
    override fun setAlertNotifyInShade(enabled: Boolean) = updateSettings { it.copy(alertNotifyInShade = enabled) }
    override fun resetToDefaults() {
        _settings.value = UserSettings()
    }
}
