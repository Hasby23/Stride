package com.stride.monitor.ui.history

import com.stride.monitor.domain.model.SessionSummary

sealed interface HistoryUiState {
    data object Loading : HistoryUiState
    data object Empty : HistoryUiState
    data class Content(val sessions: List<SessionSummary>) : HistoryUiState
}
