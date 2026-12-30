package com.stride.monitor.domain.model

data class TelemetrySample(
    val timestampMillis: Long,
    val fps: Int,
    val batteryPercent: Int?,
    val batteryTempCelsius: Float?,
    val foregroundApp: String,
    val frameTimeMs: Float? = null,
    val onePercentLowFps: Int? = null,
    val powerWatts: Float? = null,
)

data class SessionSummary(
    val id: Long,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val sampleCount: Int,
    val avgFps: Float,
    val minFps: Int,
    val maxFps: Int,
    val minTempCelsius: Float?,
    val maxTempCelsius: Float?,
    val startBatteryPercent: Int?,
    val endBatteryPercent: Int?,
    val primaryApp: String,
    val onePercentLowFps: Int? = null,
    val avgFrameTimeMs: Float? = null,
    val avgPowerWatts: Float? = null,
    val peakPowerWatts: Float? = null,
) {
    val durationMillis: Long
        get() = (endedAtMillis - startedAtMillis).coerceAtLeast(0L)
}

data class RecordingSessionDetail(
    val summary: SessionSummary,
    val samples: List<TelemetrySample>,
) {
    val appBreakdown: List<AppUsageStat>
        get() = computeAppBreakdown(samples)

    companion object {
        const val UNKNOWN_APP = "Unknown"
        const val IN_BACKGROUND_APP = "In background"

        fun isOffScreenApp(appName: String): Boolean {
            val trimmed = appName.trim()
            return trimmed.equals(IN_BACKGROUND_APP, ignoreCase = true) ||
                trimmed.equals("Not active", ignoreCase = true)
        }

        fun computeAppBreakdown(samples: List<TelemetrySample>): List<AppUsageStat> {
            if (samples.isEmpty()) return emptyList()

            val ordered = samples.sortedByTimestampIfNeeded()
            val countsByApp = LinkedHashMap<String, Int>()
            val durationByApp = LinkedHashMap<String, Long>()

            for (sample in ordered) {
                val app = sample.foregroundApp.ifBlank { UNKNOWN_APP }
                countsByApp[app] = (countsByApp[app] ?: 0) + 1
                durationByApp.putIfAbsent(app, 0L)
            }

            var totalDurationMillis = 0L
            for (i in 0 until ordered.lastIndex) {
                val delta = (ordered[i + 1].timestampMillis - ordered[i].timestampMillis)
                    .coerceAtLeast(0L)
                if (delta == 0L) continue

                totalDurationMillis += delta
                val currentApp = ordered[i].foregroundApp.ifBlank { UNKNOWN_APP }
                val nextApp = ordered[i + 1].foregroundApp.ifBlank { UNKNOWN_APP }
                if (currentApp == nextApp) {
                    durationByApp[currentApp] = (durationByApp[currentApp] ?: 0L) + delta
                } else {
                    val firstHalf = delta / 2L
                    val secondHalf = delta - firstHalf
                    durationByApp[currentApp] = (durationByApp[currentApp] ?: 0L) + firstHalf
                    durationByApp[nextApp] = (durationByApp[nextApp] ?: 0L) + secondHalf
                }
            }

            val totalSamples = ordered.size.toFloat()
            return countsByApp.entries
                .map { (app, count) ->
                    val appDuration = durationByApp[app] ?: 0L
                    val fraction = if (totalDurationMillis > 0L) {
                        appDuration.toFloat() / totalDurationMillis.toFloat()
                    } else {
                        count.toFloat() / totalSamples
                    }
                    AppUsageStat(
                        appName = app,
                        sampleCount = count,
                        durationMillis = appDuration,
                        fraction = fraction,
                    )
                }
                .sortedWith(
                    compareByDescending<AppUsageStat> { it.durationMillis }
                        .thenByDescending { it.sampleCount },
                )
        }
    }
}

internal fun List<TelemetrySample>.sortedByTimestampIfNeeded(): List<TelemetrySample> {
    for (i in 1 until size) {
        if (this[i].timestampMillis < this[i - 1].timestampMillis) {
            return sortedBy { it.timestampMillis }
        }
    }
    return this
}

data class AppUsageStat(
    val appName: String,
    val sampleCount: Int,
    val durationMillis: Long,
    val fraction: Float,
)
