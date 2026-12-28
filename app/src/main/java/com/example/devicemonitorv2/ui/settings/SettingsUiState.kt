package com.example.devicemonitorv2.ui.settings

import com.example.devicemonitorv2.domain.model.InstalledAppInfo
import com.example.devicemonitorv2.domain.model.ShizukuState
import com.example.devicemonitorv2.domain.model.UserSettings

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val shizukuState: ShizukuState = ShizukuState(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
)
