package com.stride.monitor.ui.history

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LastPage
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.FirstPage
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberCoroutineScope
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
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TemperatureUnit
import com.stride.monitor.ui.components.AppIconBadge
import com.stride.monitor.ui.components.ResolvedAppMeta
import com.stride.monitor.ui.components.TelemetryFormatters
import com.stride.monitor.ui.components.orderedDistinctAppKeys
import com.stride.monitor.ui.components.rememberResolvedAppMetadata
import com.stride.monitor.ui.components.resolveDisplayAppName
import com.stride.monitor.ui.theme.LocalTelemetryColors
import com.stride.monitor.ui.theme.LocalTemperatureUnit
import com.stride.monitor.ui.theme.StrideTheme
import com.stride.monitor.ui.theme.TelemetryColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun HistoryRoute(
    viewModel: HistoryViewModel,
    onSessionClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    HistoryScreen(
        uiState = uiState,
        onSessionClick = onSessionClick,
        onDeleteSession = viewModel::deleteSession,
        onClearAll = viewModel::clearAllSessions,
        onSelectAppFilter = viewModel::selectAppFilter,
        onSelectSortOption = viewModel::selectSortOption,
        onSelectPage = viewModel::goToPage,
        listState = listState,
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
    onSelectAppFilter: (String?) -> Unit = {},
    onSelectSortOption: (HistorySortOption) -> Unit = {},
    onSelectPage: (Int) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    var pendingDeleteId by remember { mutableStateOf<Long?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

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
            val telemetryColors = LocalTelemetryColors.current
            val temperatureUnit = LocalTemperatureUnit.current
            val appPackages = remember(uiState.availableApps, uiState.pageSessions) {
                orderedDistinctAppKeys(
                    primary = uiState.availableApps.map { it.appName },
                    fallback = uiState.pageSessions.map { it.primaryApp },
                )
            }
            val resolvedAppMeta = rememberResolvedAppMetadata(appPackages)

            val navigateToPage: (Int) -> Unit = { targetPage ->
                if (targetPage != uiState.currentPage) {
                    onSelectPage(targetPage)
                    coroutineScope.launch {
                        listState.scrollToItem(0)
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "history_header", contentType = "history_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val countText = buildString {
                                if (uiState.selectedAppFilter != null) {
                                    append("${uiState.filteredSessionCount} of ${uiState.totalSessionCount}")
                                } else {
                                    append("${uiState.totalSessionCount} session")
                                    if (uiState.totalSessionCount != 1) append("s")
                                }
                                if (uiState.totalPages > 1) {
                                    append(" · ${uiState.pageStartIndex}–${uiState.pageEndIndex}")
                                }
                            }
                            Text(
                                text = countText,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { showClearAllDialog = true }) {
                                Text("Clear All")
                            }
                        }

                        if (uiState.totalSessionCount > 1 || uiState.selectedAppFilter != null) {
                            HistoryFilterAndSortBar(
                                availableApps = uiState.availableApps,
                                selectedAppFilter = uiState.selectedAppFilter,
                                sortOption = uiState.sortOption,
                                totalSessionCount = uiState.totalSessionCount,
                                resolvedAppMeta = resolvedAppMeta,
                                warningColor = telemetryColors.warning,
                                onSelectAppFilter = { app ->
                                    onSelectAppFilter(app)
                                    coroutineScope.launch { listState.scrollToItem(0) }
                                },
                                onSelectSortOption = { sort ->
                                    onSelectSortOption(sort)
                                    coroutineScope.launch { listState.scrollToItem(0) }
                                },
                            )
                        }

                        if (uiState.totalPages > 1) {
                            HistoryPaginationBar(
                                currentPage = uiState.currentPage,
                                totalPages = uiState.totalPages,
                                onSelectPage = navigateToPage,
                            )
                        }
                    }
                }

                items(
                    items = uiState.pageSessions,
                    key = { it.id },
                    contentType = { "session_summary_card" },
                ) { session ->
                    SessionSummaryCard(
                        session = session,
                        resolvedMeta = resolvedAppMeta[session.primaryApp.trim()],
                        telemetryColors = telemetryColors,
                        temperatureUnit = temperatureUnit,
                        onClick = { onSessionClick(session.id) },
                        onDeleteClick = { pendingDeleteId = session.id },
                    )
                }

                if (uiState.totalPages > 1) {
                    item(key = "history_bottom_pager", contentType = "history_pager") {
                        HistoryPaginationBar(
                            currentPage = uiState.currentPage,
                            totalPages = uiState.totalPages,
                            onSelectPage = navigateToPage,
                            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                        )
                    }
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
private fun HistoryFilterAndSortBar(
    availableApps: List<HistoryAppFilterOption>,
    selectedAppFilter: String?,
    sortOption: HistorySortOption,
    totalSessionCount: Int,
    resolvedAppMeta: Map<String, ResolvedAppMeta>,
    warningColor: Color,
    onSelectAppFilter: (String?) -> Unit,
    onSelectSortOption: (HistorySortOption) -> Unit,
) {
    var showAppMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    val showAppDropdown = availableApps.size > 1
    val isAppFiltered = selectedAppFilter != null
    val isCustomSort = sortOption != HistorySortOption.NEWEST

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showAppDropdown) {
            Box(modifier = Modifier.weight(1f)) {
                val activeMeta = selectedAppFilter?.let { resolvedAppMeta[it.trim()] }
                Surface(
                    onClick = { showAppMenu = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = if (isAppFiltered) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = if (isAppFiltered) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                    } else {
                        null
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .padding(
                                start = 10.dp,
                                end = if (isAppFiltered) 3.dp else 10.dp,
                                top = 3.dp,
                                bottom = 3.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (selectedAppFilter != null) {
                            AppIconBadge(
                                appIdentifier = selectedAppFilter,
                                resolvedMeta = activeMeta,
                                warningColor = warningColor,
                                size = 18.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = if (selectedAppFilter != null) {
                                resolveDisplayAppName(selectedAppFilter, activeMeta)
                            } else {
                                "All apps (${availableApps.size})"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isAppFiltered) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isAppFiltered) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isAppFiltered) {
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
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Filter by app",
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
                                fontWeight = if (selectedAppFilter == null) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        leadingIcon = if (selectedAppFilter == null) {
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
                                text = "$totalSessionCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = {
                            showAppMenu = false
                            onSelectAppFilter(null)
                        },
                    )
                    availableApps.forEach { option ->
                        val isSelected = selectedAppFilter == option.appName
                        val meta = resolvedAppMeta[option.appName.trim()]
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = resolveDisplayAppName(option.appName, meta),
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                AppIconBadge(
                                    appIdentifier = option.appName,
                                    resolvedMeta = meta,
                                    warningColor = warningColor,
                                    size = 24.dp,
                                )
                            },
                            trailingIcon = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "${option.sessionCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            },
                            onClick = {
                                showAppMenu = false
                                onSelectAppFilter(option.appName)
                            },
                        )
                    }
                }
            }
        }

        Box(modifier = if (!showAppDropdown) Modifier.fillMaxWidth() else Modifier) {
            Surface(
                onClick = { showSortMenu = true },
                shape = RoundedCornerShape(10.dp),
                color = if (isCustomSort) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = if (isCustomSort) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                } else {
                    null
                },
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Sort,
                        contentDescription = null,
                        tint = if (isCustomSort) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = sortOption.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCustomSort) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isCustomSort) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Sort sessions",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            DropdownMenu(
                expanded = showSortMenu,
                onDismissRequest = { showSortMenu = false },
            ) {
                HistorySortOption.entries.forEach { option ->
                    val isSelected = option == sortOption
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.label,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            showSortMenu = false
                            onSelectSortOption(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryPaginationBar(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visiblePages = remember(currentPage, totalPages) {
        computeVisiblePageNumbers(currentPage = currentPage, totalPages = totalPages)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onSelectPage(1) },
                    enabled = currentPage > 1,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FirstPage,
                        contentDescription = "First page",
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = { onSelectPage(currentPage - 1) },
                    enabled = currentPage > 1,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "Previous page",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visiblePages.forEach { page ->
                    val isSelected = page == currentPage
                    Surface(
                        onClick = { onSelectPage(page) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            Color.Transparent
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(min = 30.dp)
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$page",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onSelectPage(currentPage + 1) },
                    enabled = currentPage < totalPages,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Next page",
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = { onSelectPage(totalPages) },
                    enabled = currentPage < totalPages,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.LastPage,
                        contentDescription = "Last page",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

internal fun computeVisiblePageNumbers(
    currentPage: Int,
    totalPages: Int,
    maxVisible: Int = 5,
): List<Int> {
    if (totalPages <= 0) return emptyList()
    val window = maxVisible.coerceAtLeast(1).coerceAtMost(totalPages)
    val clamped = currentPage.coerceIn(1, totalPages)
    val half = window / 2
    val start = (clamped - half).coerceIn(1, (totalPages - window + 1).coerceAtLeast(1))
    val end = (start + window - 1).coerceAtMost(totalPages)
    return (start..end).toList()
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
    resolvedMeta: ResolvedAppMeta?,
    telemetryColors: TelemetryColors,
    temperatureUnit: TemperatureUnit,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIconBadge(
                    appIdentifier = session.primaryApp,
                    resolvedMeta = resolvedMeta,
                    warningColor = telemetryColors.warning,
                    size = 40.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolveDisplayAppName(session.primaryApp, resolvedMeta),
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
                modifier = Modifier.fillMaxWidth(),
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
                    modifier = Modifier.weight(1f),
                )

                SummaryChip(
                    icon = Icons.Rounded.DeviceThermostat,
                    label = TelemetryFormatters.formatTemperature(session.maxTempCelsius, temperatureUnit),
                    subLabel = "Peak temp",
                    tint = telemetryColors.thermal,
                    modifier = Modifier.weight(1f),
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
                    modifier = Modifier.weight(1f),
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
        avgPowerWatts = -4.6f,
        peakPowerWatts = -6.2f,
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
    StrideTheme(darkTheme = true) {
        Surface {
            HistoryScreen(
                uiState = HistoryUiState.Content(
                    totalSessionCount = 24,
                    filteredSessionCount = 24,
                    pageSessions = PreviewSessions,
                    availableApps = listOf(
                        HistoryAppFilterOption("com.miHoYo.GenshinImpact", 14),
                        HistoryAppFilterOption("com.google.android.youtube", 10),
                    ),
                    currentPage = 1,
                    totalPages = 3,
                ),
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
    StrideTheme(darkTheme = false) {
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
