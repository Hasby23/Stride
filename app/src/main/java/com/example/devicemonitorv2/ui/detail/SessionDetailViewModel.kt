package com.example.devicemonitorv2.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.devicemonitorv2.data.local.computeSessionOnePercentLowFps
import com.example.devicemonitorv2.data.repository.SessionRepository
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import com.example.devicemonitorv2.ui.components.downsampleMinMax
import com.example.devicemonitorv2.ui.components.niceFpsAxisMax
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class SessionDetailViewModel(
    private val sessionId: Long,
    private val sessionRepository: SessionRepository,
    temperatureUnitFlow: Flow<TemperatureUnit> = flowOf(TemperatureUnit.CELSIUS),
) : ViewModel() {

    val uiState: StateFlow<SessionDetailUiState> = combine(
        sessionRepository.observeSessionDetail(sessionId),
        temperatureUnitFlow.distinctUntilChanged(),
    ) { detail, tempUnit ->
        if (detail == null) {
            SessionDetailUiState.NotFound
        } else {
            buildContentState(detail, tempUnit)
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SessionDetailUiState.Loading,
        )

    fun deleteSession(onDeleted: () -> Unit) {
        viewModelScope.launch {
            sessionRepository.deleteSession(sessionId)
            onDeleted()
        }
    }

    companion object {
        fun buildContentState(
            detail: RecordingSessionDetail,
            temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
        ): SessionDetailUiState.Content {
            val samples = detail.samples.sortedBy { it.timestampMillis }
            val built = buildSeriesForSamples(
                orderedSamples = samples,
                temperatureUnit = temperatureUnit,
                durationMillis = detail.summary.durationMillis,
                summaryOverride = detail.summary,
            )

            return SessionDetailUiState.Content(
                summary = detail.summary,
                samples = samples,
                temperatureUnit = temperatureUnit,
                fpsSeries = built.fpsSeries,
                powerSeries = built.powerSeries,
                temperatureSeries = built.temperatureSeries,
                batterySeries = built.batterySeries,
                xAxisLabels = built.xAxisLabels,
                appBreakdown = detail.appBreakdown,
            )
        }

        /**
         * Builds per-app highlight ranges (on the full session timeline) and isolated metric series
         * for [targetApp] when the user taps an entry in the Foreground Apps breakdown.
         */
        fun buildFilteredAppChartData(
            content: SessionDetailUiState.Content,
            targetApp: String,
        ): FilteredAppChartData? {
            val matchingSamples = content.samples.filter { sample ->
                sample.foregroundApp.ifBlank { RecordingSessionDetail.UNKNOWN_APP } == targetApp
            }
            if (matchingSamples.isEmpty()) return null

            val appStat = content.appBreakdown.firstOrNull { it.appName == targetApp }
            val durationMillis = appStat?.durationMillis ?: if (matchingSamples.size >= 2) {
                (matchingSamples.last().timestampMillis - matchingSamples.first().timestampMillis)
                    .coerceAtLeast(0L)
            } else {
                0L
            }

            val built = buildSeriesForSamples(
                orderedSamples = matchingSamples,
                temperatureUnit = content.temperatureUnit,
                durationMillis = durationMillis,
                summaryOverride = null,
            )
            val highlightRanges = computeAppHighlightRanges(
                samples = content.samples,
                targetApp = targetApp,
                startedAtMillis = content.summary.startedAtMillis,
                durationMillis = content.summary.durationMillis,
            )

            return FilteredAppChartData(
                appName = targetApp,
                sampleCount = matchingSamples.size,
                durationMillis = durationMillis,
                samples = matchingSamples,
                fpsSeries = built.fpsSeries,
                powerSeries = built.powerSeries,
                temperatureSeries = built.temperatureSeries,
                batterySeries = built.batterySeries,
                onePercentLowFps = built.onePercentLowFps,
                xAxisLabels = built.xAxisLabels,
                highlightRanges = highlightRanges,
            )
        }

        /**
         * Computes merged normalized `[0f..1f]` timeline ranges where [targetApp] was active,
         * matching [RecordingSessionDetail.appBreakdown]'s midpoint transition boundaries.
         */
        fun computeAppHighlightRanges(
            samples: List<TelemetrySample>,
            targetApp: String,
            startedAtMillis: Long,
            durationMillis: Long,
        ): List<ClosedFloatingPointRange<Float>> {
            if (samples.isEmpty()) return emptyList()
            if (samples.size == 1) {
                val app = samples[0].foregroundApp.ifBlank { RecordingSessionDetail.UNKNOWN_APP }
                return if (app == targetApp) listOf(0f..1f) else emptyList()
            }

            fun sampleFraction(index: Int): Float = if (durationMillis > 0L) {
                ((samples[index].timestampMillis - startedAtMillis).toFloat() / durationMillis.toFloat())
                    .coerceIn(0f, 1f)
            } else {
                index.toFloat() / samples.lastIndex.toFloat()
            }

            val ranges = mutableListOf<ClosedFloatingPointRange<Float>>()
            var runStart: Float? = null
            var runEnd = 0f

            for (i in samples.indices) {
                val app = samples[i].foregroundApp.ifBlank { RecordingSessionDetail.UNKNOWN_APP }
                if (app == targetApp) {
                    val left = if (i == 0) 0f else (sampleFraction(i - 1) + sampleFraction(i)) * 0.5f
                    val right = if (i == samples.lastIndex) 1f else (sampleFraction(i) + sampleFraction(i + 1)) * 0.5f
                    if (runStart == null) {
                        runStart = left
                        runEnd = right
                    } else {
                        runEnd = maxOf(runEnd, right)
                    }
                } else if (runStart != null) {
                    ranges.add(expandMinVisibleSpan(runStart, runEnd))
                    runStart = null
                }
            }

            if (runStart != null) {
                ranges.add(expandMinVisibleSpan(runStart, runEnd))
            }

            return ranges
        }

        private fun expandMinVisibleSpan(start: Float, end: Float): ClosedFloatingPointRange<Float> {
            val s = start.coerceIn(0f, 1f)
            val e = end.coerceIn(s, 1f)
            if (e - s >= MIN_HIGHLIGHT_SPAN_FRACTION) return s..e
            val mid = (s + e) * 0.5f
            val half = MIN_HIGHLIGHT_SPAN_FRACTION * 0.5f
            val expandedStart = (mid - half).coerceIn(0f, 1f - MIN_HIGHLIGHT_SPAN_FRACTION)
            val expandedEnd = (expandedStart + MIN_HIGHLIGHT_SPAN_FRACTION).coerceIn(expandedStart, 1f)
            return expandedStart..expandedEnd
        }

        private data class BuiltSeriesBundle(
            val fpsSeries: ChartSeriesData,
            val powerSeries: ChartSeriesData,
            val temperatureSeries: ChartSeriesData,
            val batterySeries: ChartSeriesData,
            val onePercentLowFps: Int?,
            val xAxisLabels: List<String>,
        )

        private fun buildSeriesForSamples(
            orderedSamples: List<TelemetrySample>,
            temperatureUnit: TemperatureUnit,
            durationMillis: Long,
            summaryOverride: SessionSummary?,
        ): BuiltSeriesBundle {
            val fpsRaw = ArrayList<Float>(orderedSamples.size)
            val powerRaw = ArrayList<Float>(orderedSamples.size)
            val tempDisplayRaw = ArrayList<Float>(orderedSamples.size)
            val batteryRaw = ArrayList<Float>(orderedSamples.size)

            var fpsSum = 0L
            var fpsMin = Int.MAX_VALUE
            var fpsMax = Int.MIN_VALUE

            var powerSum = 0.0
            var powerMin = Float.POSITIVE_INFINITY
            var powerMax = Float.NEGATIVE_INFINITY

            var tempCelsiusSum = 0.0
            var tempCelsiusMin = Float.POSITIVE_INFINITY
            var tempCelsiusMax = Float.NEGATIVE_INFINITY
            var tempDisplayMin = Float.POSITIVE_INFINITY
            var tempDisplayMax = Float.NEGATIVE_INFINITY

            var batterySum = 0L
            var batteryMin = Int.MAX_VALUE
            var batteryMax = Int.MIN_VALUE

            for (i in orderedSamples.indices) {
                val sample = orderedSamples[i]
                fpsRaw.add(sample.fps.toFloat())
                fpsSum += sample.fps
                if (sample.fps < fpsMin) fpsMin = sample.fps
                if (sample.fps > fpsMax) fpsMax = sample.fps

                val power = sample.powerWatts?.takeIf { it.isFinite() && it >= 0f }
                if (power != null) {
                    powerRaw.add(power)
                    powerSum += power
                    if (power < powerMin) powerMin = power
                    if (power > powerMax) powerMax = power
                }

                val tempC = sample.batteryTempCelsius
                if (tempC != null) {
                    val tempDisplay = TelemetryFormatters.celsiusToDisplayTemp(tempC, temperatureUnit)
                    tempDisplayRaw.add(tempDisplay)
                    tempCelsiusSum += tempC
                    if (tempC < tempCelsiusMin) tempCelsiusMin = tempC
                    if (tempC > tempCelsiusMax) tempCelsiusMax = tempC
                    if (tempDisplay < tempDisplayMin) tempDisplayMin = tempDisplay
                    if (tempDisplay > tempDisplayMax) tempDisplayMax = tempDisplay
                }

                val battery = sample.batteryPercent
                if (battery != null) {
                    batteryRaw.add(battery.toFloat())
                    batterySum += battery
                    if (battery < batteryMin) batteryMin = battery
                    if (battery > batteryMax) batteryMax = battery
                }
            }

            val hasFps = orderedSamples.isNotEmpty()
            val resolvedMinFps = summaryOverride?.minFps ?: if (hasFps) fpsMin else 0
            val resolvedAvgFps = summaryOverride?.avgFps ?: if (hasFps) fpsSum.toFloat() / orderedSamples.size else 0f
            val resolvedMaxFps = summaryOverride?.maxFps ?: if (hasFps) fpsMax else 0
            val resolvedOnePercentLow = summaryOverride?.onePercentLowFps ?: if (hasFps) {
                computeSessionOnePercentLowFps(orderedSamples, resolvedAvgFps).takeIf { it > 0 }
            } else {
                null
            }

            val fpsSeries = ChartSeriesData(
                points = downsampleMinMax(fpsRaw),
                minLabel = if (hasFps) "$resolvedMinFps" else "--",
                avgLabel = if (hasFps) String.format(Locale.US, "%.1f", resolvedAvgFps) else "--",
                maxLabel = if (hasFps) "$resolvedMaxFps" else "--",
                minY = 0f,
                maxY = niceFpsAxisMax(resolvedMaxFps),
            )

            val hasPower = powerRaw.isNotEmpty()
            val powerAxisMax = if (hasPower) {
                niceFourStepUpperBound(powerMax, minUpper = 4f, stepQuantum = 2f)
            } else {
                null
            }
            val powerSeries = ChartSeriesData(
                points = downsampleMinMax(powerRaw),
                minLabel = TelemetryFormatters.formatPowerWatts(powerMin.takeIf { hasPower }),
                avgLabel = TelemetryFormatters.formatPowerWatts(
                    summaryOverride?.avgPowerWatts
                        ?: if (hasPower) (powerSum / powerRaw.size).toFloat() else null,
                ),
                maxLabel = TelemetryFormatters.formatPowerWatts(
                    summaryOverride?.peakPowerWatts ?: powerMax.takeIf { hasPower },
                ),
                minY = 0f,
                maxY = powerAxisMax,
            )

            val hasTemp = tempDisplayRaw.isNotEmpty()
            val tempAxisMin = if (hasTemp) floor(tempDisplayMin - 1f).coerceAtLeast(0f) else null
            val tempAxisMax = if (hasTemp && tempAxisMin != null) {
                val rawSpan = ceil(tempDisplayMax + 1f) - tempAxisMin
                val step = ceil(rawSpan / 4f).coerceAtLeast(1f)
                tempAxisMin + step * 4f
            } else {
                null
            }
            val temperatureSeries = ChartSeriesData(
                points = downsampleMinMax(tempDisplayRaw),
                minLabel = TelemetryFormatters.formatTemperature(
                    summaryOverride?.minTempCelsius ?: tempCelsiusMin.takeIf { hasTemp },
                    temperatureUnit,
                ),
                avgLabel = TelemetryFormatters.formatTemperature(
                    if (hasTemp) (tempCelsiusSum / tempDisplayRaw.size).toFloat() else null,
                    temperatureUnit,
                ),
                maxLabel = TelemetryFormatters.formatTemperature(
                    summaryOverride?.maxTempCelsius ?: tempCelsiusMax.takeIf { hasTemp },
                    temperatureUnit,
                ),
                minY = tempAxisMin,
                maxY = tempAxisMax,
            )

            val hasBattery = batteryRaw.isNotEmpty()
            val batterySeries = ChartSeriesData(
                points = downsampleMinMax(batteryRaw),
                minLabel = TelemetryFormatters.formatBatteryPercent(
                    if (hasBattery) batteryMin else null,
                ),
                avgLabel = TelemetryFormatters.formatBatteryPercent(
                    if (hasBattery) (batterySum / batteryRaw.size).toInt() else null,
                ),
                maxLabel = TelemetryFormatters.formatBatteryPercent(
                    if (hasBattery) batteryMax else null,
                ),
                minY = 0f,
                maxY = 100f,
            )

            val xAxisLabels = when {
                durationMillis >= 2_000L -> listOf(
                    "0s",
                    TelemetryFormatters.formatDuration(durationMillis / 2L),
                    TelemetryFormatters.formatDuration(durationMillis),
                )
                durationMillis > 0L -> listOf(
                    "0s",
                    TelemetryFormatters.formatDuration(durationMillis),
                )
                else -> emptyList()
            }

            return BuiltSeriesBundle(
                fpsSeries = fpsSeries,
                powerSeries = powerSeries,
                temperatureSeries = temperatureSeries,
                batterySeries = batterySeries,
                onePercentLowFps = resolvedOnePercentLow,
                xAxisLabels = xAxisLabels,
            )
        }

        /**
         * Maps a normalized scrub [fraction] (`0f..1f`) by sample index (used in isolated
         * single-app chart mode where samples may span disjoint visits to the same app).
         */
        fun findSampleAtIndexFraction(
            samples: List<TelemetrySample>,
            fraction: Float,
        ): TelemetrySample? {
            if (samples.isEmpty()) return null
            if (samples.size == 1) return samples[0]
            val index = (fraction.coerceIn(0f, 1f) * samples.lastIndex)
                .roundToInt()
                .coerceIn(0, samples.lastIndex)
            return samples[index]
        }

        private const val MIN_HIGHLIGHT_SPAN_FRACTION = 0.008f

        /**
         * Finds the raw [TelemetrySample] closest to a normalized horizontal scrub [fraction]
         * (`0f..1f`) across the session timeline.
         */
        fun findSampleAtFraction(
            samples: List<TelemetrySample>,
            startedAtMillis: Long,
            durationMillis: Long,
            fraction: Float,
        ): TelemetrySample? {
            if (samples.isEmpty()) return null
            val clamped = fraction.coerceIn(0f, 1f)
            if (samples.size == 1) return samples[0]

            if (durationMillis <= 0L) {
                val index = (clamped * samples.lastIndex).roundToInt().coerceIn(0, samples.lastIndex)
                return samples[index]
            }

            val targetTimestamp = startedAtMillis + (durationMillis * clamped).toLong()
            var low = 0
            var high = samples.lastIndex
            while (low < high) {
                val mid = (low + high) ushr 1
                if (samples[mid].timestampMillis < targetTimestamp) {
                    low = mid + 1
                } else {
                    high = mid
                }
            }

            if (low == 0) return samples[0]
            val prev = samples[low - 1]
            val curr = samples[low]
            return if (abs(targetTimestamp - prev.timestampMillis) <= abs(curr.timestampMillis - targetTimestamp)) {
                prev
            } else {
                curr
            }
        }

        private fun niceFourStepUpperBound(
            maxValue: Float,
            minUpper: Float,
            stepQuantum: Float,
        ): Float {
            val padded = (maxValue * 1.15f).coerceAtLeast(minUpper)
            val units = ceil(padded / stepQuantum)
            return units * stepQuantum
        }

        fun provideFactory(
            sessionId: Long,
            sessionRepository: SessionRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SessionDetailViewModel(
                    sessionId = sessionId,
                    sessionRepository = sessionRepository,
                    temperatureUnitFlow = settingsRepository.settings.map { it.temperatureUnit },
                )
            }
        }
    }
}
