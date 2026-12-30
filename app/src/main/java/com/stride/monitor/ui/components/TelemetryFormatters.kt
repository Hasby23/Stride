package com.stride.monitor.ui.components

import com.stride.monitor.domain.model.TemperatureUnit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

object TelemetryFormatters {

    private val dateFormatter = CachedDateFormatter("dd MMM yyyy")
    private val dateTimeFormatter = CachedDateFormatter("dd MMM yyyy, HH:mm:ss")
    private val timeOfDayFormatter = CachedDateFormatter("HH:mm:ss")

    fun formatDate(epochMillis: Long): String = dateFormatter.format(epochMillis)

    fun formatDateTime(epochMillis: Long): String = dateTimeFormatter.format(epochMillis)

    fun formatTimeOfDay(epochMillis: Long): String = timeOfDayFormatter.format(epochMillis)

    private class CachedDateFormatter(private val pattern: String) {
        private class Entry(
            val locale: Locale,
            val timeZoneId: String,
            val formatter: SimpleDateFormat,
        )

        private val threadLocal = ThreadLocal<Entry>()

        fun format(epochMillis: Long): String {
            val locale = Locale.getDefault()
            val tz = TimeZone.getDefault()
            val existing = threadLocal.get()
            val formatter = if (
                existing != null &&
                existing.locale == locale &&
                existing.timeZoneId == tz.id
            ) {
                existing.formatter
            } else {
                SimpleDateFormat(pattern, locale).apply {
                    timeZone = tz
                }.also { created ->
                    threadLocal.set(Entry(locale, tz.id, created))
                }
            }
            return formatter.format(Date(epochMillis))
        }
    }

    fun formatDuration(durationMillis: Long): String {
        val totalSeconds = (durationMillis / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L

        return when {
            hours > 0L -> String.format(Locale.US, "%dh %02dm %02ds", hours, minutes, seconds)
            minutes > 0L -> String.format(Locale.US, "%dm %02ds", minutes, seconds)
            else -> "${seconds}s"
        }
    }

    fun celsiusToDisplayTemp(celsius: Float, unit: TemperatureUnit): Float {
        return when (unit) {
            TemperatureUnit.CELSIUS -> celsius
            TemperatureUnit.FAHRENHEIT -> celsius * 9f / 5f + 32f
        }
    }

    fun formatTemperature(
        tempCelsius: Float?,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
    ): String {
        if (tempCelsius == null) return "--"
        val display = celsiusToDisplayTemp(tempCelsius, unit)
        return String.format(Locale.US, "%.1f%s", display, unit.symbol)
    }

    fun formatBatteryPercent(percent: Int?): String {
        return percent?.let { "$it%" } ?: "--"
    }

    fun formatOnePercentLow(fps: Int?): String {
        return fps?.let { "$it FPS" } ?: "--"
    }

    fun formatPowerWatts(watts: Float?): String {
        if (watts == null || !watts.isFinite()) return "--"
        if (abs(watts) < 0.05f) return "0.00 W"
        val sign = if (watts > 0f) "+" else "-"
        return String.format(Locale.US, "%s%.2f W", sign, abs(watts))
    }

    fun formatCompactPowerWatts(watts: Float?): String {
        if (watts == null || !watts.isFinite()) return "--W"
        if (abs(watts) < 0.05f) return "0.0W"
        val sign = if (watts > 0f) "+" else "-"
        return String.format(Locale.US, "%s%.1fW", sign, abs(watts))
    }

    fun formatCurrentMa(currentMa: Int?): String {
        if (currentMa == null) return "Unavailable"
        if (currentMa == 0) return "0 mA"
        val sign = if (currentMa > 0) "+" else "-"
        return String.format(Locale.US, "%s%,d mA", sign, abs(currentMa))
    }

    fun formatRefreshRate(hz: Float?): String? {
        if (hz == null || !hz.isFinite() || hz <= 0f) return null
        return "${hz.roundToInt()} Hz"
    }

    fun formatDrainRate(
        startBatteryPercent: Int?,
        endBatteryPercent: Int?,
        durationMillis: Long,
    ): String? {
        if (startBatteryPercent == null || endBatteryPercent == null) return null
        val drop = startBatteryPercent - endBatteryPercent
        if (drop <= 0 || durationMillis < 60_000L) return null
        val hours = durationMillis.toDouble() / 3_600_000.0
        val ratePerHour = drop.toDouble() / hours
        return String.format(Locale.US, "%.1f%%/hr", ratePerHour)
    }

    fun formatAppLabel(appName: String?): String {
        val raw = appName?.trim().orEmpty()
        if (raw.isBlank()) return "Local Frame Monitor"
        if (!raw.contains('.')) return raw
        return raw.substringAfterLast('.').ifBlank { raw }
    }
}
