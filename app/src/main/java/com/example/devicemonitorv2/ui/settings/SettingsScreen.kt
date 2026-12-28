package com.example.devicemonitorv2.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.devicemonitorv2.domain.model.AppThemeMode
import com.example.devicemonitorv2.domain.model.HudSizeOption
import com.example.devicemonitorv2.domain.model.InstalledAppInfo
import com.example.devicemonitorv2.domain.model.SamplingIntervalOption
import com.example.devicemonitorv2.domain.model.ShizukuState
import com.example.devicemonitorv2.domain.model.ShizukuStatus
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import com.example.devicemonitorv2.domain.model.UserSettings
import com.example.devicemonitorv2.service.overlay.OverlayHud
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import com.example.devicemonitorv2.ui.theme.DeviceMonitorTheme
import com.example.devicemonitorv2.ui.theme.LocalTelemetryColors
import kotlin.math.roundToInt

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onSyncAutomation: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        uiState = uiState,
        onThemeModeChange = viewModel::setThemeMode,
        onTemperatureUnitChange = viewModel::setTemperatureUnit,
        onSamplingIntervalChange = viewModel::setSamplingInterval,
        onHudOpacityChange = viewModel::setHudOpacity,
        onHudSizeChange = viewModel::setHudSize,
        onHudShowPowerChange = viewModel::setHudShowPower,
        onHudShowAppNameChange = viewModel::setHudShowAppName,
        onThermalAlertEnabledChange = viewModel::setThermalAlertEnabled,
        onThermalThresholdChange = viewModel::setThermalAlertThresholdCelsius,
        onFpsDropAlertEnabledChange = viewModel::setFpsDropAlertEnabled,
        onFpsDropThresholdChange = viewModel::setFpsDropThreshold,
        onAlertNotifyChange = viewModel::setAlertNotifyInShade,
        onAutoRecordEnabledChange = { enabled ->
            viewModel.setAutoRecordEnabled(enabled)
            onSyncAutomation()
        },
        onAutoShowHudChange = viewModel::setAutoShowHudOnAutoRecord,
        onToggleAutoRecordPackage = { pkg ->
            viewModel.toggleAutoRecordPackage(pkg)
            onSyncAutomation()
        },
        onRemoveAutoRecordPackage = { pkg ->
            viewModel.removeAutoRecordPackage(pkg)
            onSyncAutomation()
        },
        onOpenAppPickerRefresh = viewModel::refreshInstalledApps,
        onRequestShizukuPermission = onRequestShizukuPermission,
        onResetDefaults = {
            viewModel.resetToDefaults()
            onSyncAutomation()
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onTemperatureUnitChange: (TemperatureUnit) -> Unit,
    onSamplingIntervalChange: (SamplingIntervalOption) -> Unit,
    onHudOpacityChange: (Float) -> Unit,
    onHudSizeChange: (HudSizeOption) -> Unit,
    onHudShowPowerChange: (Boolean) -> Unit,
    onHudShowAppNameChange: (Boolean) -> Unit,
    onThermalAlertEnabledChange: (Boolean) -> Unit,
    onThermalThresholdChange: (Float) -> Unit,
    onFpsDropAlertEnabledChange: (Boolean) -> Unit,
    onFpsDropThresholdChange: (Int) -> Unit,
    onAlertNotifyChange: (Boolean) -> Unit,
    onAutoRecordEnabledChange: (Boolean) -> Unit,
    onAutoShowHudChange: (Boolean) -> Unit,
    onToggleAutoRecordPackage: (String) -> Unit,
    onRemoveAutoRecordPackage: (String) -> Unit,
    onOpenAppPickerRefresh: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAppPicker by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }

    val settings = uiState.settings

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "general_telemetry", contentType = "settings_section") {
            GeneralAndTelemetryCard(
                settings = settings,
                onThemeModeChange = onThemeModeChange,
                onTemperatureUnitChange = onTemperatureUnitChange,
                onSamplingIntervalChange = onSamplingIntervalChange,
            )
        }

        item(key = "hud_styling", contentType = "settings_section") {
            HudCustomizationCard(
                settings = settings,
                onHudOpacityChange = onHudOpacityChange,
                onHudSizeChange = onHudSizeChange,
                onHudShowPowerChange = onHudShowPowerChange,
                onHudShowAppNameChange = onHudShowAppNameChange,
            )
        }

        item(key = "smart_alerts", contentType = "settings_section") {
            SmartAlertsCard(
                settings = settings,
                onThermalAlertEnabledChange = onThermalAlertEnabledChange,
                onThermalThresholdChange = onThermalThresholdChange,
                onFpsDropAlertEnabledChange = onFpsDropAlertEnabledChange,
                onFpsDropThresholdChange = onFpsDropThresholdChange,
                onAlertNotifyChange = onAlertNotifyChange,
            )
        }

        item(key = "auto_record", contentType = "settings_section") {
            AutoRecordCard(
                settings = settings,
                shizukuState = uiState.shizukuState,
                installedApps = uiState.installedApps,
                onAutoRecordEnabledChange = onAutoRecordEnabledChange,
                onAutoShowHudChange = onAutoShowHudChange,
                onRemovePackage = onRemoveAutoRecordPackage,
                onChooseAppsClick = {
                    if (uiState.installedApps.isEmpty()) {
                        onOpenAppPickerRefresh()
                    }
                    showAppPicker = true
                },
                onRequestShizukuPermission = onRequestShizukuPermission,
            )
        }

        item(key = "reset_footer", contentType = "reset_footer") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(onClick = { showResetDialog = true }) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reset Settings to Defaults")
                }
            }
        }
    }

    if (showAppPicker) {
        AppPickerBottomSheet(
            installedApps = uiState.installedApps,
            selectedPackages = settings.autoRecordPackages,
            isLoading = uiState.isLoadingApps,
            onTogglePackage = onToggleAutoRecordPackage,
            onDismiss = { showAppPicker = false },
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Settings?") },
            text = { Text("All preferences, alert thresholds, HUD styling, and auto-record rules will be restored to defaults.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetDefaults()
                    },
                ) {
                    Text("Reset", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            content()
        }
    }
}

@Composable
private fun GeneralAndTelemetryCard(
    settings: UserSettings,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onTemperatureUnitChange: (TemperatureUnit) -> Unit,
    onSamplingIntervalChange: (SamplingIntervalOption) -> Unit,
) {
    SettingsSectionCard(
        title = "General & Telemetry",
        icon = Icons.Rounded.Tune,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "App Theme",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { onThemeModeChange(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Temperature Unit",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TemperatureUnit.entries.forEach { unit ->
                    FilterChip(
                        selected = settings.temperatureUnit == unit,
                        onClick = { onTemperatureUnitChange(unit) },
                        label = { Text(unit.symbol) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Sampling Interval",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SamplingIntervalOption.entries.forEach { option ->
                    FilterChip(
                        selected = settings.samplingInterval == option,
                        onClick = { onSamplingIntervalChange(option) },
                        label = { Text(option.label) },
                    )
                }
            }
            Text(
                text = "0.5s catches rapid drops; 2s lowers background overhead.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HudCustomizationCard(
    settings: UserSettings,
    onHudOpacityChange: (Float) -> Unit,
    onHudSizeChange: (HudSizeOption) -> Unit,
    onHudShowPowerChange: (Boolean) -> Unit,
    onHudShowAppNameChange: (Boolean) -> Unit,
) {
    SettingsSectionCard(
        title = "Floating HUD Appearance",
        icon = Icons.Rounded.Layers,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xFF0F171A),
                            Color(0xFF142A27),
                            Color(0xFF0E1418),
                        ),
                    ),
                )
                .padding(vertical = 14.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            OverlayHud(
                fps = 60,
                onePercentLowFps = 54,
                batteryTempCelsius = 36.4f,
                powerWatts = 4.2f,
                batteryPercent = 84,
                foregroundApp = "com.miHoYo.GenshinImpact",
                isRecording = false,
                temperatureUnit = settings.temperatureUnit,
                hudOpacity = settings.hudOpacity,
                hudSize = settings.hudSize,
                showPower = settings.hudShowPower,
                showAppName = settings.hudShowAppName,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Background Opacity",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${(settings.hudOpacity * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Slider(
                value = settings.hudOpacity,
                onValueChange = onHudOpacityChange,
                valueRange = UserSettings.MIN_HUD_OPACITY..UserSettings.MAX_HUD_OPACITY,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "HUD Text Size",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudSizeOption.entries.forEach { size ->
                    FilterChip(
                        selected = settings.hudSize == size,
                        onClick = { onHudSizeChange(size) },
                        label = { Text(size.label) },
                    )
                }
            }
        }

        SettingsSwitchRow(
            title = "Show Power (Watts)",
            subtitle = "Display live wattage on the floating pill",
            checked = settings.hudShowPower,
            onCheckedChange = onHudShowPowerChange,
        )

        SettingsSwitchRow(
            title = "Show Foreground App",
            subtitle = "Display active package name when Shizuku is connected",
            checked = settings.hudShowAppName,
            onCheckedChange = onHudShowAppNameChange,
        )
    }
}

@Composable
private fun SmartAlertsCard(
    settings: UserSettings,
    onThermalAlertEnabledChange: (Boolean) -> Unit,
    onThermalThresholdChange: (Float) -> Unit,
    onFpsDropAlertEnabledChange: (Boolean) -> Unit,
    onFpsDropThresholdChange: (Int) -> Unit,
    onAlertNotifyChange: (Boolean) -> Unit,
) {
    SettingsSectionCard(
        title = "Smart Alerts",
        icon = Icons.Rounded.NotificationsActive,
    ) {
        SettingsSwitchRow(
            title = "Thermal Warning",
            subtitle = "Warn on HUD & Dashboard when battery exceeds limit",
            checked = settings.thermalAlertEnabled,
            onCheckedChange = onThermalAlertEnabledChange,
        )

        if (settings.thermalAlertEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Temperature Limit",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = TelemetryFormatters.formatTemperature(
                            settings.thermalAlertThresholdCelsius,
                            settings.temperatureUnit,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalTelemetryColors.current.thermal,
                    )
                }
                Slider(
                    value = settings.thermalAlertThresholdCelsius,
                    onValueChange = { value ->
                        onThermalThresholdChange((value * 2f).roundToInt() / 2f)
                    },
                    valueRange = UserSettings.MIN_THERMAL_THRESHOLD_C..UserSettings.MAX_THERMAL_THRESHOLD_C,
                    steps = 27,
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        SettingsSwitchRow(
            title = "FPS Drop Warning",
            subtitle = "Alert when active FPS stays below target for 3 ticks",
            checked = settings.fpsDropAlertEnabled,
            onCheckedChange = onFpsDropAlertEnabledChange,
        )

        if (settings.fpsDropAlertEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Minimum FPS Target",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${settings.fpsDropThreshold} FPS",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalTelemetryColors.current.warning,
                    )
                }
                Slider(
                    value = settings.fpsDropThreshold.toFloat(),
                    onValueChange = { value ->
                        val snapped = ((value / 5f).roundToInt() * 5).coerceIn(
                            UserSettings.MIN_FPS_DROP_THRESHOLD,
                            UserSettings.MAX_FPS_DROP_THRESHOLD,
                        )
                        onFpsDropThresholdChange(snapped)
                    },
                    valueRange = UserSettings.MIN_FPS_DROP_THRESHOLD.toFloat()..UserSettings.MAX_FPS_DROP_THRESHOLD.toFloat(),
                    steps = 14,
                )
            }
        }

        if (settings.thermalAlertEnabled || settings.fpsDropAlertEnabled) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                title = "System Notifications",
                subtitle = "Also post a notification warning (max once per minute)",
                checked = settings.alertNotifyInShade,
                onCheckedChange = onAlertNotifyChange,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutoRecordCard(
    settings: UserSettings,
    shizukuState: ShizukuState,
    installedApps: List<InstalledAppInfo>,
    onAutoRecordEnabledChange: (Boolean) -> Unit,
    onAutoShowHudChange: (Boolean) -> Unit,
    onRemovePackage: (String) -> Unit,
    onChooseAppsClick: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
) {
    val labelByPackage = remember(installedApps) {
        installedApps.associate { it.packageName to it.appName }
    }

    SettingsSectionCard(
        title = "Auto-Record Automation",
        icon = Icons.Rounded.AutoMode,
    ) {
        if (shizukuState.status != ShizukuStatus.READY) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = LocalTelemetryColors.current.warning,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (shizukuState.status == ShizukuStatus.PERMISSION_REQUIRED) {
                                "Grant Shizuku access to detect watched apps in the foreground."
                            } else {
                                "Shizuku is required to detect when other apps enter or leave the foreground."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (shizukuState.status == ShizukuStatus.PERMISSION_REQUIRED) {
                        FilledTonalButton(
                            onClick = onRequestShizukuPermission,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Grant Shizuku Permission")
                        }
                    }
                }
            }
        }

        SettingsSwitchRow(
            title = "Auto-Record Selected Apps",
            subtitle = "Starts recording on launch and saves when you exit the app",
            checked = settings.autoRecordEnabled,
            onCheckedChange = onAutoRecordEnabledChange,
        )

        SettingsSwitchRow(
            title = "Auto-Show HUD Overlay",
            subtitle = "Automatically show the HUD during auto-recorded sessions",
            checked = settings.autoShowHudOnAutoRecord,
            onCheckedChange = onAutoShowHudChange,
        )

        OutlinedButton(
            onClick = onChooseAppsClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (settings.autoRecordPackages.isEmpty()) {
                    "Choose Apps to Watch"
                } else {
                    "Watched Apps (${settings.autoRecordPackages.size})"
                },
            )
        }

        if (settings.autoRecordPackages.isNotEmpty()) {
            val sortedSelected = remember(settings.autoRecordPackages, labelByPackage) {
                settings.autoRecordPackages.sortedBy { pkg ->
                    (labelByPackage[pkg] ?: TelemetryFormatters.formatAppLabel(pkg)).lowercase()
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sortedSelected.forEach { pkg ->
                    val displayName = labelByPackage[pkg] ?: TelemetryFormatters.formatAppLabel(pkg)
                    InputChip(
                        selected = true,
                        onClick = { onRemovePackage(pkg) },
                        label = {
                            Text(
                                text = displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove $displayName",
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerBottomSheet(
    installedApps: List<InstalledAppInfo>,
    selectedPackages: Set<String>,
    isLoading: Boolean,
    onTogglePackage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val filteredApps = remember(installedApps, selectedPackages, query) {
        val trimmed = query.trim()
        val matching = if (trimmed.isBlank()) {
            installedApps
        } else {
            installedApps.filter { app ->
                app.appName.contains(trimmed, ignoreCase = true) ||
                    app.packageName.contains(trimmed, ignoreCase = true)
            }
        }
        matching.sortedWith(
            compareByDescending<InstalledAppInfo> { it.packageName in selectedPackages }
                .thenBy { it.appName.lowercase() },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Select Apps to Auto-Record",
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = onDismiss) {
                    Text("Done")
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search apps or package names...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.clickable { query = "" },
                        )
                    }
                } else {
                    null
                },
                shape = RoundedCornerShape(14.dp),
            )

            when {
                isLoading && installedApps.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                filteredApps.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (query.isBlank()) "No launchable apps found." else "No matching apps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            items = filteredApps,
                            key = { it.packageName },
                            contentType = { "installed_app_row" },
                        ) { app ->
                            val isSelected = app.packageName in selectedPackages
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onTogglePackage(app.packageName) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { onTogglePackage(app.packageName) },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.appName,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(name = "Settings Dark")
@Composable
private fun SettingsDarkPreview() {
    DeviceMonitorTheme(darkTheme = true) {
        Surface {
            SettingsScreen(
                uiState = SettingsUiState(
                    settings = UserSettings(
                        fpsDropAlertEnabled = true,
                        autoRecordEnabled = true,
                        autoRecordPackages = setOf("com.miHoYo.GenshinImpact"),
                    ),
                    shizukuState = ShizukuState(isBinderAlive = true, hasPermission = true),
                    installedApps = listOf(
                        InstalledAppInfo("com.miHoYo.GenshinImpact", "Genshin Impact"),
                    ),
                ),
                onThemeModeChange = {},
                onTemperatureUnitChange = {},
                onSamplingIntervalChange = {},
                onHudOpacityChange = {},
                onHudSizeChange = {},
                onHudShowPowerChange = {},
                onHudShowAppNameChange = {},
                onThermalAlertEnabledChange = {},
                onThermalThresholdChange = {},
                onFpsDropAlertEnabledChange = {},
                onFpsDropThresholdChange = {},
                onAlertNotifyChange = {},
                onAutoRecordEnabledChange = {},
                onAutoShowHudChange = {},
                onToggleAutoRecordPackage = {},
                onRemoveAutoRecordPackage = {},
                onOpenAppPickerRefresh = {},
                onRequestShizukuPermission = {},
                onResetDefaults = {},
            )
        }
    }
}
