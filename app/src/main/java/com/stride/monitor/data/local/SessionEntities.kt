package com.stride.monitor.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.domain.model.sortedByTimestampIfNeeded
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@Entity(tableName = "recording_sessions")
data class RecordingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    @ColumnInfo(defaultValue = "0") val isInProgress: Boolean = false,
    val onePercentLowFps: Int? = null,
    val avgFrameTimeMs: Float? = null,
    val avgPowerWatts: Float? = null,
    val peakPowerWatts: Float? = null,
)

@Entity(
    tableName = "telemetry_samples",
    foreignKeys = [
        ForeignKey(
            entity = RecordingSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionId", "timestampMillis"])],
)
data class TelemetrySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val timestampMillis: Long,
    val fps: Int,
    val batteryPercent: Int?,
    val batteryTempCelsius: Float?,
    val foregroundApp: String,
    val frameTimeMs: Float? = null,
    val onePercentLowFps: Int? = null,
    val powerWatts: Float? = null,
)

data class SessionWithSamplesEntity(
    @Embedded val session: RecordingSessionEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "sessionId",
    )
    val samples: List<TelemetrySampleEntity>,
)

fun RecordingSessionEntity.toDomain(): SessionSummary = SessionSummary(
    id = id,
    startedAtMillis = startedAtMillis,
    endedAtMillis = endedAtMillis,
    sampleCount = sampleCount,
    avgFps = avgFps,
    minFps = minFps,
    maxFps = maxFps,
    minTempCelsius = minTempCelsius,
    maxTempCelsius = maxTempCelsius,
    startBatteryPercent = startBatteryPercent,
    endBatteryPercent = endBatteryPercent,
    primaryApp = primaryApp,
    onePercentLowFps = onePercentLowFps,
    avgFrameTimeMs = avgFrameTimeMs,
    avgPowerWatts = avgPowerWatts,
    peakPowerWatts = peakPowerWatts,
)

fun TelemetrySampleEntity.toDomain(): TelemetrySample = TelemetrySample(
    timestampMillis = timestampMillis,
    fps = fps,
    batteryPercent = batteryPercent,
    batteryTempCelsius = batteryTempCelsius,
    foregroundApp = foregroundApp,
    frameTimeMs = frameTimeMs,
    onePercentLowFps = onePercentLowFps,
    powerWatts = powerWatts,
)

fun SessionWithSamplesEntity.toDomain(): RecordingSessionDetail {
    var alreadySorted = true
    for (i in 1 until samples.size) {
        if (samples[i].timestampMillis < samples[i - 1].timestampMillis) {
            alreadySorted = false
            break
        }
    }
    val ordered = if (alreadySorted) samples else samples.sortedBy { it.timestampMillis }
    return RecordingSessionDetail(
        summary = session.toDomain(),
        samples = ordered.map { it.toDomain() },
    )
}

fun TelemetrySample.toEntity(sessionId: Long = 0L): TelemetrySampleEntity = TelemetrySampleEntity(
    sessionId = sessionId,
    timestampMillis = timestampMillis,
    fps = fps,
    batteryPercent = batteryPercent,
    batteryTempCelsius = batteryTempCelsius,
    foregroundApp = foregroundApp,
    frameTimeMs = frameTimeMs,
    onePercentLowFps = onePercentLowFps,
    powerWatts = powerWatts,
)

fun buildSessionSummaryEntity(
    samples: List<TelemetrySample>,
    sessionId: Long = 0L,
): RecordingSessionEntity? {
    if (samples.isEmpty()) return null

    val ordered = samples.sortedByTimestampIfNeeded()
    val fpsValues = ordered.map { it.fps }
    val tempValues = ordered.mapNotNull { it.batteryTempCelsius }
    val batteryValues = ordered.mapNotNull { it.batteryPercent }
    val frameTimeValues = ordered.mapNotNull { it.frameTimeMs?.takeIf { ms -> ms > 0f } }
    val powerValues = ordered.mapNotNull { it.powerWatts?.takeIf { w -> w.isFinite() && abs(w) <= 200f } }

    val avgFps = fpsValues.average().toFloat()
    val onePercentLowFps = computeSessionOnePercentLowFps(ordered, avgFps)
    val avgFrameTimeMs = when {
        frameTimeValues.isNotEmpty() -> frameTimeValues.average().toFloat()
        avgFps > 0f -> 1_000f / avgFps
        else -> null
    }
    val avgPowerWatts = if (powerValues.isNotEmpty()) powerValues.average().toFloat() else null
    val peakPowerWatts = powerValues.maxByOrNull { abs(it) }

    val nonBlankApps = ordered
        .map { it.foregroundApp.trim() }
        .filter { it.isNotBlank() }
    val activeApps = nonBlankApps.filterNot {
        RecordingSessionDetail.isOffScreenApp(it)
    }
    val primaryApp = (if (activeApps.isNotEmpty()) activeApps else nonBlankApps)
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
        ?: RecordingSessionDetail.UNKNOWN_APP

    return RecordingSessionEntity(
        id = sessionId,
        startedAtMillis = ordered.first().timestampMillis,
        endedAtMillis = ordered.last().timestampMillis,
        sampleCount = ordered.size,
        avgFps = avgFps,
        minFps = fpsValues.min(),
        maxFps = fpsValues.max(),
        minTempCelsius = tempValues.minOrNull(),
        maxTempCelsius = tempValues.maxOrNull(),
        startBatteryPercent = batteryValues.firstOrNull(),
        endBatteryPercent = batteryValues.lastOrNull(),
        primaryApp = primaryApp,
        isInProgress = false,
        onePercentLowFps = onePercentLowFps,
        avgFrameTimeMs = avgFrameTimeMs,
        avgPowerWatts = avgPowerWatts,
        peakPowerWatts = peakPowerWatts,
    )
}

/**
 * Estimates session-wide 1% low FPS combining both sustained per-second FPS dips and
 * intra-second frame-level 1% lows (when captured from nanosecond frame timestamps).
 */
internal fun computeSessionOnePercentLowFps(
    orderedSamples: List<TelemetrySample>,
    avgFps: Float,
): Int {
    val activeSamples = orderedSamples.filter { it.fps > 0 }
    if (activeSamples.isEmpty()) return 0

    val sortedFps = activeSamples.map { it.fps }.sorted()
    val lowestCount = ceil(sortedFps.size * 0.01).toInt().coerceAtLeast(1)
    val p1PerSecondFps = sortedFps.take(lowestCount).average().roundToInt()

    val frameLevelLows = activeSamples.mapNotNull { it.onePercentLowFps?.takeIf { low -> low > 0 } }
    val combined = if (frameLevelLows.isNotEmpty()) {
        val avgFrameLevelLow = frameLevelLows.average().roundToInt()
        minOf(p1PerSecondFps, avgFrameLevelLow)
    } else {
        p1PerSecondFps
    }

    val cap = avgFps.roundToInt().coerceAtLeast(0)
    return combined.coerceIn(0, cap)
}
