package com.example.devicemonitorv2.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import com.example.devicemonitorv2.ui.theme.DeviceMonitorTheme
import com.example.devicemonitorv2.ui.theme.LocalTelemetryColors
import com.example.devicemonitorv2.ui.theme.LocalTemperatureUnit
import java.util.Locale

@Composable
fun HistoryRoute(
    viewModel: HistoryViewModel,
    onSessionClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    HistoryScreen(
        uiState = uiState,
        onSessionClick = onSessionClick,
        onDeleteSession = viewModel::deleteSession,
        onClearAll = viewModel::clearAllSessions,
        modifier = modifier,
    )
}

@Composable
fun HistoryScreen(
    uiState: HistoryUiState,
    onSessionClick: (Long) -> Unit,
    onDeleteSession: (Long) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDeleteId by remember { mutableStateOf<Long?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }

    when (uiState) {
        HistoryUiState.Loading -> {
            Box(
                modifier = modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }

        HistoryUiState.Empty -> {
            EmptyHistoryState(modifier = modifier.fillMaxSize())
        }

        is HistoryUiState.Content -> {
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "history_header", contentType = "history_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${uiState.sessions.size} recorded session${if (uiState.sessions.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { showClearAllDialog = true }) {
                            Text("Clear All")
                        }
                    }
                }

                items(
                    items = uiState.sessions,
                    key = { it.id },
                    contentType = { "session_summary_card" },
                ) { session ->
                    SessionSummaryCard(
                        session = session,
                        onClick = { onSessionClick(session.id) },
                        onDeleteClick = { pendingDeleteId = session.id },
                    )
                }
            }
        }
    }

    pendingDeleteId?.let { idToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("Delete Session?") },
            text = { Text("This recorded telemetry session and all of its samples will be permanently removed.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSession(idToDelete)
                        pendingDeleteId = null
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("Clear All Sessions?") },
            text = { Text("All saved recording history will be permanently deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        showClearAllDialog = false
                    },
                ) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun EmptyHistoryState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No Sessions Recorded Yet",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Start recording from the Live tab to capture FPS, power, battery drain, and thermal telemetry.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SessionSummaryCard(
    session: SessionSummary,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val temperatureUnit = LocalTemperatureUnit.current
    val fpsAccent = when {
        session.avgFps >= 55f -> telemetryColors.good
        session.avgFps >= 30f -> telemetryColors.warning
        else -> telemetryColors.critical
    }

    Card(
        onClick = onClick,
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = TelemetryFormatters.formatAppLabel(session.primaryApp),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = TelemetryFormatters.formatDateTime(session.startedAtMillis),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(onClick = onDeleteClick) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete session",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val fpsSubLabel = session.onePercentLowFps?.let { low ->
                    "1% low $low"
                } ?: "${session.minFps}–${session.maxFps}"
                SummaryChip(
                    icon = Icons.Rounded.Speed,
                    label = String.format(Locale.US, "%.1f FPS", session.avgFps),
                    subLabel = fpsSubLabel,
                    tint = fpsAccent,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )

                SummaryChip(
                    icon = Icons.Rounded.DeviceThermostat,
                    label = TelemetryFormatters.formatTemperature(session.maxTempCelsius, temperatureUnit),
                    subLabel = "Peak temp",
                    tint = telemetryColors.thermal,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )

                val batteryDelta = if (session.startBatteryPercent != null && session.endBatteryPercent != null) {
                    "${session.startBatteryPercent}% → ${session.endBatteryPercent}%"
                } else {
                    "--"
                }
                val batterySubLabel = session.avgPowerWatts?.let { watts ->
                    "Avg ${TelemetryFormatters.formatCompactPowerWatts(watts)}"
                } ?: "Battery"
                SummaryChip(
                    icon = Icons.Rounded.BatteryStd,
                    label = batteryDelta,
                    subLabel = batterySubLabel,
                    tint = telemetryColors.battery,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Duration ${TelemetryFormatters.formatDuration(session.durationMillis)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${session.sampleCount} samples",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SummaryChip(
    icon: ImageVector,
    label: String,
    subLabel: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private val PreviewSessions = listOf(
    SessionSummary(
        id = 1L,
        startedAtMillis = 1_765_456_000_000L,
        endedAtMillis = 1_765_456_360_000L,
        sampleCount = 360,
        avgFps = 58.6f,
        minFps = 48,
        maxFps = 60,
        minTempCelsius = 33.2f,
        maxTempCelsius = 40.4f,
        startBatteryPercent = 88,
        endBatteryPercent = 82,
        primaryApp = "com.miHoYo.GenshinImpact",
        onePercentLowFps = 51,
        avgFrameTimeMs = 17.1f,
        avgPowerWatts = 4.6f,
        peakPowerWatts = 6.2f,
    ),
    SessionSummary(
        id = 2L,
        startedAtMillis = 1_765_400_000_000L,
        endedAtMillis = 1_765_400_120_000L,
        sampleCount = 120,
        avgFps = 118.2f,
        minFps = 112,
        maxFps = 120,
        minTempCelsius = 30.0f,
        maxTempCelsius = 34.1f,
        startBatteryPercent = 76,
        endBatteryPercent = 75,
        primaryApp = "com.google.android.youtube",
    ),
)

@Preview(name = "History Dark")
@Composable
private fun HistoryDarkPreview() {
    DeviceMonitorTheme(darkTheme = true) {
        Surface {
            HistoryScreen(
                uiState = HistoryUiState.Content(PreviewSessions),
                onSessionClick = {},
                onDeleteSession = {},
                onClearAll = {},
            )
        }
    }
}

@Preview(name = "History Empty Light")
@Composable
private fun HistoryEmptyPreview() {
    DeviceMonitorTheme(darkTheme = false) {
        Surface {
            HistoryScreen(
                uiState = HistoryUiState.Empty,
                onSessionClick = {},
                onDeleteSession = {},
                onClearAll = {},
            )
        }
    }
}
