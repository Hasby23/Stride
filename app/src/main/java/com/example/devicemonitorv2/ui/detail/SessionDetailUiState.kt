package com.example.devicemonitorv2.ui.detail

import com.example.devicemonitorv2.domain.model.AppUsageStat
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.domain.model.TemperatureUnit

data class ChartSeriesData(
    val points: List<Float>,
    val minLabel: String,
    val avgLabel: String,
    val maxLabel: String,
    val minY: Float?,
    val maxY: Float?,
)

sealed interface SessionDetailUiState {
    data object Loading : SessionDetailUiState
    data object NotFound : SessionDetailUiState
    data class Content(
        val summary: SessionSummary,
        val samples: List<TelemetrySample>,
        val temperatureUnit: TemperatureUnit,
        val fpsSeries: ChartSeriesData,
        val powerSeries: ChartSeriesData,
        val temperatureSeries: ChartSeriesData,
        val batterySeries: ChartSeriesData,
        val xAxisLabels: List<String>,
        val appBreakdown: List<AppUsageStat>,
    ) : SessionDetailUiState
}
