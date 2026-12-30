package com.stride.monitor.data.source

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import androidx.core.content.edit
import com.stride.monitor.domain.model.BatteryTelemetry
import kotlin.math.abs
import kotlin.math.roundToInt

interface BatteryDataSource {
    fun readBatteryTelemetry(): BatteryTelemetry
}

/**
 * Signed instantaneous battery flow reading:
 * - Positive values indicate net power entering the battery (gaining charge).
 * - Negative values indicate net power leaving the battery (losing charge, even if plugged in).
 * - Zero indicates balanced / bypass charging with no net battery flow.
 */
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

    private val calibrationPrefs: SharedPreferences by lazy {
        context.applicationContext.getSharedPreferences(CALIBRATION_PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var positiveMeansDischarging: Boolean? = null
    @Volatile
    private var reportsMilliamps: Boolean? = null
    private var calibrationLoaded: Boolean = false
    private var chargeCalibrationBaseUah: Int? = null
    private var chargeCalibrationRawPositive: Boolean? = null

    override fun readBatteryTelemetry(): BatteryTelemetry {
        val intent = runCatching {
            context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            )
        }.getOrNull() ?: return BatteryTelemetry.Unavailable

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
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val isPlugged = plugged != 0
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val rawVoltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        val rawCurrent = runCatching {
            batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                ?: Int.MIN_VALUE
        }.getOrDefault(Int.MIN_VALUE)

        val calibratedPolarity = resolveAndUpdatePolarity(
            rawCurrent = rawCurrent,
            status = status,
            isPlugged = isPlugged,
        )

        val power = computePowerReading(
            rawCurrent = rawCurrent,
            rawVoltage = rawVoltage,
            isCharging = isCharging,
            isPlugged = isPlugged,
            positiveMeansDischarging = calibratedPolarity,
            reportsMilliamps = reportsMilliamps,
        )

        return BatteryTelemetry(
            percentage = percentage,
            temperatureCelsius = tempCelsius,
            isCharging = isCharging,
            isPlugged = isPlugged,
            currentMilliamps = power.currentMilliamps,
            voltageMillivolts = power.voltageMillivolts,
            powerWatts = power.powerWatts,
        )
    }

    private fun resolveAndUpdatePolarity(
        rawCurrent: Int,
        status: Int,
        isPlugged: Boolean,
    ): Boolean? {
        synchronized(this) {
            if (!calibrationLoaded) {
                calibrationLoaded = true
                positiveMeansDischarging = when (calibrationPrefs.getInt(KEY_POLARITY, POLARITY_UNKNOWN)) {
                    POLARITY_STANDARD -> false
                    POLARITY_INVERTED -> true
                    else -> null
                }
                reportsMilliamps = when (calibrationPrefs.getInt(KEY_UNIT_SCALE, UNIT_UNKNOWN)) {
                    UNIT_MICROAMPS -> false
                    UNIT_MILLIAMPS -> true
                    else -> null
                }
            }

            if (rawCurrent == Int.MIN_VALUE || rawCurrent == 0) {
                return positiveMeansDischarging
            }

            // Authoritative calibration whenever the device is unplugged and discharging:
            // physically, current cannot enter the battery without a charger attached, and active
            // screen draw always exceeds 10 mA (>= 10,000 µA on standard µA HALs).
            if (!isPlugged && status == BatteryManager.BATTERY_STATUS_DISCHARGING) {
                val observedInverted = rawCurrent > 0
                val observedMilliamps = abs(rawCurrent.toLong()) in 1L..MILLIAMP_HEURISTIC_MAX
                val polarityChanged = positiveMeansDischarging != observedInverted
                val unitChanged = reportsMilliamps != observedMilliamps
                if (polarityChanged || unitChanged) {
                    positiveMeansDischarging = observedInverted
                    reportsMilliamps = observedMilliamps
                    persistCalibration(
                        positiveIsDischarging = positiveMeansDischarging,
                        usesMilliamps = reportsMilliamps,
                    )
                }
                chargeCalibrationBaseUah = null
                chargeCalibrationRawPositive = null
                return positiveMeansDischarging
            }

            // Fallback calibration if first launched while already plugged in: observe whether
            // BATTERY_PROPERTY_CHARGE_COUNTER increases or decreases while rawCurrent keeps one sign.
            if (positiveMeansDischarging == null) {
                val chargeCounterUah = runCatching {
                    batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                        ?: Int.MIN_VALUE
                }.getOrDefault(Int.MIN_VALUE)
                if (chargeCounterUah > 0) {
                    val rawPositive = rawCurrent > 0
                    val baseUah = chargeCalibrationBaseUah
                    val baseSign = chargeCalibrationRawPositive
                    if (baseUah == null || baseSign != rawPositive) {
                        chargeCalibrationBaseUah = chargeCounterUah
                        chargeCalibrationRawPositive = rawPositive
                    } else {
                        val inferred = inferPolarityFromChargeCounterDelta(
                            startChargeCounterUah = baseUah,
                            endChargeCounterUah = chargeCounterUah,
                            rawCurrentPositive = rawPositive,
                        )
                        if (inferred != null) {
                            positiveMeansDischarging = inferred
                            persistCalibration(
                                positiveIsDischarging = inferred,
                                usesMilliamps = reportsMilliamps,
                            )
                            chargeCalibrationBaseUah = null
                            chargeCalibrationRawPositive = null
                        }
                    }
                }
            }

            return positiveMeansDischarging
        }
    }

    private fun persistCalibration(
        positiveIsDischarging: Boolean?,
        usesMilliamps: Boolean?,
    ) {
        try {
            calibrationPrefs.edit {
                if (positiveIsDischarging != null) {
                    putInt(
                        KEY_POLARITY,
                        if (positiveIsDischarging) POLARITY_INVERTED else POLARITY_STANDARD,
                    )
                }
                if (usesMilliamps != null) {
                    putInt(
                        KEY_UNIT_SCALE,
                        if (usesMilliamps) UNIT_MILLIAMPS else UNIT_MICROAMPS,
                    )
                }
            }
        } catch (_: Throwable) {
            // Best-effort persistence only.
        }
    }

    companion object {
        private const val CALIBRATION_PREFS_NAME = "stride_battery_calibration"
        private const val KEY_POLARITY = "positive_means_discharging"
        private const val KEY_UNIT_SCALE = "reports_milliamps"
        private const val POLARITY_UNKNOWN = -1
        private const val POLARITY_STANDARD = 0
        private const val POLARITY_INVERTED = 1
        private const val UNIT_UNKNOWN = -1
        private const val UNIT_MICROAMPS = 0
        private const val UNIT_MILLIAMPS = 1
        private const val CHARGE_COUNTER_CALIBRATION_DELTA_UAH = 1_000

        private const val MICROVOLT_THRESHOLD = 100_000
        private const val MIN_VALID_VOLTAGE_MV = 1_000
        private const val MAX_VALID_VOLTAGE_MV = 25_000
        private const val MILLIAMP_HEURISTIC_MAX = 9_999L
        private const val MAX_REASONABLE_WATTS = 200f

        /**
         * Infers whether positive `BATTERY_PROPERTY_CURRENT_NOW` means discharging (`true`,
         * inverted OEM HAL) or charging (`false`, standard Android HAL) once the battery fuel
         * gauge's charge counter has changed by at least 1 mAh under a consistent current sign.
         */
        internal fun inferPolarityFromChargeCounterDelta(
            startChargeCounterUah: Int,
            endChargeCounterUah: Int,
            rawCurrentPositive: Boolean,
        ): Boolean? {
            val delta = endChargeCounterUah - startChargeCounterUah
            if (abs(delta) < CHARGE_COUNTER_CALIBRATION_DELTA_UAH) return null
            val actuallyGaining = delta > 0
            return actuallyGaining != rawCurrentPositive
        }

        /**
         * Normalizes [BatteryManager.BATTERY_PROPERTY_CURRENT_NOW] and [BatteryManager.EXTRA_VOLTAGE]
         * across OEM HAL conventions into signed net battery power (W) and current (mA):
         * positive = gaining charge, negative = losing charge, zero = balanced / bypass.
         */
        internal fun computePowerReading(
            rawCurrent: Int,
            rawVoltage: Int,
            isCharging: Boolean,
            isPlugged: Boolean = isCharging,
            positiveMeansDischarging: Boolean? = null,
            reportsMilliamps: Boolean? = null,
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

            val connectedToPower = isPlugged || isCharging
            if (rawCurrent == 0) {
                return if (connectedToPower && voltageMv != null) {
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
            // Prefer the calibrated unit scale when known (so plugged-in readings on mA-reporting
            // HALs aren't divided by 1,000), falling back to the unplugged heuristic before first
            // calibration.
            val treatAsMilliamps = when (reportsMilliamps) {
                true -> true
                false -> false
                null -> !connectedToPower && rawAbs in 1L..MILLIAMP_HEURISTIC_MAX
            }
            val microAmps = if (treatAsMilliamps) {
                rawAbs * 1_000L
            } else {
                rawAbs
            }

            val absCurrentMa = (microAmps / 1_000.0).roundToInt()
            val absWatts = voltageMv?.let { mv ->
                ((microAmps.toDouble() * mv.toDouble()) / 1_000_000_000.0)
                    .toFloat()
                    .takeIf { it.isFinite() && it in 0f..MAX_REASONABLE_WATTS }
            }

            val isNetGain = if (!connectedToPower) {
                false
            } else {
                when (positiveMeansDischarging) {
                    true -> rawCurrent < 0
                    false, null -> rawCurrent > 0
                }
            }

            val signedCurrentMa = if (isNetGain) absCurrentMa else -absCurrentMa
            val signedWatts = absWatts?.let { w ->
                if (w == 0f) 0f else if (isNetGain) w else -w
            }

            return PowerReading(
                currentMilliamps = if (signedWatts != null || voltageMv == null) signedCurrentMa else null,
                voltageMillivolts = voltageMv,
                powerWatts = signedWatts,
            )
        }
    }
}
