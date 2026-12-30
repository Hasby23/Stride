package com.stride.monitor.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.stride.monitor.domain.model.AppThemeMode
import com.stride.monitor.domain.model.HistoryPageSizeOption
import com.stride.monitor.domain.model.HudSizeOption
import com.stride.monitor.domain.model.SamplingIntervalOption
import com.stride.monitor.domain.model.TemperatureUnit
import com.stride.monitor.domain.model.UserSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface SettingsRepository {
    val settings: StateFlow<UserSettings>

    fun updateSettings(transform: (UserSettings) -> UserSettings)
    fun setThemeMode(mode: AppThemeMode)
    fun setTemperatureUnit(unit: TemperatureUnit)
    fun setSamplingInterval(interval: SamplingIntervalOption)
    fun setHistoryPageSize(pageSize: HistoryPageSizeOption)
    fun setHudOpacity(opacity: Float)
    fun setHudSize(size: HudSizeOption)
    fun setHudShowPower(show: Boolean)
    fun setHudShowAppName(show: Boolean)
    fun setThermalAlertEnabled(enabled: Boolean)
    fun setThermalAlertThresholdCelsius(celsius: Float)
    fun setFpsDropAlertEnabled(enabled: Boolean)
    fun setFpsDropThreshold(fps: Int)
    fun setAlertNotifyInShade(enabled: Boolean)
    fun resetToDefaults()
}

class SharedPrefsSettingsRepository(
    context: Context,
) : SettingsRepository {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val writeLock = Any()
    private val _settings = MutableStateFlow(loadFromPrefs(prefs))
    override val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    override fun updateSettings(transform: (UserSettings) -> UserSettings) {
        synchronized(writeLock) {
            val updated = sanitize(transform(_settings.value))
            _settings.value = updated
            saveToPrefs(prefs, updated)
        }
    }

    override fun setThemeMode(mode: AppThemeMode) = updateSettings { it.copy(themeMode = mode) }

    override fun setTemperatureUnit(unit: TemperatureUnit) =
        updateSettings { it.copy(temperatureUnit = unit) }

    override fun setSamplingInterval(interval: SamplingIntervalOption) =
        updateSettings { it.copy(samplingInterval = interval) }

    override fun setHistoryPageSize(pageSize: HistoryPageSizeOption) =
        updateSettings { it.copy(historyPageSize = pageSize) }

    override fun setHudOpacity(opacity: Float) =
        updateSettings { it.copy(hudOpacity = opacity) }

    override fun setHudSize(size: HudSizeOption) =
        updateSettings { it.copy(hudSize = size) }

    override fun setHudShowPower(show: Boolean) =
        updateSettings { it.copy(hudShowPower = show) }

    override fun setHudShowAppName(show: Boolean) =
        updateSettings { it.copy(hudShowAppName = show) }

    override fun setThermalAlertEnabled(enabled: Boolean) =
        updateSettings { it.copy(thermalAlertEnabled = enabled) }

    override fun setThermalAlertThresholdCelsius(celsius: Float) =
        updateSettings { it.copy(thermalAlertThresholdCelsius = celsius) }

    override fun setFpsDropAlertEnabled(enabled: Boolean) =
        updateSettings { it.copy(fpsDropAlertEnabled = enabled) }

    override fun setFpsDropThreshold(fps: Int) =
        updateSettings { it.copy(fpsDropThreshold = fps) }

    override fun setAlertNotifyInShade(enabled: Boolean) =
        updateSettings { it.copy(alertNotifyInShade = enabled) }

    override fun resetToDefaults() = updateSettings { UserSettings() }

    companion object {
        private const val PREFS_NAME = "stride_settings"

        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_TEMP_UNIT = "temp_unit"
        private const val KEY_SAMPLING_INTERVAL = "sampling_interval"
        private const val KEY_HISTORY_PAGE_SIZE = "history_page_size"
        private const val KEY_HUD_OPACITY = "hud_opacity"
        private const val KEY_HUD_SIZE = "hud_size"
        private const val KEY_HUD_SHOW_POWER = "hud_show_power"
        private const val KEY_HUD_SHOW_APP_NAME = "hud_show_app_name"
        private const val KEY_THERMAL_ALERT_ENABLED = "thermal_alert_enabled"
        private const val KEY_THERMAL_ALERT_THRESHOLD_C = "thermal_alert_threshold_c"
        private const val KEY_FPS_DROP_ALERT_ENABLED = "fps_drop_alert_enabled"
        private const val KEY_FPS_DROP_THRESHOLD = "fps_drop_threshold"
        private const val KEY_ALERT_NOTIFY_IN_SHADE = "alert_notify_in_shade"

        internal fun sanitize(raw: UserSettings): UserSettings = raw.copy(
            hudOpacity = raw.hudOpacity.coerceIn(
                UserSettings.MIN_HUD_OPACITY,
                UserSettings.MAX_HUD_OPACITY,
            ),
            thermalAlertThresholdCelsius = raw.thermalAlertThresholdCelsius.coerceIn(
                UserSettings.MIN_THERMAL_THRESHOLD_C,
                UserSettings.MAX_THERMAL_THRESHOLD_C,
            ),
            fpsDropThreshold = raw.fpsDropThreshold.coerceIn(
                UserSettings.MIN_FPS_DROP_THRESHOLD,
                UserSettings.MAX_FPS_DROP_THRESHOLD,
            ),
        )

        private fun loadFromPrefs(prefs: SharedPreferences): UserSettings {
            val defaults = UserSettings()
            val themeMode = enumOrDefault(prefs.getString(KEY_THEME_MODE, null), defaults.themeMode)
            val tempUnit = enumOrDefault(prefs.getString(KEY_TEMP_UNIT, null), defaults.temperatureUnit)
            val samplingInterval = enumOrDefault(
                prefs.getString(KEY_SAMPLING_INTERVAL, null),
                defaults.samplingInterval,
            )
            val historyPageSize = enumOrDefault(
                prefs.getString(KEY_HISTORY_PAGE_SIZE, null),
                defaults.historyPageSize,
            )
            val hudSize = enumOrDefault(prefs.getString(KEY_HUD_SIZE, null), defaults.hudSize)

            return sanitize(
                UserSettings(
                    themeMode = themeMode,
                    temperatureUnit = tempUnit,
                    samplingInterval = samplingInterval,
                    historyPageSize = historyPageSize,
                    hudOpacity = prefs.getFloat(KEY_HUD_OPACITY, defaults.hudOpacity),
                    hudSize = hudSize,
                    hudShowPower = prefs.getBoolean(KEY_HUD_SHOW_POWER, defaults.hudShowPower),
                    hudShowAppName = prefs.getBoolean(KEY_HUD_SHOW_APP_NAME, defaults.hudShowAppName),
                    thermalAlertEnabled = prefs.getBoolean(
                        KEY_THERMAL_ALERT_ENABLED,
                        defaults.thermalAlertEnabled,
                    ),
                    thermalAlertThresholdCelsius = prefs.getFloat(
                        KEY_THERMAL_ALERT_THRESHOLD_C,
                        defaults.thermalAlertThresholdCelsius,
                    ),
                    fpsDropAlertEnabled = prefs.getBoolean(
                        KEY_FPS_DROP_ALERT_ENABLED,
                        defaults.fpsDropAlertEnabled,
                    ),
                    fpsDropThreshold = prefs.getInt(
                        KEY_FPS_DROP_THRESHOLD,
                        defaults.fpsDropThreshold,
                    ),
                    alertNotifyInShade = prefs.getBoolean(
                        KEY_ALERT_NOTIFY_IN_SHADE,
                        defaults.alertNotifyInShade,
                    ),
                ),
            )
        }

        private fun saveToPrefs(prefs: SharedPreferences, settings: UserSettings) {
            prefs.edit {
                putString(KEY_THEME_MODE, settings.themeMode.name)
                putString(KEY_TEMP_UNIT, settings.temperatureUnit.name)
                putString(KEY_SAMPLING_INTERVAL, settings.samplingInterval.name)
                putString(KEY_HISTORY_PAGE_SIZE, settings.historyPageSize.name)
                putFloat(KEY_HUD_OPACITY, settings.hudOpacity)
                putString(KEY_HUD_SIZE, settings.hudSize.name)
                putBoolean(KEY_HUD_SHOW_POWER, settings.hudShowPower)
                putBoolean(KEY_HUD_SHOW_APP_NAME, settings.hudShowAppName)
                putBoolean(KEY_THERMAL_ALERT_ENABLED, settings.thermalAlertEnabled)
                putFloat(KEY_THERMAL_ALERT_THRESHOLD_C, settings.thermalAlertThresholdCelsius)
                putBoolean(KEY_FPS_DROP_ALERT_ENABLED, settings.fpsDropAlertEnabled)
                putInt(KEY_FPS_DROP_THRESHOLD, settings.fpsDropThreshold)
                putBoolean(KEY_ALERT_NOTIFY_IN_SHADE, settings.alertNotifyInShade)
            }
        }

        private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T {
            if (raw.isNullOrBlank()) return fallback
            return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
        }
    }
}
