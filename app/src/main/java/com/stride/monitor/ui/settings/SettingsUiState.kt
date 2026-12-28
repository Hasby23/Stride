package com.stride.monitor.ui.settings

import com.stride.monitor.domain.model.InstalledAppInfo
import com.stride.monitor.domain.model.ShizukuState
import com.stride.monitor.domain.model.UserSettings

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val shizukuState: ShizukuState = ShizukuState(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
)
