package com.stride.monitor.ui.detail

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.stride.monitor.domain.export.SessionCsvExporter
import com.stride.monitor.domain.model.AppUsageStat
import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.domain.model.TemperatureUnit
import com.stride.monitor.ui.components.AppIconBadge
import com.stride.monitor.ui.components.ResolvedAppMeta
import com.stride.monitor.ui.components.TelemetryFormatters
import com.stride.monitor.ui.components.TelemetryLineChart
import com.stride.monitor.ui.components.rememberResolvedAppMetadata
import com.stride.monitor.ui.components.resolveDisplayAppName
import com.stride.monitor.ui.theme.StrideTheme
import com.stride.monitor.ui.theme.LocalTelemetryColors
import com.stride.monitor.ui.theme.TelemetryColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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

private enum class DetailSection {
    SUMMARY,
    APPS,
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

    val createCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val resolved = viewModel.uiState.first { it !is SessionDetailUiState.Loading }
            val saved = if (resolved is SessionDetailUiState.Content) {
                writeCsvToUri(
                    context = context,
                    uri = uri,
                    detail = RecordingSessionDetail(resolved.summary, resolved.samples),
                )
            } else {
                false
            }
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
        onSelectAppFilter = viewModel::selectAppFilter,
        onToggleAppFilter = viewModel::toggleAppFilter,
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
    onSelectAppFilter: (String?) -> Unit = {},
    onToggleAppFilter: (String) -> Unit = {},
    onShareCsv: (SessionDetailUiState.Content) -> Unit = {},
    onSaveCsv: (SessionDetailUiState.Content) -> Unit = {},
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    val appIdentifiers = remember(uiState) {
        if (uiState is SessionDetailUiState.Content) {
            buildList(uiState.appBreakdown.size + 1) {
                add(uiState.summary.primaryApp)
                uiState.appBreakdown.forEach { add(it.appName) }
            }
        } else {
            emptyList()
        }
    }
    val resolvedAppMeta = rememberResolvedAppMetadata(appIdentifiers)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val title = if (uiState is SessionDetailUiState.Content) {
                        resolveDisplayAppName(
                            rawIdentifier = uiState.summary.primaryApp,
                            resolvedMeta = resolvedAppMeta[uiState.summary.primaryApp.trim()],
                        )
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
                    resolvedAppMeta = resolvedAppMeta,
                    onSelectAppFilter = onSelectAppFilter,
                    onToggleAppFilter = onToggleAppFilter,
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
    resolvedAppMeta: Map<String, ResolvedAppMeta>,
    onSelectAppFilter: (String?) -> Unit,
    onToggleAppFilter: (String) -> Unit,
    contentPadding: PaddingValues,
) {
    var selectedMetric by rememberSaveable { mutableStateOf(ChartMetric.FPS) }
    var overlayMetric by rememberSaveable { mutableStateOf<ChartMetric?>(null) }
    var isolateSelectedApp by rememberSaveable { mutableStateOf(false) }
    var selectedSection by rememberSaveable { mutableStateOf(DetailSection.SUMMARY) }
    // Keep scrub state in a holder and pass a lambda provider down so 60–120 Hz scrubbing
    // updates only the crosshair Draw pass and the compact ScrubInspectorSlot.
    val scrubFractionState = remember { mutableStateOf<Float?>(null) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val telemetryColors = LocalTelemetryColors.current

    val selectedAppFilter = content.selectedAppFilter
    val filteredAppData = content.filteredAppData
    val activeSection = if (content.appBreakdown.isEmpty()) DetailSection.SUMMARY else selectedSection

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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "telemetry_chart", contentType = "telemetry_chart") {
            TelemetryChartCard(
                content = content,
                resolvedAppMeta = resolvedAppMeta,
                selectedMetric = selectedMetric,
                overlayMetric = effectiveOverlay,
                filteredAppData = filteredAppData,
                isolateSelectedApp = isolateSelectedApp,
                scrubFractionProvider = { scrubFractionState.value },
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
                    scrubFractionState.value = null
                },
                onSelectAppFilter = { appName ->
                    onSelectAppFilter(appName)
                    scrubFractionState.value = null
                },
                onScrubFractionChange = { scrubFractionState.value = it },
            )
        }

        if (content.appBreakdown.isNotEmpty()) {
            item(key = "detail_section_tabs", contentType = "detail_section_tabs") {
                SegmentedOptionBar(
                    options = listOf(DetailSection.SUMMARY, DetailSection.APPS),
                    selected = activeSection,
                    labelFor = { section ->
                        when (section) {
                            DetailSection.SUMMARY -> "Summary"
                            DetailSection.APPS -> "Apps (${content.appBreakdown.size})"
                        }
                    },
                    onSelect = { selectedSection = it },
                )
            }
        }

        if (activeSection == DetailSection.SUMMARY) {
            item(key = "session_overview", contentType = "session_overview") {
                SessionOverviewCard(
                    summary = content.summary,
                    temperatureUnit = content.temperatureUnit,
                )
            }
        } else {
            items(
                items = content.appBreakdown,
                key = { it.appName },
                contentType = { "app_usage_row" },
            ) { stat ->
                val isSelected = selectedAppFilter == stat.appName
                AppUsageRowCard(
                    stat = stat,
                    resolvedMeta = resolvedAppMeta[stat.appName.trim()],
                    isSelected = isSelected,
                    telemetryColors = telemetryColors,
                    onClick = {
                        scrubFractionState.value = null
                        onToggleAppFilter(stat.appName)
                        if (!isSelected && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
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
        ChartMetric.POWER -> { value ->
            val rounded = value.roundToInt()
            when {
                rounded > 0 -> "+${rounded}W"
                rounded < 0 -> "${rounded}W"
                else -> "0W"
            }
        }
        ChartMetric.TEMPERATURE -> { value -> "${value.roundToInt()}${temperatureUnit.symbol}" }
        ChartMetric.BATTERY -> { value -> "${value.roundToInt()}%" }
    }

@Composable
private fun TelemetryChartCard(
    content: SessionDetailUiState.Content,
    resolvedAppMeta: Map<String, ResolvedAppMeta>,
    selectedMetric: ChartMetric,
    overlayMetric: ChartMetric?,
    filteredAppData: FilteredAppChartData?,
    isolateSelectedApp: Boolean,
    scrubFractionProvider: () -> Float?,
    telemetryColors: TelemetryColors,
    onSelectMetric: (ChartMetric) -> Unit,
    onSelectOverlay: (ChartMetric?) -> Unit,
    onToggleIsolateApp: (Boolean) -> Unit,
    onSelectAppFilter: (String?) -> Unit,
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

    var showAppMenu by remember { mutableStateOf(false) }
    var showOverlayMenu by remember { mutableStateOf(false) }
    val showAppSelector = content.appBreakdown.size > 1
    val showOverlaySelector = availableOverlays.isNotEmpty() && plotSeries.points.size >= 2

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
            SegmentedOptionBar(
                options = ChartMetric.entries,
                selected = selectedMetric,
                labelFor = { it.label },
                onSelect = onSelectMetric,
            )

            if (showAppSelector || showOverlaySelector) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showAppSelector) {
                        val isFiltered = filteredAppData != null
                        val isOffScreenFilter = filteredAppData != null &&
                            RecordingSessionDetail.isOffScreenApp(filteredAppData.appName)
                        val appAccent = when {
                            isOffScreenFilter -> telemetryColors.warning
                            isFiltered -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            Surface(
                                onClick = { showAppMenu = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = if (isFiltered) {
                                    appAccent.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (isFiltered) {
                                    BorderStroke(1.dp, appAccent.copy(alpha = 0.35f))
                                } else {
                                    null
                                },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .padding(
                                            start = 10.dp,
                                            end = if (isFiltered) 3.dp else 10.dp,
                                            top = 3.dp,
                                            bottom = 3.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (filteredAppData != null) {
                                        AppIconBadge(
                                            appIdentifier = filteredAppData.appName,
                                            resolvedMeta = resolvedAppMeta[filteredAppData.appName.trim()],
                                            warningColor = telemetryColors.warning,
                                            size = 18.dp,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.FilterList,
                                            contentDescription = null,
                                            tint = appAccent,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    Text(
                                        text = if (filteredAppData != null) {
                                            resolveDisplayAppName(
                                                rawIdentifier = filteredAppData.appName,
                                                resolvedMeta = resolvedAppMeta[filteredAppData.appName.trim()],
                                            )
                                        } else {
                                            "All apps (${content.appBreakdown.size})"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isFiltered) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isFiltered) appAccent else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isFiltered) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(CircleShape)
                                                .clickable { onSelectAppFilter(null) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Clear app filter",
                                                tint = appAccent,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = "Choose app filter",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }

                            DropdownMenu(
                                expanded = showAppMenu,
                                onDismissRequest = { showAppMenu = false },
                                modifier = Modifier.widthIn(min = 220.dp),
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "All apps",
                                            fontWeight = if (content.selectedAppFilter == null) {
                                                FontWeight.SemiBold
                                            } else {
                                                FontWeight.Normal
                                            },
                                        )
                                    },
                                    leadingIcon = if (content.selectedAppFilter == null) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    trailingIcon = {
                                        Text(
                                            text = TelemetryFormatters.formatDuration(content.summary.durationMillis),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = {
                                        showAppMenu = false
                                        onSelectAppFilter(null)
                                    },
                                )
                                content.appBreakdown.forEach { stat ->
                                    val isSelected = content.selectedAppFilter == stat.appName
                                    val isOffScreen = RecordingSessionDetail.isOffScreenApp(stat.appName)
                                    val percent = (stat.fraction * 100f).roundToInt()
                                    val meta = resolvedAppMeta[stat.appName.trim()]
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = resolveDisplayAppName(stat.appName, meta),
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isOffScreen) {
                                                    telemetryColors.warning
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        leadingIcon = {
                                            AppIconBadge(
                                                appIdentifier = stat.appName,
                                                resolvedMeta = meta,
                                                warningColor = telemetryColors.warning,
                                                size = 24.dp,
                                            )
                                        },
                                        trailingIcon = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = "${TelemetryFormatters.formatDuration(stat.durationMillis)} · $percent%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = null,
                                                        tint = if (isOffScreen) {
                                                            telemetryColors.warning
                                                        } else {
                                                            MaterialTheme.colorScheme.primary
                                                        },
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            showAppMenu = false
                                            onSelectAppFilter(stat.appName)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (showOverlaySelector) {
                        val hasOverlay = overlayMetric != null
                        Box(modifier = if (!showAppSelector) Modifier.fillMaxWidth() else Modifier) {
                            Surface(
                                onClick = { showOverlayMenu = true },
                                shape = RoundedCornerShape(10.dp),
                                color = if (hasOverlay) {
                                    secondaryColor.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (hasOverlay) {
                                    BorderStroke(1.dp, secondaryColor.copy(alpha = 0.35f))
                                } else {
                                    null
                                },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .padding(
                                            start = 10.dp,
                                            end = if (hasOverlay) 3.dp else 10.dp,
                                            top = 3.dp,
                                            bottom = 3.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (hasOverlay) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(secondaryColor),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Layers,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    Text(
                                        text = if (overlayMetric != null) {
                                            "vs ${overlayMetric.label}"
                                        } else {
                                            "Overlay"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (hasOverlay) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (hasOverlay) secondaryColor else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                    if (hasOverlay) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(CircleShape)
                                                .clickable { onSelectOverlay(null) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Clear overlay",
                                                tint = secondaryColor,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = "Choose overlay metric",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }

                            DropdownMenu(
                                expanded = showOverlayMenu,
                                onDismissRequest = { showOverlayMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("No overlay") },
                                    leadingIcon = if (overlayMetric == null) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        showOverlayMenu = false
                                        onSelectOverlay(null)
                                    },
                                )
                                availableOverlays.forEach { candidate ->
                                    val dotColor = colorFor(telemetryColors, candidate)
                                    val isSelected = overlayMetric == candidate
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = candidate.label,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        },
                                        leadingIcon = {
                                            Box(
                                                modifier = Modifier
                                                    .size(9.dp)
                                                    .clip(CircleShape)
                                                    .background(dotColor),
                                            )
                                        },
                                        trailingIcon = if (isSelected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = dotColor,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            showOverlayMenu = false
                                            onSelectOverlay(if (isSelected) null else candidate)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filteredAppData != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${TelemetryFormatters.formatDuration(filteredAppData.durationMillis)} · ${filteredAppData.sampleCount} samples",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CompactBinaryToggle(
                        firstLabel = "Highlight",
                        secondLabel = "Only app",
                        secondSelected = isolateSelectedApp,
                        onSelectSecond = onToggleIsolateApp,
                    )
                }
            }

            ScrubInspectorSlot(
                samples = content.samples,
                summary = content.summary,
                filteredAppData = filteredAppData,
                resolvedAppMeta = resolvedAppMeta,
                isIsolated = isIsolated,
                temperatureUnit = content.temperatureUnit,
                hasPlottablePoints = plotSeries.points.size >= 2,
                selectedMetric = selectedMetric,
                overlayMetric = overlayMetric,
                chartColor = chartColor,
                secondaryColor = secondaryColor,
                scrubFractionProvider = scrubFractionProvider,
                onClearScrub = { onScrubFractionChange(null) },
            )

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
                xFractions = plotSeries.xFractions,
                lineColor = chartColor,
                height = 176.dp,
                minY = plotSeries.minY,
                maxY = plotSeries.maxY,
                yAxisSteps = 4,
                yAxisValueFormatter = yAxisFormatter,
                xAxisLabels = if (isIsolated) filteredAppData.xAxisLabels else content.xAxisLabels,
                emptyLabel = if (isIsolated) {
                    val isolatedName = resolveDisplayAppName(
                        rawIdentifier = filteredAppData.appName,
                        resolvedMeta = resolvedAppMeta[filteredAppData.appName.trim()],
                    )
                    "Need at least 2 samples to plot $isolatedName"
                } else {
                    "Not enough samples to plot ${selectedMetric.label.lowercase()}"
                },
                secondaryValues = secondarySeries?.points.orEmpty(),
                secondaryXFractions = secondarySeries?.xFractions.orEmpty(),
                secondaryLineColor = secondaryColor,
                secondaryMinY = secondarySeries?.minY,
                secondaryMaxY = secondarySeries?.maxY,
                secondaryYAxisValueFormatter = secondaryYAxisFormatter,
                highlightRanges = activeHighlightRanges,
                highlightColor = activeHighlightColor,
                selectedFractionProvider = scrubFractionProvider,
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
private fun <T> SegmentedOptionBar(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Surface(
                    onClick = { if (!isSelected) onSelect(option) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(9.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = labelFor(option),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactBinaryToggle(
    firstLabel: String,
    secondLabel: String,
    secondSelected: Boolean,
    onSelectSecond: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            CompactTogglePill(
                label = firstLabel,
                selected = !secondSelected,
                onClick = { if (secondSelected) onSelectSecond(false) },
            )
            CompactTogglePill(
                label = secondLabel,
                selected = secondSelected,
                onClick = { if (!secondSelected) onSelectSecond(true) },
            )
        }
    }
}

@Composable
private fun CompactTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(7.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun ScrubInspectorSlot(
    samples: List<TelemetrySample>,
    summary: SessionSummary,
    filteredAppData: FilteredAppChartData?,
    resolvedAppMeta: Map<String, ResolvedAppMeta>,
    isIsolated: Boolean,
    temperatureUnit: TemperatureUnit,
    hasPlottablePoints: Boolean,
    selectedMetric: ChartMetric,
    overlayMetric: ChartMetric?,
    chartColor: Color,
    secondaryColor: Color,
    scrubFractionProvider: () -> Float?,
    onClearScrub: () -> Unit,
) {
    val scrubFraction = scrubFractionProvider()
    val inspectedSample = remember(samples, summary, filteredAppData, isIsolated, scrubFraction) {
        scrubFraction?.let { frac ->
            if (isIsolated && filteredAppData != null) {
                SessionDetailViewModel.findSampleAtIndexFraction(
                    samples = filteredAppData.samples,
                    fraction = frac,
                )
            } else {
                SessionDetailViewModel.findSampleAtFraction(
                    samples = samples,
                    startedAtMillis = summary.startedAtMillis,
                    durationMillis = summary.durationMillis,
                    fraction = frac,
                )
            }
        }
    }

    if (inspectedSample != null) {
        ScrubInspectorBanner(
            sample = inspectedSample,
            resolvedAppName = resolveDisplayAppName(
                rawIdentifier = inspectedSample.foregroundApp,
                resolvedMeta = resolvedAppMeta[inspectedSample.foregroundApp.trim()],
            ),
            sessionStartMillis = summary.startedAtMillis,
            temperatureUnit = temperatureUnit,
            onClear = onClearScrub,
        )
    } else if (hasPlottablePoints) {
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
    resolvedAppName: String,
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
                        resolvedAppName,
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
    resolvedMeta: ResolvedAppMeta?,
    isSelected: Boolean,
    telemetryColors: TelemetryColors,
    onClick: () -> Unit,
) {
    val isNotActive = RecordingSessionDetail.isOffScreenApp(stat.appName)
    val displayName = resolveDisplayAppName(stat.appName, resolvedMeta)
    val showPackageSubtitle = stat.appName.contains('.') &&
        !displayName.equals(stat.appName, ignoreCase = true)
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIconBadge(
                    appIdentifier = stat.appName,
                    resolvedMeta = resolvedMeta,
                    warningColor = telemetryColors.warning,
                    size = 34.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Selected on chart",
                                tint = accentColor,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isNotActive) telemetryColors.warning else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showPackageSubtitle) {
                        Text(
                            text = stat.appName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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

private const val MAX_CACHED_EXPORT_FILES = 5

internal fun pruneExportCache(
    exportDir: File,
    keepFileName: String,
    maxFiles: Int = MAX_CACHED_EXPORT_FILES,
) {
    val files = exportDir.listFiles()?.filter { it.isFile } ?: return
    val limit = maxFiles.coerceAtLeast(1)
    if (files.size <= limit) return

    val staleCandidates = files
        .filter { it.name != keepFileName }
        .sortedByDescending { it.lastModified() }
    val retainCount = (limit - 1).coerceAtLeast(0)
    for (stale in staleCandidates.drop(retainCount)) {
        stale.delete()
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
            pruneExportCache(exportDir = exportDir, keepFileName = fileName)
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
        avgPowerWatts = -4.65f,
        peakPowerWatts = -6.10f,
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
            powerWatts = -(4.1f + (index % 4) * 0.5f),
        )
    },
)

@Preview(name = "Session Detail Dark")
@Composable
private fun SessionDetailDarkPreview() {
    StrideTheme(darkTheme = true) {
        SessionDetailScreen(
            uiState = SessionDetailViewModel.buildContentState(PreviewDetail),
            onNavigateBack = {},
            onDeleteSession = {},
        )
    }
}
