package com.stride.monitor.ui.history

import com.stride.monitor.domain.model.HistoryPageSizeOption
import com.stride.monitor.domain.model.SessionSummary

enum class HistorySortOption(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    LONGEST("Longest"),
    LOWEST_FPS("Lowest FPS"),
}

data class HistoryAppFilterOption(
    val appName: String,
    val sessionCount: Int,
)

sealed interface HistoryUiState {
    data object Loading : HistoryUiState
    data object Empty : HistoryUiState
    data class Content(
        val totalSessionCount: Int,
        val filteredSessionCount: Int,
        val pageSessions: List<SessionSummary>,
        val availableApps: List<HistoryAppFilterOption> = emptyList(),
        val selectedAppFilter: String? = null,
        val sortOption: HistorySortOption = HistorySortOption.NEWEST,
        val currentPage: Int = 1,
        val totalPages: Int = 1,
        val pageSize: Int = DEFAULT_PAGE_SIZE,
    ) : HistoryUiState {
        val pageStartIndex: Int
            get() = if (filteredSessionCount == 0) 0 else ((currentPage - 1) * pageSize) + 1

        val pageEndIndex: Int
            get() = if (filteredSessionCount == 0) 0 else (pageStartIndex + pageSessions.size - 1)
    }

    companion object {
        val DEFAULT_PAGE_SIZE: Int = HistoryPageSizeOption.TEN.count
    }
}
