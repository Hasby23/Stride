package com.example.devicemonitorv2.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.data.repository.TelemetryRepository
import com.example.devicemonitorv2.data.source.InstalledAppsDataSource
import com.example.devicemonitorv2.domain.model.AppThemeMode
import com.example.devicemonitorv2.domain.model.HudSizeOption
import com.example.devicemonitorv2.domain.model.InstalledAppInfo
import com.example.devicemonitorv2.domain.model.SamplingIntervalOption
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    telemetryRepository: TelemetryRepository,
    private val installedAppsDataSource: InstalledAppsDataSource,
) : ViewModel() {

    private val installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val isLoadingApps = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        telemetryRepository.shizukuState,
        installedApps,
        isLoadingApps,
    ) { settings, shizuku, apps, loading ->
        SettingsUiState(
            settings = settings,
            shizukuState = shizuku,
            installedApps = apps,
            isLoadingApps = loading,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(settings = settingsRepository.settings.value),
    )

    init {
        refreshInstalledApps()
    }

    fun refreshInstalledApps() {
        if (isLoadingApps.value) return
        viewModelScope.launch {
            isLoadingApps.value = true
            try {
                installedApps.value = installedAppsDataSource.loadLaunchableApps()
            } finally {
                isLoadingApps.value = false
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) = settingsRepository.setThemeMode(mode)

    fun setTemperatureUnit(unit: TemperatureUnit) = settingsRepository.setTemperatureUnit(unit)

    fun setSamplingInterval(interval: SamplingIntervalOption) =
        settingsRepository.setSamplingInterval(interval)

    fun setHudOpacity(opacity: Float) = settingsRepository.setHudOpacity(opacity)

    fun setHudSize(size: HudSizeOption) = settingsRepository.setHudSize(size)

    fun setHudShowPower(show: Boolean) = settingsRepository.setHudShowPower(show)

    fun setHudShowAppName(show: Boolean) = settingsRepository.setHudShowAppName(show)

    fun setThermalAlertEnabled(enabled: Boolean) = settingsRepository.setThermalAlertEnabled(enabled)

    fun setThermalAlertThresholdCelsius(celsius: Float) =
        settingsRepository.setThermalAlertThresholdCelsius(celsius)

    fun setFpsDropAlertEnabled(enabled: Boolean) = settingsRepository.setFpsDropAlertEnabled(enabled)

    fun setFpsDropThreshold(fps: Int) = settingsRepository.setFpsDropThreshold(fps)

    fun setAlertNotifyInShade(enabled: Boolean) = settingsRepository.setAlertNotifyInShade(enabled)

    fun setAutoRecordEnabled(enabled: Boolean) = settingsRepository.setAutoRecordEnabled(enabled)

    fun setAutoShowHudOnAutoRecord(enabled: Boolean) =
        settingsRepository.setAutoShowHudOnAutoRecord(enabled)

    fun toggleAutoRecordPackage(packageName: String) =
        settingsRepository.toggleAutoRecordPackage(packageName)

    fun removeAutoRecordPackage(packageName: String) =
        settingsRepository.removeAutoRecordPackage(packageName)

    fun resetToDefaults() = settingsRepository.resetToDefaults()

    companion object {
        fun provideFactory(
            settingsRepository: SettingsRepository,
            telemetryRepository: TelemetryRepository,
            installedAppsDataSource: InstalledAppsDataSource,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    settingsRepository = settingsRepository,
                    telemetryRepository = telemetryRepository,
                    installedAppsDataSource = installedAppsDataSource,
                )
            }
        }
    }
}
