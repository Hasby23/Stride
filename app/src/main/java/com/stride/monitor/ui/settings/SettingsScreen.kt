package com.stride.monitor.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stride.monitor.domain.model.AppThemeMode
import com.stride.monitor.domain.model.HistoryPageSizeOption
import com.stride.monitor.domain.model.HudSizeOption
import com.stride.monitor.domain.model.SamplingIntervalOption
import com.stride.monitor.domain.model.TemperatureUnit
import com.stride.monitor.domain.model.UserSettings
import com.stride.monitor.service.overlay.OverlayHud
import com.stride.monitor.ui.components.TelemetryFormatters
import com.stride.monitor.ui.theme.StrideTheme
import com.stride.monitor.ui.theme.LocalTelemetryColors
import kotlin.math.roundToInt

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        uiState = uiState,
        onThemeModeChange = viewModel::setThemeMode,
        onTemperatureUnitChange = viewModel::setTemperatureUnit,
        onSamplingIntervalChange = viewModel::setSamplingInterval,
        onHistoryPageSizeChange = viewModel::setHistoryPageSize,
        onHudOpacityChange = viewModel::setHudOpacity,
        onHudSizeChange = viewModel::setHudSize,
        onHudShowPowerChange = viewModel::setHudShowPower,
        onHudShowAppNameChange = viewModel::setHudShowAppName,
        onThermalAlertEnabledChange = viewModel::setThermalAlertEnabled,
        onThermalThresholdChange = viewModel::setThermalAlertThresholdCelsius,
        onFpsDropAlertEnabledChange = viewModel::setFpsDropAlertEnabled,
        onFpsDropThresholdChange = viewModel::setFpsDropThreshold,
        onAlertNotifyChange = viewModel::setAlertNotifyInShade,
        onResetDefaults = viewModel::resetToDefaults,
        scrollState = scrollState,
        modifier = modifier,
    )
}

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onTemperatureUnitChange: (TemperatureUnit) -> Unit,
    onSamplingIntervalChange: (SamplingIntervalOption) -> Unit,
    onHistoryPageSizeChange: (HistoryPageSizeOption) -> Unit,
    onHudOpacityChange: (Float) -> Unit,
    onHudSizeChange: (HudSizeOption) -> Unit,
    onHudShowPowerChange: (Boolean) -> Unit,
    onHudShowAppNameChange: (Boolean) -> Unit,
    onThermalAlertEnabledChange: (Boolean) -> Unit,
    onThermalThresholdChange: (Float) -> Unit,
    onFpsDropAlertEnabledChange: (Boolean) -> Unit,
    onFpsDropThresholdChange: (Int) -> Unit,
    onAlertNotifyChange: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
) {
    var showResetDialog by remember { mutableStateOf(false) }

    val settings = uiState.settings

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GeneralAndTelemetryCard(
            settings = settings,
            onThemeModeChange = onThemeModeChange,
            onTemperatureUnitChange = onTemperatureUnitChange,
            onSamplingIntervalChange = onSamplingIntervalChange,
            onHistoryPageSizeChange = onHistoryPageSizeChange,
        )

        HudCustomizationCard(
            settings = settings,
            onHudOpacityChange = onHudOpacityChange,
            onHudSizeChange = onHudSizeChange,
            onHudShowPowerChange = onHudShowPowerChange,
            onHudShowAppNameChange = onHudShowAppNameChange,
        )

        SmartAlertsCard(
            settings = settings,
            onThermalAlertEnabledChange = onThermalAlertEnabledChange,
            onThermalThresholdChange = onThermalThresholdChange,
            onFpsDropAlertEnabledChange = onFpsDropAlertEnabledChange,
            onFpsDropThresholdChange = onFpsDropThresholdChange,
            onAlertNotifyChange = onAlertNotifyChange,
        )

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

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Settings?") },
            text = { Text("All preferences, alert thresholds, and HUD styling will be restored to defaults.") },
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
    onHistoryPageSizeChange: (HistoryPageSizeOption) -> Unit,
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

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "History Items Per Page",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryPageSizeOption.entries.forEach { option ->
                    FilterChip(
                        selected = settings.historyPageSize == option,
                        onClick = { onHistoryPageSizeChange(option) },
                        label = { Text(option.label) },
                    )
                }
            }
            Text(
                text = "Number of recordings shown per page in History.",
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
    var draftOpacity by remember(settings.hudOpacity) { mutableFloatStateOf(settings.hudOpacity) }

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
                batteryTempCelsius = 36.4f,
                powerWatts = -4.2f,
                batteryPercent = 84,
                foregroundApp = "com.miHoYo.GenshinImpact",
                isRecording = false,
                temperatureUnit = settings.temperatureUnit,
                hudOpacity = draftOpacity,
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
                    text = "${(draftOpacity * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Slider(
                value = draftOpacity,
                onValueChange = { draftOpacity = it },
                onValueChangeFinished = { onHudOpacityChange(draftOpacity) },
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
            var draftThermalC by remember(settings.thermalAlertThresholdCelsius) {
                mutableFloatStateOf(settings.thermalAlertThresholdCelsius)
            }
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
                            draftThermalC,
                            settings.temperatureUnit,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalTelemetryColors.current.thermal,
                    )
                }
                Slider(
                    value = draftThermalC,
                    onValueChange = { value ->
                        draftThermalC = (value * 2f).roundToInt() / 2f
                    },
                    onValueChangeFinished = { onThermalThresholdChange(draftThermalC) },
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
            var draftFpsDrop by remember(settings.fpsDropThreshold) {
                mutableIntStateOf(settings.fpsDropThreshold)
            }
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
                        text = "$draftFpsDrop FPS",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalTelemetryColors.current.warning,
                    )
                }
                Slider(
                    value = draftFpsDrop.toFloat(),
                    onValueChange = { value ->
                        draftFpsDrop = ((value / 5f).roundToInt() * 5).coerceIn(
                            UserSettings.MIN_FPS_DROP_THRESHOLD,
                            UserSettings.MAX_FPS_DROP_THRESHOLD,
                        )
                    },
                    onValueChangeFinished = { onFpsDropThresholdChange(draftFpsDrop) },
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

@Preview(name = "Settings Dark")
@Composable
private fun SettingsDarkPreview() {
    StrideTheme(darkTheme = true) {
        Surface {
            SettingsScreen(
                uiState = SettingsUiState(
                    settings = UserSettings(
                        fpsDropAlertEnabled = true,
                    ),
                ),
                onThemeModeChange = {},
                onTemperatureUnitChange = {},
                onSamplingIntervalChange = {},
                onHistoryPageSizeChange = {},
                onHudOpacityChange = {},
                onHudSizeChange = {},
                onHudShowPowerChange = {},
                onHudShowAppNameChange = {},
                onThermalAlertEnabledChange = {},
                onThermalThresholdChange = {},
                onFpsDropAlertEnabledChange = {},
                onFpsDropThresholdChange = {},
                onAlertNotifyChange = {},
                onResetDefaults = {},
            )
        }
    }
}
