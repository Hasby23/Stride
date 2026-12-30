package com.stride.monitor.ui.detail

import com.stride.monitor.domain.model.AppUsageStat
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.domain.model.TemperatureUnit

data class ChartSeriesData(
    val points: List<Float>,
    val minLabel: String,
    val avgLabel: String,
    val maxLabel: String,
    val minY: Float?,
    val maxY: Float?,
    val xFractions: List<Float> = emptyList(),
)

data class FilteredAppChartData(
    val appName: String,
    val sampleCount: Int,
    val durationMillis: Long,
    val samples: List<TelemetrySample>,
    val fpsSeries: ChartSeriesData,
    val powerSeries: ChartSeriesData,
    val temperatureSeries: ChartSeriesData,
    val batterySeries: ChartSeriesData,
    val onePercentLowFps: Int?,
    val xAxisLabels: List<String>,
    val highlightRanges: List<ClosedFloatingPointRange<Float>>,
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
        val selectedAppFilter: String? = null,
        val filteredAppData: FilteredAppChartData? = null,
    ) : SessionDetailUiState
}
