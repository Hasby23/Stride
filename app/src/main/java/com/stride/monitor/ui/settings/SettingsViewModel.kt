package com.stride.monitor.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.stride.monitor.data.repository.SettingsRepository
import com.stride.monitor.domain.model.AppThemeMode
import com.stride.monitor.domain.model.HistoryPageSizeOption
import com.stride.monitor.domain.model.HudSizeOption
import com.stride.monitor.domain.model.SamplingIntervalOption
import com.stride.monitor.domain.model.TemperatureUnit
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = settingsRepository.settings
        .map(::SettingsUiState)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SettingsUiState(settings = settingsRepository.settings.value),
        )

    fun setThemeMode(mode: AppThemeMode) = settingsRepository.setThemeMode(mode)

    fun setTemperatureUnit(unit: TemperatureUnit) = settingsRepository.setTemperatureUnit(unit)

    fun setSamplingInterval(interval: SamplingIntervalOption) =
        settingsRepository.setSamplingInterval(interval)

    fun setHistoryPageSize(pageSize: HistoryPageSizeOption) =
        settingsRepository.setHistoryPageSize(pageSize)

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

    fun resetToDefaults() = settingsRepository.resetToDefaults()

    companion object {
        fun provideFactory(
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    settingsRepository = settingsRepository,
                )
            }
        }
    }
}
