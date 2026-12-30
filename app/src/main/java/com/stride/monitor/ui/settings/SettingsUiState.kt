package com.stride.monitor.ui.settings

import com.stride.monitor.domain.model.UserSettings

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
)
