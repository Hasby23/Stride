package com.example.devicemonitorv2.ui.dashboard

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.devicemonitorv2.domain.model.DeviceHardwareInfo
import com.example.devicemonitorv2.domain.model.FpsSource
import com.example.devicemonitorv2.domain.model.MonitoringControlState
import com.example.devicemonitorv2.domain.model.ResourceUsage
import com.example.devicemonitorv2.domain.model.ShizukuState
import com.example.devicemonitorv2.domain.model.ShizukuStatus
import com.example.devicemonitorv2.domain.model.SystemResources
import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TelemetrySnapshot
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import com.example.devicemonitorv2.ui.components.TelemetryLineChart
import com.example.devicemonitorv2.ui.components.niceFpsAxisMax
import com.example.devicemonitorv2.ui.theme.DeviceMonitorTheme
import com.example.devicemonitorv2.ui.theme.LocalTelemetryColors
import com.example.devicemonitorv2.ui.theme.LocalTemperatureUnit
import kotlin.math.roundToInt

@Composable
fun DashboardRoute(
    viewModel: DashboardViewModel,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DashboardScreen(
        uiState = uiState,
        onToggleOverlay = onToggleOverlay,
        onToggleOverlayLock = onToggleOverlayLock,
        onToggleRecording = onToggleRecording,
        onRequestShizukuPermission = onRequestShizukuPermission,
        modifier = modifier,
    )
}

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onToggleOverlay: () -> Unit,
    onToggleRecording: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleOverlayLock: () -> Unit = {},
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        uiState.activeAlert?.let { alert ->
            item(key = "active_alert", contentType = "active_alert") {
                ActiveAlertBanner(alert = alert)
            }
        }

        item(key = "live_fps_hero", contentType = "live_fps_hero") {
            LiveFpsHeroCard(
                telemetry = uiState.telemetry,
                recentFpsHistory = uiState.recentFpsHistory,
                samplingIntervalMillis = uiState.samplingIntervalMillis,
                controlState = uiState.controlState,
                autoRecordArmedCount = uiState.autoRecordArmedCount,
                recordingElapsedMillis = uiState.recordingElapsedMillis,
                onToggleOverlay = onToggleOverlay,
                onToggleOverlayLock = onToggleOverlayLock,
                onToggleRecording = onToggleRecording,
            )
        }

        item(key = "low_power_row", contentType = "metric_row") {
            OnePercentLowAndPowerRow(telemetry = uiState.telemetry)
        }

        item(key = "battery_thermal_row", contentType = "metric_row") {
            BatteryAndThermalRow(telemetry = uiState.telemetry)
        }

        item(key = "shizuku_status", contentType = "shizuku_status") {
            ShizukuStatusStrip(
                shizukuState = uiState.shizukuState,
                foregroundApp = uiState.telemetry.foregroundApp,
                onRequestPermission = onRequestShizukuPermission,
            )
        }

        item(key = "system_resources", contentType = "system_resources") {
            SystemResourcesCard(
                hardwareInfo = uiState.hardwareInfo,
                resources = uiState.systemResources,
            )
        }
    }
}

@Composable
private fun cardBorder(): BorderStroke = BorderStroke(
    width = 1.dp,
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
)

@Composable
private fun ActiveAlertBanner(alert: TelemetryAlert) {
    val telemetryColors = LocalTelemetryColors.current
    val temperatureUnit = LocalTemperatureUnit.current
    val (accent, title, subtitle) = when (alert) {
        is TelemetryAlert.ThermalWarning -> Triple(
            telemetryColors.critical,
            "High Temperature",
            "Battery at ${TelemetryFormatters.formatTemperature(alert.currentTempCelsius, temperatureUnit)} " +
                "(limit ${TelemetryFormatters.formatTemperature(alert.thresholdCelsius, temperatureUnit)})",
        )
        is TelemetryAlert.FpsDropWarning -> Triple(
            telemetryColors.warning,
            "FPS Drop",
            "Dropped to ${alert.currentFps} FPS (below ${alert.thresholdFps} FPS)",
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.13f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun LiveFpsHeroCard(
    telemetry: TelemetrySnapshot,
    recentFpsHistory: List<Int>,
    samplingIntervalMillis: Long,
    controlState: MonitoringControlState,
    autoRecordArmedCount: Int,
    recordingElapsedMillis: Long,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val fpsColor by animateColorAsState(
        targetValue = when {
            telemetry.fps >= 55 -> telemetryColors.good
            telemetry.fps >= 30 -> telemetryColors.warning
            else -> telemetryColors.critical
        },
        label = "fps_color",
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        border = cardBorder(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${telemetry.fps}",
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        fontWeight = FontWeight.Bold,
                        color = fpsColor,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "FPS",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (controlState.isRecording) {
                        Surface(
                            color = telemetryColors.critical.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(50),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(telemetryColors.critical),
                                )
                                Text(
                                    text = "REC ${TelemetryFormatters.formatDuration(recordingElapsedMillis)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = telemetryColors.critical,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            TelemetryFormatters.formatRefreshRate(telemetry.displayRefreshRateHz)?.let { hzLabel ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text(
                                        text = hzLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(50),
                            ) {
                                Text(
                                    text = when (telemetry.fpsSource) {
                                        FpsSource.ISURFACE_COMPOSER -> "Binder"
                                        FpsSource.SHIZUKU_SURFACE_FLINGER -> "SurfaceFlinger"
                                        FpsSource.CHOREOGRAPHER -> "Local"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (autoRecordArmedCount > 0) {
                            Icon(
                                imageVector = Icons.Rounded.AutoMode,
                                contentDescription = "Auto-record armed",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = TelemetryFormatters.formatAppLabel(telemetry.foregroundApp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val chartValues = remember(recentFpsHistory) {
                recentFpsHistory.map { it.toFloat() }
            }
            val maxChartFps = remember(recentFpsHistory) {
                niceFpsAxisMax(recentFpsHistory.maxOrNull() ?: 60)
            }
            val xAxisLabels = remember(recentFpsHistory.size, samplingIntervalMillis) {
                val windowSecs = (((recentFpsHistory.size - 1).coerceAtLeast(1) * samplingIntervalMillis) / 1000.0)
                    .roundToInt()
                    .coerceAtLeast(1)
                when {
                    recentFpsHistory.size >= 10 -> listOf("-${windowSecs}s", "-${(windowSecs / 2).coerceAtLeast(1)}s", "Now")
                    recentFpsHistory.size >= 2 -> listOf("-${windowSecs}s", "Now")
                    else -> emptyList()
                }
            }
            TelemetryLineChart(
                values = chartValues,
                lineColor = fpsColor,
                height = 92.dp,
                minY = 0f,
                maxY = maxChartFps,
                showGrid = true,
                yAxisSteps = 2,
                xAxisLabels = xAxisLabels,
                emptyLabel = "Sampling frame rate...",
            )

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onToggleOverlay,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (controlState.isOverlayActive) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    ),
                ) {
                    Icon(
                        imageVector = if (controlState.isOverlayActive) {
                            Icons.Rounded.LayersClear
                        } else {
                            Icons.Rounded.Layers
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (controlState.isOverlayActive) "Hide HUD" else "Show HUD",
                        maxLines = 1,
                    )
                }

                if (controlState.isOverlayActive) {
                    FilledTonalIconButton(
                        onClick = onToggleOverlayLock,
                        modifier = Modifier.size(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (controlState.isOverlayLocked) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        ),
                    ) {
                        Icon(
                            imageVector = if (controlState.isOverlayLocked) {
                                Icons.Rounded.LockOpen
                            } else {
                                Icons.Rounded.Lock
                            },
                            contentDescription = if (controlState.isOverlayLocked) {
                                "Unlock HUD"
                            } else {
                                "Lock HUD touch-through"
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                FilledTonalButton(
                    onClick = onToggleRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (controlState.isRecording) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (controlState.isRecording) {
                            MaterialTheme.colorScheme.onError
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    ),
                ) {
                    Icon(
                        imageVector = if (controlState.isRecording) {
                            Icons.Rounded.Stop
                        } else {
                            Icons.Rounded.FiberManualRecord
                        },
                        contentDescription = null,
                        tint = if (controlState.isRecording) {
                            MaterialTheme.colorScheme.onError
                        } else {
                            telemetryColors.critical
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (controlState.isRecording) "Stop" else "Record",
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun OnePercentLowAndPowerRow(telemetry: TelemetrySnapshot) {
    val telemetryColors = LocalTelemetryColors.current
    val lowFps = telemetry.onePercentLowFps
    val lowColor = when {
        lowFps == null -> MaterialTheme.colorScheme.onSurfaceVariant
        lowFps >= 50 || (telemetry.fps > 0 && lowFps >= (telemetry.fps * 0.85f).roundToInt()) -> telemetryColors.good
        lowFps >= 30 -> telemetryColors.warning
        else -> telemetryColors.critical
    }
    val lowSubtitle = when {
        lowFps == null && telemetry.fps > 0 -> "Sampling..."
        lowFps == null -> "Idle"
        lowFps >= 50 || (telemetry.fps > 0 && lowFps >= (telemetry.fps * 0.85f).roundToInt()) -> "Smooth"
        lowFps >= 30 -> "Minor dips"
        else -> "Stutter"
    }

    val powerColor = when {
        telemetry.powerWatts == null -> MaterialTheme.colorScheme.onSurfaceVariant
        telemetry.isCharging -> telemetryColors.good
        telemetry.powerWatts >= 6.5f -> telemetryColors.critical
        telemetry.powerWatts >= 4.0f -> telemetryColors.warning
        else -> telemetryColors.power
    }
    val powerSubtitle = when {
        telemetry.powerWatts == null -> "Unavailable"
        telemetry.batteryCurrentMa != null -> {
            val mode = if (telemetry.isCharging) "Charge" else "Draw"
            "${TelemetryFormatters.formatCurrentMa(telemetry.batteryCurrentMa)} • $mode"
        }
        telemetry.isCharging -> "Charging"
        else -> "Discharging"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetricTileCard(
            title = "1% Low",
            value = TelemetryFormatters.formatOnePercentLow(lowFps),
            subtitle = lowSubtitle,
            icon = Icons.AutoMirrored.Rounded.ShowChart,
            accentColor = lowColor,
            modifier = Modifier.weight(1f),
        )

        MetricTileCard(
            title = "Power",
            value = TelemetryFormatters.formatPowerWatts(telemetry.powerWatts, telemetry.isCharging),
            subtitle = powerSubtitle,
            icon = Icons.Rounded.Bolt,
            accentColor = powerColor,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BatteryAndThermalRow(telemetry: TelemetrySnapshot) {
    val telemetryColors = LocalTelemetryColors.current
    val temperatureUnit = LocalTemperatureUnit.current
    val tempColor = when {
        telemetry.batteryTempCelsius == null -> MaterialTheme.colorScheme.onSurfaceVariant
        telemetry.batteryTempCelsius >= 42f -> telemetryColors.critical
        telemetry.batteryTempCelsius >= 37f -> telemetryColors.thermal
        else -> telemetryColors.good
    }
    val batteryColor = when {
        telemetry.batteryPercent == null -> MaterialTheme.colorScheme.onSurfaceVariant
        telemetry.batteryPercent <= 15 -> telemetryColors.critical
        telemetry.batteryPercent <= 30 -> telemetryColors.warning
        else -> telemetryColors.battery
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetricTileCard(
            title = "Battery",
            value = TelemetryFormatters.formatBatteryPercent(telemetry.batteryPercent),
            subtitle = if (telemetry.isCharging) "Charging" else "Discharging",
            icon = if (telemetry.isCharging) {
                Icons.Rounded.BatteryChargingFull
            } else {
                Icons.Rounded.BatteryStd
            },
            accentColor = batteryColor,
            modifier = Modifier.weight(1f),
        )

        MetricTileCard(
            title = "Temperature",
            value = TelemetryFormatters.formatTemperature(telemetry.batteryTempCelsius, temperatureUnit),
            subtitle = when {
                telemetry.batteryTempCelsius == null -> "Unavailable"
                telemetry.batteryTempCelsius >= 42f -> "Hot"
                telemetry.batteryTempCelsius >= 37f -> "Warm"
                else -> "Normal"
            },
            icon = Icons.Rounded.DeviceThermostat,
            accentColor = tempColor,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MetricTileCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        border = cardBorder(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ShizukuStatusStrip(
    shizukuState: ShizukuState,
    foregroundApp: String?,
    onRequestPermission: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val (statusTitle, statusDescription, statusColor, statusIcon) = when (shizukuState.status) {
        ShizukuStatus.READY -> Quadruple(
            "Shizuku Active",
            foregroundApp?.let { "Tracking $it" } ?: "System-wide frame stats enabled",
            telemetryColors.good,
            Icons.Rounded.CheckCircle,
        )
        ShizukuStatus.PERMISSION_REQUIRED -> Quadruple(
            "Shizuku Permission Needed",
            "Grant access to measure FPS across other apps.",
            telemetryColors.warning,
            Icons.Rounded.Security,
        )
        ShizukuStatus.NOT_RUNNING -> Quadruple(
            "Local Mode",
            "Start Shizuku for system-wide FPS & auto-record.",
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Rounded.WarningAmber,
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = cardBorder(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = statusTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = statusDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (shizukuState.status == ShizukuStatus.PERMISSION_REQUIRED) {
                    FilledTonalButton(
                        onClick = onRequestPermission,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Grant", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (!shizukuState.lastError.isNullOrBlank()) {
                Text(
                    text = shizukuState.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun SystemResourcesCard(
    hardwareInfo: DeviceHardwareInfo,
    resources: SystemResources,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = cardBorder(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhoneAndroid,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column {
                    Text(
                        text = hardwareInfo.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${hardwareInfo.socName} • Android ${hardwareInfo.androidVersion}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            ResourceProgressBar(
                label = "Memory",
                usage = resources.memory,
                icon = Icons.Rounded.Memory,
            )

            ResourceProgressBar(
                label = "Storage",
                usage = resources.storage,
                icon = Icons.Rounded.Storage,
            )
        }
    }
}

@Composable
private fun ResourceProgressBar(
    label: String,
    usage: ResourceUsage,
    icon: ImageVector,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Text(
                text = "${usage.formattedUsed} / ${usage.formattedTotal} (${usage.percentUsed}%)",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        LinearProgressIndicator(
            progress = { usage.fractionUsed },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(50)),
            strokeCap = StrokeCap.Round,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

private val PreviewDashboardState = DashboardUiState(
    hardwareInfo = DeviceHardwareInfo(
        manufacturer = "Google",
        model = "Pixel 9 Pro",
        socName = "Tensor G4",
        androidVersion = "16",
        apiLevel = 36,
    ),
    systemResources = SystemResources(
        storage = ResourceUsage(148_000_000_000L, 256_000_000_000L, "148 GB", "256 GB"),
        memory = ResourceUsage(9_400_000_000L, 16_000_000_000L, "9.4 GB", "16 GB"),
    ),
    telemetry = TelemetrySnapshot(
        fps = 60,
        frameTimeMs = 16.7f,
        onePercentLowFps = 54,
        displayRefreshRateHz = 120f,
        batteryPercent = 82,
        batteryTempCelsius = 35.8f,
        powerWatts = 4.25f,
        batteryCurrentMa = 1090,
        isCharging = false,
        foregroundApp = "com.miHoYo.GenshinImpact",
        fpsSource = FpsSource.ISURFACE_COMPOSER,
    ),
    recentFpsHistory = listOf(58, 60, 60, 59, 55, 57, 60, 60, 59, 60, 58, 60, 60, 60),
    controlState = MonitoringControlState(
        isOverlayActive = true,
        isRecording = true,
        recordingStartedAtMillis = 1L,
    ),
    shizukuState = ShizukuState(isBinderAlive = true, hasPermission = true),
    autoRecordArmedCount = 2,
    recordingElapsedMillis = 125_000L,
)

@Preview(name = "Stride Dashboard Dark")
@Composable
private fun DashboardDarkPreview() {
    DeviceMonitorTheme(darkTheme = true) {
        Surface {
            DashboardScreen(
                uiState = PreviewDashboardState,
                onToggleOverlay = {},
                onToggleRecording = {},
                onRequestShizukuPermission = {},
            )
        }
    }
}

@Preview(name = "Stride Dashboard Light")
@Composable
private fun DashboardLightPreview() {
    DeviceMonitorTheme(darkTheme = false) {
        Surface {
            DashboardScreen(
                uiState = PreviewDashboardState.copy(
                    controlState = MonitoringControlState(),
                    shizukuState = ShizukuState(isBinderAlive = true, hasPermission = false),
                ),
                onToggleOverlay = {},
                onToggleRecording = {},
                onRequestShizukuPermission = {},
            )
        }
    }
}
