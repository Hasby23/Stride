package com.example.devicemonitorv2.domain.model

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class TemperatureUnit(val symbol: String) {
    CELSIUS("°C"),
    FAHRENHEIT("°F"),
}

enum class SamplingIntervalOption(val intervalMillis: Long, val label: String) {
    FAST_500MS(500L, "0.5s"),
    NORMAL_1S(1_000L, "1s"),
    BATTERY_SAVER_2S(2_000L, "2s"),
}

enum class HudSizeOption(val label: String, val fontScale: Float) {
    COMPACT("Compact", 0.90f),
    STANDARD("Standard", 1.0f),
    LARGE("Large", 1.15f),
}

data class UserSettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val samplingInterval: SamplingIntervalOption = SamplingIntervalOption.NORMAL_1S,
    val hudOpacity: Float = DEFAULT_HUD_OPACITY,
    val hudSize: HudSizeOption = HudSizeOption.STANDARD,
    val hudShowPower: Boolean = true,
    val hudShowAppName: Boolean = true,
    val thermalAlertEnabled: Boolean = true,
    val thermalAlertThresholdCelsius: Float = DEFAULT_THERMAL_THRESHOLD_C,
    val fpsDropAlertEnabled: Boolean = false,
    val fpsDropThreshold: Int = DEFAULT_FPS_DROP_THRESHOLD,
    val alertNotifyInShade: Boolean = true,
    val autoRecordEnabled: Boolean = false,
    val autoShowHudOnAutoRecord: Boolean = true,
    val autoRecordPackages: Set<String> = emptySet(),
) {
    val isAutoRecordArmed: Boolean
        get() = autoRecordEnabled && autoRecordPackages.isNotEmpty()

    companion object {
        const val MIN_HUD_OPACITY = 0.45f
        const val MAX_HUD_OPACITY = 1.0f
        const val DEFAULT_HUD_OPACITY = 0.85f

        const val MIN_THERMAL_THRESHOLD_C = 36f
        const val MAX_THERMAL_THRESHOLD_C = 50f
        const val DEFAULT_THERMAL_THRESHOLD_C = 42f

        const val MIN_FPS_DROP_THRESHOLD = 15
        const val MAX_FPS_DROP_THRESHOLD = 90
        const val DEFAULT_FPS_DROP_THRESHOLD = 30
    }
}

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
)

sealed interface TelemetryAlert {
    data class ThermalWarning(
        val currentTempCelsius: Float,
        val thresholdCelsius: Float,
    ) : TelemetryAlert

    data class FpsDropWarning(
        val currentFps: Int,
        val thresholdFps: Int,
    ) : TelemetryAlert
}
