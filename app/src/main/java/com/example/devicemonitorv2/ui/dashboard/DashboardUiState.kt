package com.example.devicemonitorv2.ui.dashboard

import com.example.devicemonitorv2.domain.model.DeviceHardwareInfo
import com.example.devicemonitorv2.domain.model.InstalledAppInfo
import com.example.devicemonitorv2.domain.model.MonitoringControlState
import com.example.devicemonitorv2.domain.model.ShizukuState
import com.example.devicemonitorv2.domain.model.SystemResources
import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TelemetrySnapshot

data class DashboardUiState(
    val hardwareInfo: DeviceHardwareInfo,
    val systemResources: SystemResources = SystemResources(),
    val telemetry: TelemetrySnapshot = TelemetrySnapshot(),
    val recentFpsHistory: List<Int> = emptyList(),
    val controlState: MonitoringControlState = MonitoringControlState(),
    val shizukuState: ShizukuState = ShizukuState(),
    val activeAlert: TelemetryAlert? = null,
    val samplingIntervalMillis: Long = 1_000L,
    val autoRecordArmedCount: Int = 0,
    val recordingElapsedMillis: Long = 0L,
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
)
