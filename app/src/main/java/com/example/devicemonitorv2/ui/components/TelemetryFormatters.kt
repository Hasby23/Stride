package com.example.devicemonitorv2.ui.components

import com.example.devicemonitorv2.domain.model.TemperatureUnit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object TelemetryFormatters {

    fun formatDate(epochMillis: Long): String {
        val formatter = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        return formatter.format(Date(epochMillis))
    }

    fun formatDateTime(epochMillis: Long): String {
        val formatter = SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.getDefault())
        return formatter.format(Date(epochMillis))
    }

    fun formatTimeOfDay(epochMillis: Long): String {
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        return formatter.format(Date(epochMillis))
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

    fun formatPowerWatts(watts: Float?, isCharging: Boolean = false): String {
        if (watts == null) return "--"
        val prefix = if (isCharging && watts > 0.05f) "+" else ""
        return String.format(Locale.US, "%s%.2f W", prefix, watts)
    }

    fun formatCompactPowerWatts(watts: Float?, isCharging: Boolean = false): String {
        if (watts == null) return "--W"
        val prefix = if (isCharging && watts > 0.05f) "+" else ""
        return String.format(Locale.US, "%s%.1fW", prefix, watts)
    }

    fun formatCurrentMa(currentMa: Int?): String {
        return currentMa?.let { String.format(Locale.US, "%,d mA", it) } ?: "Unavailable"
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
