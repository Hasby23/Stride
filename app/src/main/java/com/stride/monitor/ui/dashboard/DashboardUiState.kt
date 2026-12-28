package com.stride.monitor.ui.dashboard

import com.stride.monitor.domain.model.DeviceHardwareInfo
import com.stride.monitor.domain.model.InstalledAppInfo
import com.stride.monitor.domain.model.MonitoringControlState
import com.stride.monitor.domain.model.ShizukuState
import com.stride.monitor.domain.model.SystemResources
import com.stride.monitor.domain.model.TelemetryAlert
import com.stride.monitor.domain.model.TelemetrySnapshot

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
