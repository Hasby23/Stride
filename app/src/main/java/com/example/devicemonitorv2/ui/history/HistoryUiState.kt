package com.example.devicemonitorv2.ui.history

import com.example.devicemonitorv2.domain.model.SessionSummary

sealed interface HistoryUiState {
    data object Loading : HistoryUiState
    data object Empty : HistoryUiState
    data class Content(val sessions: List<SessionSummary>) : HistoryUiState
}
