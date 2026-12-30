package com.stride.monitor.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.stride.monitor.data.repository.SessionRepository
import com.stride.monitor.data.repository.SettingsRepository
import com.stride.monitor.domain.model.SessionSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

class HistoryViewModel(
    private val sessionRepository: SessionRepository,
    pageSizeFlow: Flow<Int> = flowOf(HistoryUiState.DEFAULT_PAGE_SIZE),
) : ViewModel() {

    private data class PageState(
        val page: Int,
        val forPageSize: Int? = null,
    )

    private val selectedAppFilterFlow = MutableStateFlow<String?>(null)
    private val sortOptionFlow = MutableStateFlow(HistorySortOption.NEWEST)
    private val pageState = AtomicReference(PageState(page = 1))
    private val pageSignalFlow = MutableStateFlow(0L)

    val uiState: StateFlow<HistoryUiState> = combine(
        sessionRepository.observeSessions(),
        selectedAppFilterFlow,
        sortOptionFlow,
        pageSignalFlow,
        pageSizeFlow
            .map { it.coerceAtLeast(1) }
            .distinctUntilChanged(),
    ) { allSessions, selectedApp, sortOption, _, activePageSize ->
        val current = pageState.get()
        val effectiveRequestedPage = if (
            current.forPageSize != null && current.forPageSize != activePageSize
        ) {
            pageState.compareAndSet(current, PageState(page = 1, forPageSize = activePageSize))
            1
        } else {
            if (current.forPageSize == null) {
                pageState.compareAndSet(current, current.copy(forPageSize = activePageSize))
            }
            current.page
        }
        buildHistoryUiState(
            allSessions = allSessions,
            selectedAppFilter = selectedApp,
            sortOption = sortOption,
            requestedPage = effectiveRequestedPage,
            pageSize = activePageSize,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = HistoryUiState.Loading,
        )

    fun selectAppFilter(appName: String?) {
        selectedAppFilterFlow.value = appName?.trim()?.takeIf { it.isNotEmpty() }
        resetToFirstPage()
    }

    fun selectSortOption(option: HistorySortOption) {
        if (sortOptionFlow.value == option) return
        sortOptionFlow.value = option
        resetToFirstPage()
    }

    fun goToPage(page: Int) {
        val target = page.coerceAtLeast(1)
        pageState.updateAndGet { it.copy(page = target) }
        pageSignalFlow.value += 1L
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            sessionRepository.deleteSession(sessionId)
        }
    }

    fun clearAllSessions() {
        selectedAppFilterFlow.value = null
        resetToFirstPage()
        viewModelScope.launch {
            sessionRepository.clearAllSessions()
        }
    }

    private fun resetToFirstPage() {
        pageState.updateAndGet { it.copy(page = 1) }
        pageSignalFlow.value += 1L
    }

    companion object {
        internal fun buildHistoryUiState(
            allSessions: List<SessionSummary>,
            selectedAppFilter: String?,
            sortOption: HistorySortOption,
            requestedPage: Int,
            pageSize: Int = HistoryUiState.DEFAULT_PAGE_SIZE,
        ): HistoryUiState {
            if (allSessions.isEmpty()) return HistoryUiState.Empty

            val safePageSize = pageSize.coerceAtLeast(1)
            val appCounts = LinkedHashMap<String, Int>()
            for (session in allSessions) {
                val app = session.primaryApp
                appCounts[app] = (appCounts[app] ?: 0) + 1
            }
            val availableApps = appCounts.entries
                .map { (app, count) -> HistoryAppFilterOption(appName = app, sessionCount = count) }
                .sortedWith(
                    compareByDescending<HistoryAppFilterOption> { it.sessionCount }
                        .thenBy { it.appName.lowercase() },
                )

            // If all sessions for the previously chosen app were deleted, gracefully fall back to All.
            val effectiveFilter = selectedAppFilter?.takeIf { appCounts.containsKey(it) }
            val filtered = if (effectiveFilter == null) {
                allSessions
            } else {
                allSessions.filter { it.primaryApp == effectiveFilter }
            }

            val sorted = when (sortOption) {
                HistorySortOption.NEWEST -> filtered.sortedByDescending { it.startedAtMillis }
                HistorySortOption.OLDEST -> filtered.sortedBy { it.startedAtMillis }
                HistorySortOption.LONGEST -> filtered.sortedWith(
                    compareByDescending<SessionSummary> { it.durationMillis }
                        .thenByDescending { it.startedAtMillis },
                )
                HistorySortOption.LOWEST_FPS -> filtered.sortedWith(
                    compareBy<SessionSummary> { it.avgFps }
                        .thenByDescending { it.startedAtMillis },
                )
            }

            val totalPages = ((sorted.size + safePageSize - 1) / safePageSize).coerceAtLeast(1)
            val clampedPage = requestedPage.coerceIn(1, totalPages)
            val fromIndex = ((clampedPage - 1) * safePageSize).coerceAtMost(sorted.size)
            val toIndex = (fromIndex + safePageSize).coerceAtMost(sorted.size)

            return HistoryUiState.Content(
                totalSessionCount = allSessions.size,
                filteredSessionCount = sorted.size,
                pageSessions = sorted.subList(fromIndex, toIndex),
                availableApps = availableApps,
                selectedAppFilter = effectiveFilter,
                sortOption = sortOption,
                currentPage = clampedPage,
                totalPages = totalPages,
                pageSize = safePageSize,
            )
        }

        fun provideFactory(
            sessionRepository: SessionRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                HistoryViewModel(
                    sessionRepository = sessionRepository,
                    pageSizeFlow = settingsRepository.settings.map { it.historyPageSize.count },
                )
            }
        }
    }
}
