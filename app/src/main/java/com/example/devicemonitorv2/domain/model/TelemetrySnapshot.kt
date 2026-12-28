package com.example.devicemonitorv2.domain.model

enum class FpsSource {
    CHOREOGRAPHER,
    ISURFACE_COMPOSER,
    SHIZUKU_SURFACE_FLINGER,
}

enum class ShizukuStatus {
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY,
}

data class BatteryTelemetry(
    val percentage: Int?,
    val temperatureCelsius: Float?,
    val isCharging: Boolean,
    val currentMilliamps: Int? = null,
    val voltageMillivolts: Int? = null,
    val powerWatts: Float? = null,
) {
    companion object {
        val Unavailable = BatteryTelemetry(
            percentage = null,
            temperatureCelsius = null,
            isCharging = false,
            currentMilliamps = null,
            voltageMillivolts = null,
            powerWatts = null,
        )
    }
}

data class TelemetrySnapshot(
    val timestampMillis: Long = System.currentTimeMillis(),
    val fps: Int = 0,
    val frameTimeMs: Float? = null,
    val onePercentLowFps: Int? = null,
    val displayRefreshRateHz: Float? = null,
    val batteryPercent: Int? = null,
    val batteryTempCelsius: Float? = null,
    val powerWatts: Float? = null,
    val batteryCurrentMa: Int? = null,
    val isCharging: Boolean = false,
    val foregroundApp: String? = null,
    val isPinnedTargetOnScreen: Boolean = true,
    val fpsSource: FpsSource = FpsSource.CHOREOGRAPHER,
)

data class ShizukuState(
    val isBinderAlive: Boolean = false,
    val hasPermission: Boolean = false,
    val lastError: String? = null,
) {
    val status: ShizukuStatus
        get() = when {
            !isBinderAlive -> ShizukuStatus.NOT_RUNNING
            !hasPermission -> ShizukuStatus.PERMISSION_REQUIRED
            else -> ShizukuStatus.READY
        }
}

data class MonitoringControlState(
    val isOverlayActive: Boolean = false,
    val isOverlayLocked: Boolean = false,
    val isRecording: Boolean = false,
    val recordingStartedAtMillis: Long? = null,
    val pinnedPackage: String? = null,
)
