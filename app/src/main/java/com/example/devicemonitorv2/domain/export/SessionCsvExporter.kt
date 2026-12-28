package com.example.devicemonitorv2.domain.export

import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object SessionCsvExporter {

    private const val HEADER =
        "timestamp_iso,elapsed_seconds,fps,one_percent_low_fps,frame_time_ms,battery_percent,battery_temp_c,power_watts,foreground_app"

    private val invalidFilenameChars = Regex("[^a-zA-Z0-9_-]+")

    fun buildCsv(detail: RecordingSessionDetail): String {
        val ordered = detail.samples.sortedBy { it.timestampMillis }
        val startMillis = ordered.firstOrNull()?.timestampMillis ?: detail.summary.startedAtMillis
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val builder = StringBuilder(ordered.size * 64 + HEADER.length + 2)
        builder.append(HEADER).append('\n')

        for (i in ordered.indices) {
            val sample = ordered[i]
            val elapsedSeconds = (sample.timestampMillis - startMillis).coerceAtLeast(0L) / 1_000.0
            builder.append(isoFormatter.format(Date(sample.timestampMillis))).append(',')
            builder.append(String.format(Locale.US, "%.2f", elapsedSeconds)).append(',')
            builder.append(sample.fps).append(',')
            builder.append(sample.onePercentLowFps?.toString().orEmpty()).append(',')
            builder.append(sample.frameTimeMs?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
                .append(',')
            builder.append(sample.batteryPercent?.toString().orEmpty()).append(',')
            builder.append(
                sample.batteryTempCelsius?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
            ).append(',')
            builder.append(sample.powerWatts?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
                .append(',')
            builder.append(escapeCsvField(sample.foregroundApp)).append('\n')
        }

        return builder.toString()
    }

    fun buildFileName(summary: SessionSummary): String {
        val rawLabel = TelemetryFormatters.formatAppLabel(summary.primaryApp)
        val sanitizedApp = invalidFilenameChars.replace(rawLabel, "_")
            .trim('_')
            .take(32)
            .ifBlank { "session" }
        val timestampFormatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        val stamp = timestampFormatter.format(Date(summary.startedAtMillis))
        return "stride_${sanitizedApp}_$stamp.csv"
    }

    private fun escapeCsvField(value: String): String {
        val needsQuoting = value.indexOfAny(charArrayOf(',', '"', '\n', '\r')) >= 0
        if (!needsQuoting) return value
        return buildString(value.length + 4) {
            append('"')
            for (ch in value) {
                if (ch == '"') append("\"\"") else append(ch)
            }
            append('"')
        }
    }
}
