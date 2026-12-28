package com.example.devicemonitorv2

import com.example.devicemonitorv2.data.repository.SharedPrefsSettingsRepository
import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TelemetrySnapshot
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import com.example.devicemonitorv2.domain.model.UserSettings
import com.example.devicemonitorv2.service.AutoRecordCommand
import com.example.devicemonitorv2.service.AutoRecordController
import com.example.devicemonitorv2.service.TelemetryAlertEvaluator
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsAndAutomationTest {

    @Test
    fun thermalAlert_respectsThresholdHysteresisAndCooldown() {
        val evaluator = TelemetryAlertEvaluator(notificationCooldownMillis = 60_000L)
        val settings = UserSettings(
            thermalAlertEnabled = true,
            thermalAlertThresholdCelsius = 42.0f,
            alertNotifyInShade = true,
        )

        // Below threshold -> no alert
        val cool = evaluator.evaluate(TelemetrySnapshot(fps = 60, batteryTempCelsius = 41.5f), settings, 1_000L)
        assertNull(cool.activeAlert)
        assertNull(cool.notificationToEmit)

        // Crosses threshold -> active alert + notification
        val hot1 = evaluator.evaluate(TelemetrySnapshot(fps = 60, batteryTempCelsius = 42.2f), settings, 2_000L)
        assertTrue(hot1.activeAlert is TelemetryAlert.ThermalWarning)
        assertTrue(hot1.notificationToEmit is TelemetryAlert.ThermalWarning)

        // Within hysteresis band (41.4°C > 41.0°C) & inside cooldown -> stays active, no repeat notification
        val warmHold = evaluator.evaluate(TelemetrySnapshot(fps = 60, batteryTempCelsius = 41.4f), settings, 10_000L)
        assertTrue(warmHold.activeAlert is TelemetryAlert.ThermalWarning)
        assertNull(warmHold.notificationToEmit)

        // Drops below hysteresis (<= 41.0°C) -> clears alert
        val cleared = evaluator.evaluate(TelemetrySnapshot(fps = 60, batteryTempCelsius = 40.9f), settings, 15_000L)
        assertNull(cleared.activeAlert)
        assertNull(cleared.notificationToEmit)

        // Crosses threshold again after clearing -> emits new notification immediately
        val hotAgain = evaluator.evaluate(TelemetrySnapshot(fps = 60, batteryTempCelsius = 42.5f), settings, 20_000L)
        assertTrue(hotAgain.activeAlert is TelemetryAlert.ThermalWarning)
        assertTrue(hotAgain.notificationToEmit is TelemetryAlert.ThermalWarning)
    }

    @Test
    fun fpsDropAlert_debouncesAndIgnoresIdleZeroFps() {
        val evaluator = TelemetryAlertEvaluator(notificationCooldownMillis = 60_000L)
        val settings = UserSettings(
            thermalAlertEnabled = false,
            fpsDropAlertEnabled = true,
            fpsDropThreshold = 30,
            alertNotifyInShade = false,
        )

        // Idle screen (0 FPS) should never trigger FPS drop alert
        repeat(5) { idx ->
            val res = evaluator.evaluate(TelemetrySnapshot(fps = 0), settings, idx * 1_000L)
            assertNull(res.activeAlert)
        }

        // First two ticks below 30 FPS -> debounced (not yet active)
        assertNull(evaluator.evaluate(TelemetrySnapshot(fps = 24), settings, 10_000L).activeAlert)
        assertNull(evaluator.evaluate(TelemetrySnapshot(fps = 22), settings, 11_000L).activeAlert)

        // Third consecutive low tick -> alert active, notification suppressed because alertNotifyInShade = false
        val third = evaluator.evaluate(TelemetrySnapshot(fps = 25), settings, 12_000L)
        assertEquals(TelemetryAlert.FpsDropWarning(25, 30), third.activeAlert)
        assertNull(third.notificationToEmit)

        // Recovery requires 2 consecutive ticks >= threshold + 3 (33 FPS)
        assertTrue(evaluator.evaluate(TelemetrySnapshot(fps = 35), settings, 13_000L).activeAlert is TelemetryAlert.FpsDropWarning)
        assertNull(evaluator.evaluate(TelemetrySnapshot(fps = 40), settings, 14_000L).activeAlert)
    }

    @Test
    fun autoRecordController_debouncesStartGracesTransientLeaveAndStopsOnExit() {
        val controller = AutoRecordController(enterDebounceTicks = 2, exitGraceTicks = 3)
        val settings = UserSettings(
            autoRecordEnabled = true,
            autoShowHudOnAutoRecord = true,
            autoRecordPackages = setOf("com.game.watched"),
        )

        // First matching tick -> debounced
        assertEquals(
            AutoRecordCommand.None,
            controller.evaluate("com.game.watched", settings, isCurrentlyRecording = false, isOverlayCurrentlyActive = false),
        )

        // Second matching tick -> starts auto session + HUD
        assertEquals(
            AutoRecordCommand.StartAutoSession("com.game.watched", showHud = true),
            controller.evaluate("com.game.watched", settings, isCurrentlyRecording = false, isOverlayCurrentlyActive = false),
        )
        assertEquals("com.game.watched", controller.activeWatchedPackage)

        // Brief 2-tick notification shade interruption -> does NOT stop
        assertEquals(
            AutoRecordCommand.None,
            controller.evaluate("com.android.systemui", settings, isCurrentlyRecording = true, isOverlayCurrentlyActive = true),
        )
        assertEquals(
            AutoRecordCommand.None,
            controller.evaluate("com.android.systemui", settings, isCurrentlyRecording = true, isOverlayCurrentlyActive = true),
        )
        // Return to game -> resets grace counter
        assertEquals(
            AutoRecordCommand.None,
            controller.evaluate("com.game.watched", settings, isCurrentlyRecording = true, isOverlayCurrentlyActive = true),
        )

        // Actually exit to launcher for 3 ticks -> stops recording and hides auto-shown HUD
        assertEquals(
            AutoRecordCommand.None,
            controller.evaluate("com.android.launcher3", settings, isCurrentlyRecording = true, isOverlayCurrentlyActive = true),
        )
        assertEquals(
            AutoRecordCommand.None,
            controller.evaluate("com.android.launcher3", settings, isCurrentlyRecording = true, isOverlayCurrentlyActive = true),
        )
        assertEquals(
            AutoRecordCommand.StopAutoSession(hideHud = true),
            controller.evaluate("com.android.launcher3", settings, isCurrentlyRecording = true, isOverlayCurrentlyActive = true),
        )
        assertNull(controller.activeWatchedPackage)
    }

    @Test
    fun autoRecordController_respectsManualStopSuppressionUntilAppExit() {
        val controller = AutoRecordController(enterDebounceTicks = 2, exitGraceTicks = 2)
        val settings = UserSettings(
            autoRecordEnabled = true,
            autoShowHudOnAutoRecord = false,
            autoRecordPackages = setOf("com.game.watched"),
        )

        controller.evaluate("com.game.watched", settings, false, false)
        assertTrue(
            controller.evaluate("com.game.watched", settings, false, false) is AutoRecordCommand.StartAutoSession,
        )

        // User manually stops while still inside the game
        controller.onManualRecordingStopped("com.game.watched")

        // Must not immediately re-start while still in the same app
        repeat(4) {
            assertEquals(
                AutoRecordCommand.None,
                controller.evaluate("com.game.watched", settings, isCurrentlyRecording = false, isOverlayCurrentlyActive = false),
            )
        }

        // Leave the game, then re-enter -> auto-record triggers again
        controller.evaluate("com.android.launcher3", settings, false, false)
        assertEquals(AutoRecordCommand.None, controller.evaluate("com.game.watched", settings, false, false))
        assertTrue(
            controller.evaluate("com.game.watched", settings, false, false) is AutoRecordCommand.StartAutoSession,
        )
    }

    @Test
    fun settingsSanitize_andTemperatureFormatting_handleBoundsAndUnits() {
        val sanitized = SharedPrefsSettingsRepository.sanitize(
            UserSettings(
                hudOpacity = 0.1f,
                thermalAlertThresholdCelsius = 99f,
                fpsDropThreshold = 5,
                autoRecordPackages = setOf(" com.a ", "", "   "),
            ),
        )
        assertEquals(UserSettings.MIN_HUD_OPACITY, sanitized.hudOpacity, 0.001f)
        assertEquals(UserSettings.MAX_THERMAL_THRESHOLD_C, sanitized.thermalAlertThresholdCelsius, 0.001f)
        assertEquals(UserSettings.MIN_FPS_DROP_THRESHOLD, sanitized.fpsDropThreshold)
        assertEquals(setOf("com.a"), sanitized.autoRecordPackages)

        assertEquals("37.0°C", TelemetryFormatters.formatTemperature(37.0f, TemperatureUnit.CELSIUS))
        assertEquals("98.6°F", TelemetryFormatters.formatTemperature(37.0f, TemperatureUnit.FAHRENHEIT))
    }
}
