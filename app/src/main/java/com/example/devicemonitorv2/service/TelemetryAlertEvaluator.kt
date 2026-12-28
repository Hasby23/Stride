package com.example.devicemonitorv2.service

import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TelemetrySnapshot
import com.example.devicemonitorv2.domain.model.UserSettings

data class AlertEvaluation(
    val activeAlert: TelemetryAlert?,
    val notificationToEmit: TelemetryAlert?,
)

/**
 * Evaluates live telemetry against user-configured thermal and FPS-drop thresholds using
 * hysteresis, debounce, and notification cooldowns to prevent flicker and alert spam.
 */
class TelemetryAlertEvaluator(
    private val notificationCooldownMillis: Long = DEFAULT_NOTIFICATION_COOLDOWN_MS,
) {
    private var thermalActive = false
    private var lastThermalNotifyMs = Long.MIN_VALUE

    private var fpsDropActive = false
    private var consecutiveLowFpsCount = 0
    private var consecutiveRecoveryCount = 0
    private var lastFpsNotifyMs = Long.MIN_VALUE

    fun reset() {
        thermalActive = false
        lastThermalNotifyMs = Long.MIN_VALUE
        fpsDropActive = false
        consecutiveLowFpsCount = 0
        consecutiveRecoveryCount = 0
        lastFpsNotifyMs = Long.MIN_VALUE
    }

    fun evaluate(
        snapshot: TelemetrySnapshot,
        settings: UserSettings,
        nowElapsedMillis: Long,
    ): AlertEvaluation {
        val thermalAlert = evaluateThermal(snapshot, settings)
        val fpsAlert = evaluateFpsDrop(snapshot, settings)

        val activeAlert = thermalAlert ?: fpsAlert
        val notification = if (!settings.alertNotifyInShade) {
            null
        } else {
            when (activeAlert) {
                is TelemetryAlert.ThermalWarning -> {
                    val cooldownPassed = lastThermalNotifyMs == Long.MIN_VALUE ||
                        (nowElapsedMillis - lastThermalNotifyMs) >= notificationCooldownMillis
                    if (cooldownPassed) {
                        lastThermalNotifyMs = nowElapsedMillis
                        activeAlert
                    } else {
                        null
                    }
                }
                is TelemetryAlert.FpsDropWarning -> {
                    val cooldownPassed = lastFpsNotifyMs == Long.MIN_VALUE ||
                        (nowElapsedMillis - lastFpsNotifyMs) >= notificationCooldownMillis
                    if (cooldownPassed) {
                        lastFpsNotifyMs = nowElapsedMillis
                        activeAlert
                    } else {
                        null
                    }
                }
                null -> null
            }
        }

        return AlertEvaluation(
            activeAlert = activeAlert,
            notificationToEmit = notification,
        )
    }

    private fun evaluateThermal(
        snapshot: TelemetrySnapshot,
        settings: UserSettings,
    ): TelemetryAlert.ThermalWarning? {
        if (!settings.thermalAlertEnabled) {
            thermalActive = false
            return null
        }

        val temp = snapshot.batteryTempCelsius
        if (temp == null) {
            thermalActive = false
            return null
        }

        val threshold = settings.thermalAlertThresholdCelsius
        if (!thermalActive) {
            if (temp >= threshold) {
                thermalActive = true
            }
        } else if (temp <= threshold - THERMAL_HYSTERESIS_C) {
            thermalActive = false
            lastThermalNotifyMs = Long.MIN_VALUE
        }

        return if (thermalActive) {
            TelemetryAlert.ThermalWarning(
                currentTempCelsius = temp,
                thresholdCelsius = threshold,
            )
        } else {
            null
        }
    }

    private fun evaluateFpsDrop(
        snapshot: TelemetrySnapshot,
        settings: UserSettings,
    ): TelemetryAlert.FpsDropWarning? {
        if (!settings.fpsDropAlertEnabled) {
            fpsDropActive = false
            consecutiveLowFpsCount = 0
            consecutiveRecoveryCount = 0
            return null
        }

        val fps = snapshot.fps
        val threshold = settings.fpsDropThreshold

        // Static/idle screens (0 FPS) should not trigger active gameplay FPS drop alerts.
        if (fps <= 0) {
            fpsDropActive = false
            consecutiveLowFpsCount = 0
            consecutiveRecoveryCount = 0
            return null
        }

        if (!fpsDropActive) {
            if (fps < threshold) {
                consecutiveLowFpsCount++
                if (consecutiveLowFpsCount >= FPS_DROP_CONSECUTIVE_TICKS) {
                    fpsDropActive = true
                    consecutiveRecoveryCount = 0
                }
            } else {
                consecutiveLowFpsCount = 0
            }
        } else {
            if (fps >= threshold + FPS_RECOVERY_HYSTERESIS) {
                consecutiveRecoveryCount++
                if (consecutiveRecoveryCount >= FPS_RECOVERY_CONSECUTIVE_TICKS) {
                    fpsDropActive = false
                    consecutiveLowFpsCount = 0
                    consecutiveRecoveryCount = 0
                    lastFpsNotifyMs = Long.MIN_VALUE
                }
            } else {
                consecutiveRecoveryCount = 0
            }
        }

        return if (fpsDropActive) {
            TelemetryAlert.FpsDropWarning(
                currentFps = fps,
                thresholdFps = threshold,
            )
        } else {
            null
        }
    }

    companion object {
        const val DEFAULT_NOTIFICATION_COOLDOWN_MS = 60_000L
        private const val THERMAL_HYSTERESIS_C = 1.0f
        private const val FPS_DROP_CONSECUTIVE_TICKS = 3
        private const val FPS_RECOVERY_HYSTERESIS = 3
        private const val FPS_RECOVERY_CONSECUTIVE_TICKS = 2
    }
}
