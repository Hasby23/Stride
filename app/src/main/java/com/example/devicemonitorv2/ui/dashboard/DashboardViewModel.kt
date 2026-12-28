package com.example.devicemonitorv2.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.data.repository.TelemetryRepository
import com.example.devicemonitorv2.data.source.DeviceInfoDataSource
import com.example.devicemonitorv2.data.source.InstalledAppsDataSource
import com.example.devicemonitorv2.domain.model.InstalledAppInfo
import com.example.devicemonitorv2.domain.model.SystemResources
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

class DashboardViewModel(
    telemetryRepository: TelemetryRepository,
    settingsRepository: SettingsRepository,
    private val deviceInfoDataSource: DeviceInfoDataSource,
    private val installedAppsDataSource: InstalledAppsDataSource,
) : ViewModel() {

    private val hardwareInfo = deviceInfoDataSource.getHardwareInfo()
    private val installedAppsFlow = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val isLoadingAppsFlow = MutableStateFlow(false)

    private val systemResourcesFlow: Flow<SystemResources> = flow {
        while (currentCoroutineContext().isActive) {
            emit(deviceInfoDataSource.readSystemResources())
            delay(RESOURCES_POLL_INTERVAL_SECONDS.seconds)
        }
    }

    private val telemetryGroupFlow = combine(
        telemetryRepository.liveTelemetry,
        telemetryRepository.recentFpsHistory,
        telemetryRepository.controlState,
        telemetryRepository.shizukuState,
        telemetryRepository.activeAlert,
    ) { telemetry, fpsHistory, controls, shizuku, alert ->
        TelemetryBundle(
            telemetry = telemetry,
            fpsHistory = fpsHistory,
            controls = controls,
            shizuku = shizuku,
            activeAlert = alert,
        )
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        telemetryGroupFlow,
        settingsRepository.settings,
        systemResourcesFlow,
        installedAppsFlow,
        isLoadingAppsFlow,
    ) { bundle, settings, resources, installedApps, isLoadingApps ->
        val startedAt = bundle.controls.recordingStartedAtMillis
        val elapsed = if (bundle.controls.isRecording && startedAt != null) {
            (bundle.telemetry.timestampMillis - startedAt).coerceAtLeast(0L)
        } else {
            0L
        }

        DashboardUiState(
            hardwareInfo = hardwareInfo,
            systemResources = resources,
            telemetry = bundle.telemetry,
            recentFpsHistory = bundle.fpsHistory,
            controlState = bundle.controls,
            shizukuState = bundle.shizuku,
            activeAlert = bundle.activeAlert,
            samplingIntervalMillis = settings.samplingInterval.intervalMillis,
            autoRecordArmedCount = if (settings.isAutoRecordArmed) settings.autoRecordPackages.size else 0,
            recordingElapsedMillis = elapsed,
            installedApps = installedApps,
            isLoadingApps = isLoadingApps,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DashboardUiState(hardwareInfo = hardwareInfo),
    )

    fun refreshInstalledApps() {
        if (isLoadingAppsFlow.value) return
        viewModelScope.launch {
            isLoadingAppsFlow.value = true
            try {
                installedAppsFlow.value = installedAppsDataSource.loadLaunchableApps()
            } finally {
                isLoadingAppsFlow.value = false
            }
        }
    }

    private data class TelemetryBundle(
        val telemetry: com.example.devicemonitorv2.domain.model.TelemetrySnapshot,
        val fpsHistory: List<Int>,
        val controls: com.example.devicemonitorv2.domain.model.MonitoringControlState,
        val shizuku: com.example.devicemonitorv2.domain.model.ShizukuState,
        val activeAlert: com.example.devicemonitorv2.domain.model.TelemetryAlert?,
    )

    companion object {
        private const val RESOURCES_POLL_INTERVAL_SECONDS = 3

        fun provideFactory(
            telemetryRepository: TelemetryRepository,
            settingsRepository: SettingsRepository,
            deviceInfoDataSource: DeviceInfoDataSource,
            installedAppsDataSource: InstalledAppsDataSource,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                DashboardViewModel(
                    telemetryRepository = telemetryRepository,
                    settingsRepository = settingsRepository,
                    deviceInfoDataSource = deviceInfoDataSource,
                    installedAppsDataSource = installedAppsDataSource,
                )
            }
        }
    }
}
