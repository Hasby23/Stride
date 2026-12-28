package com.example.devicemonitorv2.data.source

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.example.devicemonitorv2.domain.model.BatteryTelemetry
import kotlin.math.abs
import kotlin.math.roundToInt

interface BatteryDataSource {
    fun readBatteryTelemetry(): BatteryTelemetry
}

internal data class PowerReading(
    val currentMilliamps: Int?,
    val voltageMillivolts: Int?,
    val powerWatts: Float?,
)

class AndroidBatteryDataSource(
    private val context: Context,
) : BatteryDataSource {

    private val batteryManager: BatteryManager? by lazy {
        context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    }

    override fun readBatteryTelemetry(): BatteryTelemetry {
        val intent = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ) ?: return BatteryTelemetry.Unavailable

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percentage = if (level >= 0 && scale > 0) {
            ((level.toFloat() / scale.toFloat()) * 100f).toInt().coerceIn(0, 100)
        } else {
            null
        }

        val tenthsOfDegree = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val tempCelsius = if (tenthsOfDegree > Int.MIN_VALUE && tenthsOfDegree > -1000) {
            tenthsOfDegree / 10.0f
        } else {
            null
        }

        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val rawVoltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        val rawCurrent = runCatching {
            batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                ?: Int.MIN_VALUE
        }.getOrDefault(Int.MIN_VALUE)

        val power = computePowerReading(
            rawCurrent = rawCurrent,
            rawVoltage = rawVoltage,
            isCharging = isCharging,
        )

        return BatteryTelemetry(
            percentage = percentage,
            temperatureCelsius = tempCelsius,
            isCharging = isCharging,
            currentMilliamps = power.currentMilliamps,
            voltageMillivolts = power.voltageMillivolts,
            powerWatts = power.powerWatts,
        )
    }

    companion object {
        private const val MICROVOLT_THRESHOLD = 100_000
        private const val MIN_VALID_VOLTAGE_MV = 1_000
        private const val MAX_VALID_VOLTAGE_MV = 25_000
        private const val MILLIAMP_HEURISTIC_MAX = 9_999L
        private const val MAX_REASONABLE_WATTS = 200f

        /**
         * Normalizes [BatteryManager.BATTERY_PROPERTY_CURRENT_NOW] and [BatteryManager.EXTRA_VOLTAGE]
         * across OEM HAL conventions into instantaneous power magnitude (W) and current (mA).
         */
        internal fun computePowerReading(
            rawCurrent: Int,
            rawVoltage: Int,
            isCharging: Boolean,
        ): PowerReading {
            val voltageMv = when {
                rawVoltage > MICROVOLT_THRESHOLD -> rawVoltage / 1_000
                else -> rawVoltage
            }.takeIf { it in MIN_VALID_VOLTAGE_MV..MAX_VALID_VOLTAGE_MV }

            if (rawCurrent == Int.MIN_VALUE) {
                return PowerReading(
                    currentMilliamps = null,
                    voltageMillivolts = voltageMv,
                    powerWatts = null,
                )
            }

            if (rawCurrent == 0) {
                return if (isCharging && voltageMv != null) {
                    PowerReading(
                        currentMilliamps = 0,
                        voltageMillivolts = voltageMv,
                        powerWatts = 0f,
                    )
                } else {
                    PowerReading(
                        currentMilliamps = null,
                        voltageMillivolts = voltageMv,
                        powerWatts = null,
                    )
                }
            }

            val rawAbs = abs(rawCurrent.toLong())
            // Most Android HALs report microamperes, while some legacy HALs report milliamperes.
            // While discharging with an active screen, real draw exceeds 10 mA, so small non-zero
            // values (1..9,999) when discharging indicate mA rather than µA.
            val microAmps = if (!isCharging && rawAbs in 1L..MILLIAMP_HEURISTIC_MAX) {
                rawAbs * 1_000L
            } else {
                rawAbs
            }

            val currentMa = (microAmps / 1_000.0).roundToInt()
            val watts = voltageMv?.let { mv ->
                ((microAmps.toDouble() * mv.toDouble()) / 1_000_000_000.0)
                    .toFloat()
                    .takeIf { it.isFinite() && it in 0f..MAX_REASONABLE_WATTS }
            }

            return PowerReading(
                currentMilliamps = if (watts != null || voltageMv == null) currentMa else null,
                voltageMillivolts = voltageMv,
                powerWatts = watts,
            )
        }
    }
}
