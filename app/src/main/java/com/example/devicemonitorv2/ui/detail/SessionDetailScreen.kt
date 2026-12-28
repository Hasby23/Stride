package com.example.devicemonitorv2.ui.detail

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.devicemonitorv2.domain.export.SessionCsvExporter
import com.example.devicemonitorv2.domain.model.AppUsageStat
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import com.example.devicemonitorv2.ui.components.TelemetryLineChart
import com.example.devicemonitorv2.ui.theme.DeviceMonitorTheme
import com.example.devicemonitorv2.ui.theme.LocalTelemetryColors
import com.example.devicemonitorv2.ui.theme.TelemetryColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private enum class ChartMetric(val label: String) {
    FPS("FPS"),
    POWER("Power"),
    TEMPERATURE("Temp"),
    BATTERY("Battery"),
}

@Composable
fun SessionDetailRoute(
    viewModel: SessionDetailViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingSaveDetail by remember { mutableStateOf<RecordingSessionDetail?>(null) }
    val createCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? ->
        val detail = pendingSaveDetail
        pendingSaveDetail = null
        if (uri == null || detail == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val saved = writeCsvToUri(context, uri, detail)
            snackbarHostState.showSnackbar(
                if (saved) "Session exported as CSV" else "Failed to export CSV",
            )
        }
    }

    SessionDetailScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onDeleteSession = { viewModel.deleteSession(onDeleted = onNavigateBack) },
        onShareCsv = { content ->
            coroutineScope.launch {
                val ok = shareSessionCsv(
                    context = context,
                    detail = RecordingSessionDetail(content.summary, content.samples),
                )
                if (!ok) {
                    snackbarHostState.showSnackbar("Unable to share CSV file")
                }
            }
        },
        onSaveCsv = { content ->
            val detail = RecordingSessionDetail(content.summary, content.samples)
            pendingSaveDetail = detail
            createCsvLauncher.launch(SessionCsvExporter.buildFileName(content.summary))
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionDetailScreen(
    uiState: SessionDetailUiState,
    onNavigateBack: () -> Unit,
    onDeleteSession: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onShareCsv: (SessionDetailUiState.Content) -> Unit = {},
    onSaveCsv: (SessionDetailUiState.Content) -> Unit = {},
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val title = if (uiState is SessionDetailUiState.Content) {
                        TelemetryFormatters.formatAppLabel(uiState.summary.primaryApp)
                    } else {
                        "Session Details"
                    }
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Navigate back",
                        )
                    }
                },
                actions = {
                    if (uiState is SessionDetailUiState.Content) {
                        Box {
                            IconButton(onClick = { showExportMenu = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Export session CSV",
                                )
                            }
                            DropdownMenu(
                                expanded = showExportMenu,
                                onDismissRequest = { showExportMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Share CSV") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Share,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showExportMenu = false
                                        onShareCsv(uiState)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Save CSV to device") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.FileDownload,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showExportMenu = false
                                        onSaveCsv(uiState)
                                    },
                                )
                            }
                        }

                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete session",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when (uiState) {
            SessionDetailUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            SessionDetailUiState.NotFound -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Session not found.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            is SessionDetailUiState.Content -> {
                SessionDetailContent(
                    content = uiState,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        bottom = innerPadding.calculateBottomPadding() + 20.dp,
                    ),
                )
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Session?") },
            text = { Text("This telemetry recording will be permanently deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteSession()
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SessionDetailContent(
    content: SessionDetailUiState.Content,
    contentPadding: PaddingValues,
) {
    var selectedMetric by rememberSaveable { mutableStateOf(ChartMetric.FPS) }
    var overlayMetric by rememberSaveable { mutableStateOf<ChartMetric?>(null) }
    var selectedAppFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var isolateSelectedApp by rememberSaveable { mutableStateOf(false) }
    var scrubFraction by remember { mutableStateOf<Float?>(null) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val telemetryColors = LocalTelemetryColors.current

    val filteredAppData = remember(content, selectedAppFilter) {
        selectedAppFilter?.let { app ->
            SessionDetailViewModel.buildFilteredAppChartData(content, app)
        }
    }

    val activeOverlaySeriesProvider: (ChartMetric) -> ChartSeriesData = { metric ->
        if (filteredAppData != null && isolateSelectedApp) {
            filteredSeriesFor(filteredAppData, metric)
        } else {
            seriesFor(content, metric)
        }
    }

    val effectiveOverlay = overlayMetric?.takeIf {
        it != selectedMetric && activeOverlaySeriesProvider(it).points.size >= 2
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "telemetry_chart", contentType = "telemetry_chart") {
            TelemetryChartCard(
                content = content,
                selectedMetric = selectedMetric,
                overlayMetric = effectiveOverlay,
                filteredAppData = filteredAppData,
                isolateSelectedApp = isolateSelectedApp,
                scrubFraction = scrubFraction,
                telemetryColors = telemetryColors,
                onSelectMetric = { metric ->
                    selectedMetric = metric
                    if (overlayMetric == metric) {
                        overlayMetric = null
                    }
                },
                onSelectOverlay = { metric -> overlayMetric = metric },
                onToggleIsolateApp = { isolate ->
                    isolateSelectedApp = isolate
                    scrubFraction = null
                },
                onClearAppFilter = {
                    selectedAppFilter = null
                    scrubFraction = null
                },
                onScrubFractionChange = { scrubFraction = it },
            )
        }

        item(key = "session_overview", contentType = "session_overview") {
            SessionOverviewCard(
                summary = content.summary,
                temperatureUnit = content.temperatureUnit,
            )
        }

        if (content.appBreakdown.isNotEmpty()) {
            item(key = "apps_header", contentType = "apps_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Foreground Apps (${content.appBreakdown.size})",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Tap to inspect on chart",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(
                items = content.appBreakdown,
                key = { it.appName },
                contentType = { "app_usage_row" },
            ) { stat ->
                val isSelected = selectedAppFilter == stat.appName
                AppUsageRowCard(
                    stat = stat,
                    isSelected = isSelected,
                    onClick = {
                        scrubFraction = null
                        if (isSelected) {
                            selectedAppFilter = null
                        } else {
                            selectedAppFilter = stat.appName
                            coroutineScope.launch {
                                listState.animateScrollToItem(0)
                            }
                        }
                    },
                )
            }
        }
    }
}

private fun seriesFor(content: SessionDetailUiState.Content, metric: ChartMetric): ChartSeriesData =
    when (metric) {
        ChartMetric.FPS -> content.fpsSeries
        ChartMetric.POWER -> content.powerSeries
        ChartMetric.TEMPERATURE -> content.temperatureSeries
        ChartMetric.BATTERY -> content.batterySeries
    }

private fun filteredSeriesFor(filtered: FilteredAppChartData, metric: ChartMetric): ChartSeriesData =
    when (metric) {
        ChartMetric.FPS -> filtered.fpsSeries
        ChartMetric.POWER -> filtered.powerSeries
        ChartMetric.TEMPERATURE -> filtered.temperatureSeries
        ChartMetric.BATTERY -> filtered.batterySeries
    }

private fun colorFor(telemetryColors: TelemetryColors, metric: ChartMetric): Color =
    when (metric) {
        ChartMetric.FPS -> telemetryColors.good
        ChartMetric.POWER -> telemetryColors.power
        ChartMetric.TEMPERATURE -> telemetryColors.thermal
        ChartMetric.BATTERY -> telemetryColors.battery
    }

private fun axisFormatterFor(
    metric: ChartMetric,
    temperatureUnit: TemperatureUnit,
): (Float) -> String =
    when (metric) {
        ChartMetric.FPS -> { value -> "${value.roundToInt()}" }
        ChartMetric.POWER -> { value -> String.format(Locale.US, "%.0fW", value) }
        ChartMetric.TEMPERATURE -> { value -> "${value.roundToInt()}${temperatureUnit.symbol}" }
        ChartMetric.BATTERY -> { value -> "${value.roundToInt()}%" }
    }

@Composable
private fun TelemetryChartCard(
    content: SessionDetailUiState.Content,
    selectedMetric: ChartMetric,
    overlayMetric: ChartMetric?,
    filteredAppData: FilteredAppChartData?,
    isolateSelectedApp: Boolean,
    scrubFraction: Float?,
    telemetryColors: TelemetryColors,
    onSelectMetric: (ChartMetric) -> Unit,
    onSelectOverlay: (ChartMetric?) -> Unit,
    onToggleIsolateApp: (Boolean) -> Unit,
    onClearAppFilter: () -> Unit,
    onScrubFractionChange: (Float?) -> Unit,
) {
    val isIsolated = filteredAppData != null && isolateSelectedApp
    val plotSeries = if (isIsolated) {
        filteredSeriesFor(filteredAppData, selectedMetric)
    } else {
        seriesFor(content, selectedMetric)
    }
    val statsSeries = if (filteredAppData != null) {
        filteredSeriesFor(filteredAppData, selectedMetric)
    } else {
        seriesFor(content, selectedMetric)
    }
    val statsOnePercentLow = if (filteredAppData != null) {
        filteredAppData.onePercentLowFps
    } else {
        content.summary.onePercentLowFps
    }

    val chartColor = colorFor(telemetryColors, selectedMetric)
    val secondarySeries = overlayMetric?.let { metric ->
        if (isIsolated) {
            filteredSeriesFor(filteredAppData, metric)
        } else {
            seriesFor(content, metric)
        }
    }
    val secondaryColor = overlayMetric?.let { colorFor(telemetryColors, it) } ?: Color.Unspecified

    val availableOverlays = remember(content, filteredAppData, isolateSelectedApp, selectedMetric) {
        ChartMetric.entries.filter { candidate ->
            val candidateSeries = if (filteredAppData != null && isolateSelectedApp) {
                filteredSeriesFor(filteredAppData, candidate)
            } else {
                seriesFor(content, candidate)
            }
            candidate != selectedMetric && candidateSeries.points.size >= 2
        }
    }

    val inspectedSample = remember(content.samples, content.summary, filteredAppData, isIsolated, scrubFraction) {
        scrubFraction?.let { frac ->
            if (isIsolated) {
                SessionDetailViewModel.findSampleAtIndexFraction(
                    samples = filteredAppData.samples,
                    fraction = frac,
                )
            } else {
                SessionDetailViewModel.findSampleAtFraction(
                    samples = content.samples,
                    startedAtMillis = content.summary.startedAtMillis,
                    durationMillis = content.summary.durationMillis,
                    fraction = frac,
                )
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChartMetric.entries.forEach { metric ->
                    FilterChip(
                        selected = selectedMetric == metric,
                        onClick = { onSelectMetric(metric) },
                        label = { Text(metric.label) },
                    )
                }
            }

            if (availableOverlays.isNotEmpty() && plotSeries.points.size >= 2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Overlay",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 2.dp),
                    )
                    FilterChip(
                        selected = overlayMetric == null,
                        onClick = { onSelectOverlay(null) },
                        label = { Text("Off") },
                    )
                    availableOverlays.forEach { candidate ->
                        val dotColor = colorFor(telemetryColors, candidate)
                        FilterChip(
                            selected = overlayMetric == candidate,
                            onClick = {
                                onSelectOverlay(if (overlayMetric == candidate) null else candidate)
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            },
                            label = { Text(candidate.label) },
                        )
                    }
                }
            }

            if (filteredAppData != null) {
                val isNotActiveFilter = RecordingSessionDetail.isOffScreenApp(filteredAppData.appName)
                val filterAccent = if (isNotActiveFilter) {
                    telemetryColors.warning
                } else {
                    MaterialTheme.colorScheme.primary
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = filterAccent.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, filterAccent.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = null,
                                tint = filterAccent,
                                modifier = Modifier.size(16.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = TelemetryFormatters.formatAppLabel(filteredAppData.appName),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = filterAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${TelemetryFormatters.formatDuration(filteredAppData.durationMillis)} • ${filteredAppData.sampleCount} samples",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = onClearAppFilter,
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear app filter",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !isolateSelectedApp,
                                onClick = { onToggleIsolateApp(false) },
                                label = { Text("Highlight") },
                            )
                            FilterChip(
                                selected = isolateSelectedApp,
                                onClick = { onToggleIsolateApp(true) },
                                label = { Text("Only this app") },
                            )
                        }
                    }
                }
            }

            if (inspectedSample != null) {
                ScrubInspectorBanner(
                    sample = inspectedSample,
                    sessionStartMillis = content.summary.startedAtMillis,
                    temperatureUnit = content.temperatureUnit,
                    onClear = { onScrubFractionChange(null) },
                )
            } else if (plotSeries.points.size >= 2) {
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
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Tap or drag chart to inspect",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (overlayMetric != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LegendDot(label = selectedMetric.label, color = chartColor)
                            LegendDot(label = overlayMetric.label, color = secondaryColor)
                        }
                    }
                }
            }

            val yAxisFormatter = remember(selectedMetric, content.temperatureUnit) {
                axisFormatterFor(selectedMetric, content.temperatureUnit)
            }
            val secondaryYAxisFormatter = remember(overlayMetric, content.temperatureUnit) {
                overlayMetric?.let { axisFormatterFor(it, content.temperatureUnit) }
            }
            val activeHighlightRanges = if (filteredAppData != null && !isolateSelectedApp) {
                filteredAppData.highlightRanges
            } else {
                emptyList()
            }
            val activeHighlightColor = if (
                filteredAppData != null && RecordingSessionDetail.isOffScreenApp(filteredAppData.appName)
            ) {
                telemetryColors.warning
            } else {
                chartColor
            }

            TelemetryLineChart(
                values = plotSeries.points,
                lineColor = chartColor,
                height = 176.dp,
                minY = plotSeries.minY,
                maxY = plotSeries.maxY,
                yAxisSteps = 4,
                yAxisValueFormatter = yAxisFormatter,
                xAxisLabels = if (isIsolated) filteredAppData.xAxisLabels else content.xAxisLabels,
                emptyLabel = if (isIsolated) {
                    "Need at least 2 samples to plot ${TelemetryFormatters.formatAppLabel(filteredAppData.appName)}"
                } else {
                    "Not enough samples to plot ${selectedMetric.label.lowercase()}"
                },
                secondaryValues = secondarySeries?.points.orEmpty(),
                secondaryLineColor = secondaryColor,
                secondaryMinY = secondarySeries?.minY,
                secondaryMaxY = secondarySeries?.maxY,
                secondaryYAxisValueFormatter = secondaryYAxisFormatter,
                highlightRanges = activeHighlightRanges,
                highlightColor = activeHighlightColor,
                selectedFraction = scrubFraction,
                onScrubFractionChange = if (plotSeries.points.size >= 2) onScrubFractionChange else null,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatPill(label = "Min", value = statsSeries.minLabel, modifier = Modifier.weight(1f))
                if (selectedMetric == ChartMetric.FPS) {
                    StatPill(
                        label = "1% Low",
                        value = statsOnePercentLow?.toString() ?: "--",
                        modifier = Modifier.weight(1f),
                    )
                }
                StatPill(label = "Avg", value = statsSeries.avgLabel, modifier = Modifier.weight(1f))
                StatPill(label = "Max", value = statsSeries.maxLabel, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LegendDot(
    label: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ScrubInspectorBanner(
    sample: TelemetrySample,
    sessionStartMillis: Long,
    temperatureUnit: TemperatureUnit,
    onClear: () -> Unit,
) {
    val elapsedMillis = (sample.timestampMillis - sessionStartMillis).coerceAtLeast(0L)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "+${TelemetryFormatters.formatDuration(elapsedMillis)} • " +
                        "${TelemetryFormatters.formatTimeOfDay(sample.timestampMillis)} • " +
                        TelemetryFormatters.formatAppLabel(sample.foregroundApp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear chart selection",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            val metricsLine = buildList {
                add("${sample.fps} FPS")
                sample.onePercentLowFps?.let { add("1% low $it") }
                sample.powerWatts?.let { add(TelemetryFormatters.formatPowerWatts(it)) }
                sample.batteryTempCelsius?.let {
                    add(TelemetryFormatters.formatTemperature(it, temperatureUnit))
                }
                sample.batteryPercent?.let { add("$it%") }
            }.joinToString("  •  ")

            Text(
                text = metricsLine,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SessionOverviewCard(
    summary: SessionSummary,
    temperatureUnit: TemperatureUnit,
) {
    val drainRate = remember(summary) {
        TelemetryFormatters.formatDrainRate(
            startBatteryPercent = summary.startBatteryPercent,
            endBatteryPercent = summary.endBatteryPercent,
            durationMillis = summary.durationMillis,
        )
    }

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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Session Summary",
                style = MaterialTheme.typography.titleMedium,
            )
            DetailKeyValueRow("Started", TelemetryFormatters.formatDateTime(summary.startedAtMillis))
            DetailKeyValueRow("Ended", TelemetryFormatters.formatDateTime(summary.endedAtMillis))
            DetailKeyValueRow("Duration", TelemetryFormatters.formatDuration(summary.durationMillis))
            DetailKeyValueRow("Samples Captured", "${summary.sampleCount}")
            summary.onePercentLowFps?.let { low ->
                DetailKeyValueRow("1% Low FPS", "$low FPS")
            }
            if (summary.avgPowerWatts != null || summary.peakPowerWatts != null) {
                DetailKeyValueRow(
                    "Power (Avg / Peak)",
                    "${TelemetryFormatters.formatPowerWatts(summary.avgPowerWatts)} / " +
                        TelemetryFormatters.formatPowerWatts(summary.peakPowerWatts),
                )
            }
            val batterySummary = buildString {
                append(TelemetryFormatters.formatBatteryPercent(summary.startBatteryPercent))
                append(" → ")
                append(TelemetryFormatters.formatBatteryPercent(summary.endBatteryPercent))
                if (drainRate != null) {
                    append(" ($drainRate)")
                }
            }
            DetailKeyValueRow("Battery Range", batterySummary)
            DetailKeyValueRow(
                "Temperature Range",
                "${TelemetryFormatters.formatTemperature(summary.minTempCelsius, temperatureUnit)} – " +
                    TelemetryFormatters.formatTemperature(summary.maxTempCelsius, temperatureUnit),
            )
        }
    }
}

@Composable
private fun DetailKeyValueRow(
    key: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = key,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun AppUsageRowCard(
    stat: AppUsageStat,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val telemetryColors = LocalTelemetryColors.current
    val isNotActive = RecordingSessionDetail.isOffScreenApp(stat.appName)
    val accentColor = if (isNotActive) {
        telemetryColors.warning
    } else {
        MaterialTheme.colorScheme.primary
    }

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                accentColor
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            },
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                accentColor.copy(alpha = 0.10f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Selected on chart",
                            tint = accentColor,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Text(
                        text = stat.appName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isNotActive) telemetryColors.warning else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${TelemetryFormatters.formatDuration(stat.durationMillis)} (${(stat.fraction * 100f).roundToInt()}%)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { stat.fraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = accentColor,
                strokeCap = StrokeCap.Round,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        }
    }
}

private suspend fun shareSessionCsv(
    context: Context,
    detail: RecordingSessionDetail,
): Boolean {
    val file = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val fileName = SessionCsvExporter.buildFileName(detail.summary)
            val target = File(exportDir, fileName)
            target.writeText(SessionCsvExporter.buildCsv(detail), Charsets.UTF_8)
            target
        }.getOrNull()
    } ?: return false

    return runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share Telemetry CSV"))
        true
    }.getOrDefault(false)
}

private suspend fun writeCsvToUri(
    context: Context,
    uri: Uri,
    detail: RecordingSessionDetail,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val csv = SessionCsvExporter.buildCsv(detail)
        context.contentResolver.openOutputStream(uri)?.use { stream ->
            stream.write(csv.toByteArray(Charsets.UTF_8))
        } != null
    }.getOrDefault(false)
}

private val PreviewDetail = RecordingSessionDetail(
    summary = SessionSummary(
        id = 1L,
        startedAtMillis = 1_765_456_000_000L,
        endedAtMillis = 1_765_456_180_000L,
        sampleCount = 12,
        avgFps = 57.5f,
        minFps = 49,
        maxFps = 60,
        minTempCelsius = 34.5f,
        maxTempCelsius = 39.2f,
        startBatteryPercent = 85,
        endBatteryPercent = 82,
        primaryApp = "com.miHoYo.GenshinImpact",
        onePercentLowFps = 48,
        avgFrameTimeMs = 17.4f,
        avgPowerWatts = 4.65f,
        peakPowerWatts = 6.10f,
    ),
    samples = listOf(58, 60, 59, 55, 52, 49, 56, 60, 60, 59, 60, 60).mapIndexed { index, fps ->
        TelemetrySample(
            timestampMillis = 1_765_456_000_000L + index * 1000L,
            fps = fps,
            batteryPercent = 85 - (index / 4),
            batteryTempCelsius = 34.5f + index * 0.4f,
            foregroundApp = if (index < 9) "com.miHoYo.GenshinImpact" else "com.android.launcher3",
            frameTimeMs = 1_000f / fps,
            onePercentLowFps = (fps - 6).coerceAtLeast(30),
            powerWatts = 4.1f + (index % 4) * 0.5f,
        )
    },
)

@Preview(name = "Session Detail Dark")
@Composable
private fun SessionDetailDarkPreview() {
    DeviceMonitorTheme(darkTheme = true) {
        SessionDetailScreen(
            uiState = SessionDetailViewModel.buildContentState(PreviewDetail),
            onNavigateBack = {},
            onDeleteSession = {},
        )
    }
}
