package com.stride.monitor.ui.dashboard

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stride.monitor.domain.model.DeviceHardwareInfo
import com.stride.monitor.domain.model.FpsSource
import com.stride.monitor.domain.model.InstalledAppInfo
import com.stride.monitor.domain.model.MonitoringControlState
import com.stride.monitor.domain.model.ResourceUsage
import com.stride.monitor.domain.model.ShizukuState
import com.stride.monitor.domain.model.ShizukuStatus
import com.stride.monitor.domain.model.SystemResources
import com.stride.monitor.domain.model.TelemetryAlert
import com.stride.monitor.domain.model.TelemetrySnapshot
import com.stride.monitor.ui.components.AppIconBadge
import com.stride.monitor.ui.components.ResolvedAppMeta
import com.stride.monitor.ui.components.TelemetryFormatters
import com.stride.monitor.ui.components.TelemetryLineChart
import com.stride.monitor.ui.components.niceFpsAxisMax
import com.stride.monitor.ui.components.rememberResolvedAppMetadata
import com.stride.monitor.ui.components.resolveDisplayAppName
import com.stride.monitor.ui.theme.StrideTheme
import com.stride.monitor.ui.theme.LocalTelemetryColors
import com.stride.monitor.ui.theme.LocalTemperatureUnit
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun DashboardRoute(
    viewModel: DashboardViewModel,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPinnedApp: (String?) -> Unit,
    onRequestShizukuPermission: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DashboardScreen(
        uiState = uiState,
        onToggleOverlay = onToggleOverlay,
        onToggleOverlayLock = onToggleOverlayLock,
        onToggleRecording = onToggleRecording,
        onSelectPinnedApp = onSelectPinnedApp,
        onRefreshInstalledApps = viewModel::refreshInstalledApps,
        onRequestShizukuPermission = onRequestShizukuPermission,
        scrollState = scrollState,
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
    onSelectPinnedApp: (String?) -> Unit = {},
    onRefreshInstalledApps: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    var showTargetAppPicker by remember { mutableStateOf(false) }

    val dashboardAppPackages = remember(
        uiState.controlState.pinnedPackage,
        uiState.telemetry.foregroundApp,
    ) {
        listOfNotNull(
            uiState.controlState.pinnedPackage,
            uiState.telemetry.foregroundApp,
        )
    }
    val resolvedDashboardApps = rememberResolvedAppMetadata(dashboardAppPackages)
    val pinnedMeta = uiState.controlState.pinnedPackage?.let { resolvedDashboardApps[it.trim()] }
    val foregroundMeta = uiState.telemetry.foregroundApp?.let { resolvedDashboardApps[it.trim()] }

    val pinnedDisplayName = remember(
        uiState.controlState.pinnedPackage,
        pinnedMeta,
        uiState.installedApps,
    ) {
        val pkg = uiState.controlState.pinnedPackage ?: return@remember null
        pinnedMeta?.displayName
            ?.takeIf { it.isNotBlank() }
            ?: uiState.installedApps.firstOrNull { it.packageName == pkg }?.appName
            ?: TelemetryFormatters.formatAppLabel(pkg)
    }
    val foregroundDisplayName = uiState.telemetry.foregroundApp?.let { pkg ->
        resolveDisplayAppName(pkg, foregroundMeta)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        uiState.activeAlert?.let { alert ->
            ActiveAlertBanner(alert = alert)
        }

        LiveFpsHeroCard(
            telemetry = uiState.telemetry,
            recentFpsHistory = uiState.recentFpsHistory,
            samplingIntervalMillis = uiState.samplingIntervalMillis,
            controlState = uiState.controlState,
            pinnedDisplayName = pinnedDisplayName,
            foregroundDisplayName = foregroundDisplayName,
            recordingElapsedMillis = uiState.recordingElapsedMillis,
            onToggleOverlay = onToggleOverlay,
            onToggleOverlayLock = onToggleOverlayLock,
            onToggleRecording = onToggleRecording,
        )

        if (uiState.shizukuState.status == ShizukuStatus.READY || uiState.controlState.pinnedPackage != null) {
            TargetAppStrip(
                pinnedPackage = uiState.controlState.pinnedPackage,
                pinnedDisplayName = pinnedDisplayName,
                pinnedMeta = pinnedMeta,
                isPinnedTargetOnScreen = uiState.telemetry.isPinnedTargetOnScreen,
                isLocalFallback = uiState.telemetry.fpsSource == FpsSource.CHOREOGRAPHER,
                onOpenPicker = {
                    if (uiState.installedApps.isEmpty()) {
                        onRefreshInstalledApps()
                    }
                    showTargetAppPicker = true
                },
                onClearPinned = { onSelectPinnedApp(null) },
            )
        }

        PowerMetricCard(telemetry = uiState.telemetry)

        BatteryAndThermalRow(telemetry = uiState.telemetry)

        ShizukuStatusStrip(
            shizukuState = uiState.shizukuState,
            foregroundApp = foregroundDisplayName,
            pinnedPackage = pinnedDisplayName,
            isPinnedTargetOnScreen = uiState.telemetry.isPinnedTargetOnScreen,
            onRequestPermission = onRequestShizukuPermission,
        )

        SystemResourcesCard(
            hardwareInfo = uiState.hardwareInfo,
            resources = uiState.systemResources,
        )
    }

    if (showTargetAppPicker) {
        TargetAppPickerBottomSheet(
            installedApps = uiState.installedApps,
            selectedPackage = uiState.controlState.pinnedPackage,
            isLoading = uiState.isLoadingApps,
            onSelectPackage = { pkg ->
                onSelectPinnedApp(pkg)
                showTargetAppPicker = false
            },
            onDismiss = { showTargetAppPicker = false },
        )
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
    pinnedDisplayName: String?,
    foregroundDisplayName: String?,
    recordingElapsedMillis: Long,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val targetFpsColor = when {
        telemetry.fps >= 55 -> telemetryColors.good
        telemetry.fps >= 30 -> telemetryColors.warning
        else -> telemetryColors.critical
    }
    // Defer animated color reads to Draw phase via ColorProducer / lineColorProvider so
    // color transitions never recompose the hero card or invalidate TelemetryLineChart's cache.
    val fpsColorState = animateColorAsState(
        targetValue = targetFpsColor,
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
                    BasicText(
                        text = "${telemetry.fps}",
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold,
                        ),
                        color = { fpsColorState.value },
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
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val isPinned = controlState.pinnedPackage != null
                        val isLocalFallback = isPinned && telemetry.fpsSource == FpsSource.CHOREOGRAPHER
                        val isOffScreen = isPinned && !isLocalFallback && !telemetry.isPinnedTargetOnScreen
                        if (isPinned) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = when {
                                    isLocalFallback -> "Local frame monitor fallback"
                                    isOffScreen -> "Pinned app in background"
                                    else -> "Pinned app"
                                },
                                tint = if (isLocalFallback || isOffScreen) {
                                    telemetryColors.warning
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = when {
                                isLocalFallback -> "Local Frame Monitor"
                                isOffScreen -> "In background"
                                isPinned -> pinnedDisplayName ?: TelemetryFormatters.formatAppLabel(controlState.pinnedPackage)
                                else -> foregroundDisplayName ?: TelemetryFormatters.formatAppLabel(telemetry.foregroundApp)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLocalFallback || isOffScreen) {
                                telemetryColors.warning
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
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
                lineColor = targetFpsColor,
                lineColorProvider = { fpsColorState.value },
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
private fun PowerMetricCard(telemetry: TelemetrySnapshot) {
    val telemetryColors = LocalTelemetryColors.current
    val powerWatts = telemetry.powerWatts
    val connectedToPower = telemetry.isCharging || telemetry.isPlugged
    val powerColor = when {
        powerWatts == null -> MaterialTheme.colorScheme.onSurfaceVariant
        powerWatts >= 0.05f -> telemetryColors.good
        powerWatts <= -6.5f -> telemetryColors.critical
        powerWatts <= -4.0f || (connectedToPower && powerWatts <= -0.05f) -> telemetryColors.warning
        else -> telemetryColors.power
    }
    val powerStateLabel = when {
        powerWatts == null -> "Unavailable"
        powerWatts >= 0.05f -> "Gaining"
        abs(powerWatts) < 0.05f -> "Balanced"
        connectedToPower -> "Losing (plugged)"
        else -> "Losing"
    }
    val powerSubtitle = when {
        powerWatts == null -> "Unavailable"
        telemetry.batteryCurrentMa != null -> {
            "${TelemetryFormatters.formatCurrentMa(telemetry.batteryCurrentMa)} • $powerStateLabel"
        }
        else -> powerStateLabel
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = cardBorder(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(powerColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = powerColor,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Power",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = powerSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = TelemetryFormatters.formatPowerWatts(powerWatts),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = powerColor,
                maxLines = 1,
            )
        }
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
private fun TargetAppStrip(
    pinnedPackage: String?,
    pinnedDisplayName: String?,
    pinnedMeta: ResolvedAppMeta?,
    isPinnedTargetOnScreen: Boolean,
    isLocalFallback: Boolean,
    onOpenPicker: () -> Unit,
    onClearPinned: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val isPinned = pinnedPackage != null
    val isFallback = isPinned && isLocalFallback
    val isOffScreen = isPinned && !isFallback && !isPinnedTargetOnScreen
    val iconTint = when {
        isFallback || isOffScreen -> telemetryColors.warning
        isPinned -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        onClick = onOpenPicker,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = if (isPinned) {
            BorderStroke(
                width = 1.dp,
                color = iconTint.copy(alpha = 0.45f),
            )
        } else {
            cardBorder()
        },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = if (isPinned) 6.dp else 14.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isPinned) {
                AppIconBadge(
                    appIdentifier = pinnedPackage,
                    resolvedMeta = pinnedMeta,
                    warningColor = telemetryColors.warning,
                    size = 28.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isPinned) {
                        val label = pinnedMeta?.displayName
                            ?: pinnedDisplayName
                            ?: resolveDisplayAppName(pinnedPackage, null)
                        "Target: $label"
                    } else {
                        "Target: Auto (Focused app)"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        isFallback -> "Shizuku offline • Using Local Frame Monitor"
                        isOffScreen -> "In background • Recording 0 FPS"
                        isPinned -> "Locked • Ignores floating windows & notifications"
                        else -> "Tap to lock recording onto a specific app"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isFallback || isOffScreen) {
                        telemetryColors.warning
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isPinned) {
                IconButton(
                    onClick = onClearPinned,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Unpin target app",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                Text(
                    text = "Select",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TargetAppPickerBottomSheet(
    installedApps: List<InstalledAppInfo>,
    selectedPackage: String?,
    isLoading: Boolean,
    onSelectPackage: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val filteredApps = remember(installedApps, selectedPackage, query) {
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
            compareByDescending<InstalledAppInfo> { it.packageName == selectedPackage }
                .thenBy { it.appName.lowercase() },
        )
    }

    val telemetryColors = LocalTelemetryColors.current
    val appPackages = remember(filteredApps) { filteredApps.map { it.packageName } }
    val resolvedAppMeta = rememberResolvedAppMetadata(appPackages)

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
                    text = "Target App Lock",
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = onDismiss) {
                    Text("Close")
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelectPackage(null) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RadioButton(
                    selected = selectedPackage == null,
                    onClick = { onSelectPackage(null) },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto (Focused app)",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Follows whichever app is active on screen",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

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
                            .height(140.dp),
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
                            .height(340.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            items = filteredApps,
                            key = { it.packageName },
                            contentType = { "target_app_row" },
                        ) { app ->
                            val isSelected = app.packageName == selectedPackage
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectPackage(app.packageName) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onSelectPackage(app.packageName) },
                                )
                                AppIconBadge(
                                    appIdentifier = app.packageName,
                                    resolvedMeta = resolvedAppMeta[app.packageName.trim()],
                                    warningColor = telemetryColors.warning,
                                    size = 32.dp,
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

@Composable
private fun ShizukuStatusStrip(
    shizukuState: ShizukuState,
    foregroundApp: String?,
    pinnedPackage: String?,
    isPinnedTargetOnScreen: Boolean,
    onRequestPermission: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val readyDescription = when {
        pinnedPackage != null && !isPinnedTargetOnScreen -> "Pinned to $pinnedPackage (in background)"
        pinnedPackage != null -> "Locked to $pinnedPackage"
        foregroundApp != null -> "Tracking $foregroundApp"
        else -> "System-wide frame stats enabled"
    }
    val (statusTitle, statusDescription, statusColor, statusIcon) = when (shizukuState.status) {
        ShizukuStatus.READY -> Quadruple(
            "Shizuku Active",
            readyDescription,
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
            "Start Shizuku for system-wide FPS & target app lock.",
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
        powerWatts = -4.25f,
        batteryCurrentMa = -1090,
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
    recordingElapsedMillis = 125_000L,
)

@Preview(name = "Stride Dashboard Dark")
@Composable
private fun DashboardDarkPreview() {
    StrideTheme(darkTheme = true) {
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
    StrideTheme(darkTheme = false) {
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
