package com.example.devicemonitorv2.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.devicemonitorv2.data.repository.SessionRepository
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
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
            val fpsRaw = ArrayList<Float>(samples.size)
            val powerRaw = ArrayList<Float>(samples.size)
            val tempDisplayRaw = ArrayList<Float>(samples.size)
            val batteryRaw = ArrayList<Float>(samples.size)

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

            for (i in samples.indices) {
                val sample = samples[i]
                fpsRaw.add(sample.fps.toFloat())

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

            val fpsSeries = ChartSeriesData(
                points = downsampleMinMax(fpsRaw),
                minLabel = "${detail.summary.minFps}",
                avgLabel = String.format(Locale.US, "%.1f", detail.summary.avgFps),
                maxLabel = "${detail.summary.maxFps}",
                minY = 0f,
                maxY = niceFpsAxisMax(detail.summary.maxFps),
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
                    detail.summary.avgPowerWatts
                        ?: if (hasPower) (powerSum / powerRaw.size).toFloat() else null,
                ),
                maxLabel = TelemetryFormatters.formatPowerWatts(
                    detail.summary.peakPowerWatts ?: powerMax.takeIf { hasPower },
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
                    detail.summary.minTempCelsius ?: tempCelsiusMin.takeIf { hasTemp },
                    temperatureUnit,
                ),
                avgLabel = TelemetryFormatters.formatTemperature(
                    if (hasTemp) (tempCelsiusSum / tempDisplayRaw.size).toFloat() else null,
                    temperatureUnit,
                ),
                maxLabel = TelemetryFormatters.formatTemperature(
                    detail.summary.maxTempCelsius ?: tempCelsiusMax.takeIf { hasTemp },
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

            val durationMs = detail.summary.durationMillis
            val xAxisLabels = when {
                durationMs >= 2_000L -> listOf(
                    "0s",
                    TelemetryFormatters.formatDuration(durationMs / 2L),
                    TelemetryFormatters.formatDuration(durationMs),
                )
                durationMs > 0L -> listOf(
                    "0s",
                    TelemetryFormatters.formatDuration(durationMs),
                )
                else -> emptyList()
            }

            return SessionDetailUiState.Content(
                summary = detail.summary,
                samples = samples,
                temperatureUnit = temperatureUnit,
                fpsSeries = fpsSeries,
                powerSeries = powerSeries,
                temperatureSeries = temperatureSeries,
                batterySeries = batterySeries,
                xAxisLabels = xAxisLabels,
                appBreakdown = detail.appBreakdown,
            )
        }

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
