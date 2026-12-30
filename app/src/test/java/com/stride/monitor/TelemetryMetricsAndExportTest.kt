package com.stride.monitor

import com.stride.monitor.data.repository.DefaultSessionRepository
import com.stride.monitor.data.repository.DefaultTelemetryRepository
import com.stride.monitor.data.source.AndroidBatteryDataSource
import com.stride.monitor.data.source.LayerLatencyState
import com.stride.monitor.data.source.ShizukuDataSource
import com.stride.monitor.data.source.ShizukuSurfaceComposerDataSource
import com.stride.monitor.data.source.SurfaceFlingerLatencyData
import com.stride.monitor.data.source.SurfaceFlingerParser
import com.stride.monitor.domain.export.SessionCsvExporter
import com.stride.monitor.domain.model.FpsSource
import com.stride.monitor.domain.model.MonitoringControlState
import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.ShizukuState
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.domain.model.TelemetrySnapshot
import com.stride.monitor.service.MonitoringService
import com.stride.monitor.service.overlay.OverlayManager
import com.stride.monitor.ui.components.ResolvedAppMeta
import com.stride.monitor.ui.components.TelemetryFormatters
import com.stride.monitor.ui.components.interpolateValueAtFraction
import com.stride.monitor.ui.components.mergeResolvedAppMetadata
import com.stride.monitor.ui.components.orderedDistinctAppKeys
import com.stride.monitor.ui.detail.SessionDetailViewModel
import com.stride.monitor.ui.detail.pruneExportCache
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class TelemetryMetricsAndExportTest {

    @Test
    fun computeFrameTimingMetrics_smooth60FpsMatchesRefreshPeriod() {
        val deltas = List(60) { 16_666_667L }
        val metrics = SurfaceFlingerParser.computeFrameTimingMetrics(
            frameDeltasNs = deltas,
            reportedFps = 60.0,
        )

        assertEquals(16.67f, metrics.avgFrameTimeMs ?: 0f, 0.05f)
        assertEquals(60, metrics.onePercentLowFps)
    }

    @Test
    fun computeFrameTimingMetrics_capturesStutterFrameInOnePercentLow() {
        // 59 smooth 16.67ms frames + 1 severe 50ms stutter frame (~20 FPS worst 1%)
        val deltas = List(59) { 16_666_667L } + 50_000_000L
        val metrics = SurfaceFlingerParser.computeFrameTimingMetrics(
            frameDeltasNs = deltas,
            reportedFps = 58.0,
        )

        assertEquals(20, metrics.onePercentLowFps)
        assertTrue((metrics.avgFrameTimeMs ?: 0f) > 17.0f)
    }

    @Test
    fun computeLatencyFps_populatesFrameTimeOnePercentLowAndRefreshRate() {
        val periodNs = 16_666_667L
        val baseNs = 50_000_000_000_000L
        val frames = mutableListOf<Long>()
        var cursor = baseNs
        repeat(60) { index ->
            frames.add(cursor)
            cursor += if (index == 40) periodNs * 3L else periodNs
        }
        val prevState = LayerLatencyState(
            lastPresentNs = frames.first(),
            lastPollMonoNs = frames.first() + 1_000_000L,
            wasActive = true,
        )

        val result = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, frames),
            previousState = prevState,
            nowPollMonoNs = frames.last() + 1_000_000L,
        )

        assertNotNull(result)
        assertEquals(60f, result!!.refreshRateHz ?: 0f, 0.2f)
        assertEquals(20, result.onePercentLowFps)
        assertNotNull(result.avgFrameTimeMs)
    }

    @Test
    fun computePowerReading_handlesSignedNetGainAndLossAcrossHalConventions() {
        // Standard AOSP HAL discharging: negative rawCurrent -> negative signed drain.
        val standardDischarge = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = -1_200_000,
            rawVoltage = 4_000,
            isCharging = false,
            isPlugged = false,
            positiveMeansDischarging = false,
        )
        assertEquals(-1200, standardDischarge.currentMilliamps)
        assertEquals(4000, standardDischarge.voltageMillivolts)
        assertEquals(-4.80f, standardDischarge.powerWatts ?: 0f, 0.01f)

        // Inverted OEM HAL discharging: positive rawCurrent when unplugged -> still negative signed drain.
        val oemPositiveDischarge = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 1_200_000,
            rawVoltage = 4_000_000, // microvolts
            isCharging = false,
            isPlugged = false,
            positiveMeansDischarging = true,
        )
        assertEquals(-1200, oemPositiveDischarge.currentMilliamps)
        assertEquals(4000, oemPositiveDischarge.voltageMillivolts)
        assertEquals(-4.80f, oemPositiveDischarge.powerWatts ?: 0f, 0.01f)

        // Standard HAL plugged in & gaining charge: positive rawCurrent -> positive signed gain.
        val standardChargingGain = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 3_000_000,
            rawVoltage = 4_200,
            isCharging = true,
            isPlugged = true,
            positiveMeansDischarging = false,
        )
        assertEquals(3000, standardChargingGain.currentMilliamps)
        assertEquals(12.60f, standardChargingGain.powerWatts ?: 0f, 0.01f)

        // Standard HAL plugged into a weak charger while gaming heavily: negative rawCurrent -> negative loss!
        val standardPluggedNetLoss = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = -700_000,
            rawVoltage = 4_000,
            isCharging = true,
            isPlugged = true,
            positiveMeansDischarging = false,
        )
        assertEquals(-700, standardPluggedNetLoss.currentMilliamps)
        assertEquals(-2.80f, standardPluggedNetLoss.powerWatts ?: 0f, 0.01f)

        // Inverted OEM HAL plugged in & gaining charge (negative rawCurrent) -> positive signed gain.
        val invertedChargingGain = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = -2_500_000,
            rawVoltage = 4_200,
            isCharging = true,
            isPlugged = true,
            positiveMeansDischarging = true,
        )
        assertEquals(2500, invertedChargingGain.currentMilliamps)
        assertEquals(10.50f, invertedChargingGain.powerWatts ?: 0f, 0.01f)

        // Inverted OEM HAL plugged in & net losing charge (positive rawCurrent) -> negative signed loss.
        val invertedPluggedNetLoss = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 500_000,
            rawVoltage = 4_000,
            isCharging = true,
            isPlugged = true,
            positiveMeansDischarging = true,
        )
        assertEquals(-500, invertedPluggedNetLoss.currentMilliamps)
        assertEquals(-2.00f, invertedPluggedNetLoss.powerWatts ?: 0f, 0.01f)

        // Charge-counter polarity calibration: counter rising while rawCurrent < 0 -> inverted HAL (true).
        assertEquals(
            true,
            AndroidBatteryDataSource.inferPolarityFromChargeCounterDelta(
                startChargeCounterUah = 2_000_000,
                endChargeCounterUah = 2_002_000,
                rawCurrentPositive = false,
            ),
        )
        // Counter rising while rawCurrent > 0 -> standard HAL (false).
        assertEquals(
            false,
            AndroidBatteryDataSource.inferPolarityFromChargeCounterDelta(
                startChargeCounterUah = 2_000_000,
                endChargeCounterUah = 2_002_000,
                rawCurrentPositive = true,
            ),
        )
        // Tiny sub-1mAh jitter -> inconclusive (null).
        assertNull(
            AndroidBatteryDataSource.inferPolarityFromChargeCounterDelta(
                startChargeCounterUah = 2_000_000,
                endChargeCounterUah = 2_000_400,
                rawCurrentPositive = true,
            ),
        )
    }

    @Test
    fun computePowerReading_handlesLegacyMilliampHeuristicAndTrickleChargeSeparately() {
        val legacyMilliampDischarge = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 850,
            rawVoltage = 3_900,
            isCharging = false,
        )
        assertEquals(-850, legacyMilliampDischarge.currentMilliamps)
        assertEquals(-3.315f, legacyMilliampDischarge.powerWatts ?: 0f, 0.01f)

        val trickleChargeMicroAmps = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 5_000,
            rawVoltage = 4_300,
            isCharging = true,
            reportsMilliamps = false,
        )
        assertEquals(5, trickleChargeMicroAmps.currentMilliamps)
        assertEquals(0.0215f, trickleChargeMicroAmps.powerWatts ?: 0f, 0.002f)

        // Calibrated legacy mA-reporting HAL while plugged in: 2,500 means 2,500 mA (~10.75 W),
        // not 2.5 mA (~0.01 W).
        val legacyPluggedInMilliAmps = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 2_500,
            rawVoltage = 4_300,
            isCharging = true,
            isPlugged = true,
            positiveMeansDischarging = false,
            reportsMilliamps = true,
        )
        assertEquals(2_500, legacyPluggedInMilliAmps.currentMilliamps)
        assertEquals(10.75f, legacyPluggedInMilliAmps.powerWatts ?: 0f, 0.02f)

        val unavailable = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = Int.MIN_VALUE,
            rawVoltage = 4_000,
            isCharging = false,
        )
        assertNull(unavailable.powerWatts)
        assertNull(unavailable.currentMilliamps)

        val zeroWhileDischarging = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 0,
            rawVoltage = 4_000,
            isCharging = false,
        )
        assertNull(zeroWhileDischarging.powerWatts)

        val zeroWhileCharging = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 0,
            rawVoltage = 4_350,
            isCharging = true,
        )
        assertEquals(0f, zeroWhileCharging.powerWatts ?: -1f, 0.001f)
    }

    @Test
    fun formatPowerAndSignedAxisBounds_renderGainLossAndZeroGridlineCleanly() {
        assertEquals("+12.60 W", TelemetryFormatters.formatPowerWatts(12.6f))
        assertEquals("-4.80 W", TelemetryFormatters.formatPowerWatts(-4.8f))
        assertEquals("0.00 W", TelemetryFormatters.formatPowerWatts(-0.01f))
        assertEquals("+12.6W", TelemetryFormatters.formatCompactPowerWatts(12.6f))
        assertEquals("-4.8W", TelemetryFormatters.formatCompactPowerWatts(-4.8f))
        assertEquals("+2,500 mA", TelemetryFormatters.formatCurrentMa(2500))
        assertEquals("-1,200 mA", TelemetryFormatters.formatCurrentMa(-1200))
        assertEquals("0 mA", TelemetryFormatters.formatCurrentMa(0))

        // Pure discharging session: negative lower bound, 0 W top.
        val drainBounds = SessionDetailViewModel.computeSignedPowerAxisBounds(-6.2f, -1.8f)
        assertEquals(0f, drainBounds.second, 0.001f)
        assertTrue(drainBounds.first <= -6.2f)

        // Pure charging session: 0 W bottom, positive upper bound.
        val chargeBounds = SessionDetailViewModel.computeSignedPowerAxisBounds(3.0f, 18.5f)
        assertEquals(0f, chargeBounds.first, 0.001f)
        assertTrue(chargeBounds.second >= 18.5f)

        // Mixed session: 0 W lands cleanly on one of the 4 equal axis intervals.
        val mixedBounds = SessionDetailViewModel.computeSignedPowerAxisBounds(-3.2f, 5.1f)
        assertTrue(mixedBounds.first <= -3.2f)
        assertTrue(mixedBounds.second >= 5.1f)
        val step = (mixedBounds.second - mixedBounds.first) / 4f
        val zeroStepIndex = (0f - mixedBounds.first) / step
        assertEquals(zeroStepIndex.roundToInt().toFloat(), zeroStepIndex, 0.001f)
    }

    @Test
    fun buildSessionEntity_aggregatesOnePercentLowFrameTimeAndPower() {
        val samples = listOf(
            TelemetrySample(
                timestampMillis = 1_000L,
                fps = 60,
                batteryPercent = 90,
                batteryTempCelsius = 35.0f,
                foregroundApp = "com.game.test",
                frameTimeMs = 16.6f,
                onePercentLowFps = 54,
                powerWatts = 4.0f,
            ),
            TelemetrySample(
                timestampMillis = 2_000L,
                fps = 58,
                batteryPercent = 89,
                batteryTempCelsius = 36.5f,
                foregroundApp = "com.game.test",
                frameTimeMs = 17.2f,
                onePercentLowFps = 46,
                powerWatts = 6.0f,
            ),
        )

        val entity = DefaultSessionRepository.buildSessionEntity(samples)!!

        assertEquals(50, entity.onePercentLowFps)
        assertEquals(16.9f, entity.avgFrameTimeMs ?: 0f, 0.05f)
        assertEquals(5.0f, entity.avgPowerWatts ?: 0f, 0.01f)
        assertEquals(6.0f, entity.peakPowerWatts ?: 0f, 0.01f)
    }

    @Test
    fun findSampleAtFraction_andInterpolation_matchTimelinePositions() {
        val samples = listOf(
            TelemetrySample(10_000L, fps = 60, batteryPercent = 90, batteryTempCelsius = 34f, foregroundApp = "com.a"),
            TelemetrySample(12_000L, fps = 45, batteryPercent = 89, batteryTempCelsius = 36f, foregroundApp = "com.a"),
            TelemetrySample(20_000L, fps = 30, batteryPercent = 88, batteryTempCelsius = 40f, foregroundApp = "com.b"),
        )

        val start = SessionDetailViewModel.findSampleAtFraction(samples, 10_000L, 10_000L, 0f)
        val early = SessionDetailViewModel.findSampleAtFraction(samples, 10_000L, 10_000L, 0.25f)
        val end = SessionDetailViewModel.findSampleAtFraction(samples, 10_000L, 10_000L, 1f)

        assertEquals(10_000L, start?.timestampMillis)
        assertEquals(12_000L, early?.timestampMillis)
        assertEquals(20_000L, end?.timestampMillis)

        assertEquals(50f, interpolateValueAtFraction(listOf(40f, 60f), 0.5f) ?: 0f, 0.01f)
    }

    @Test
    fun csvExporter_generatesValidRfc4180CsvAndSanitizedFilename() {
        val summary = SessionSummary(
            id = 7L,
            startedAtMillis = 1_765_456_000_000L,
            endedAtMillis = 1_765_456_002_000L,
            sampleCount = 2,
            avgFps = 55f,
            minFps = 50,
            maxFps = 60,
            minTempCelsius = 35.0f,
            maxTempCelsius = 36.2f,
            startBatteryPercent = 85,
            endBatteryPercent = 84,
            primaryApp = "com.miHoYo.GenshinImpact",
            onePercentLowFps = 45,
            avgFrameTimeMs = 18.2f,
            avgPowerWatts = 4.5f,
            peakPowerWatts = 5.2f,
        )
        val detail = RecordingSessionDetail(
            summary = summary,
            samples = listOf(
                TelemetrySample(
                    timestampMillis = 1_765_456_000_000L,
                    fps = 60,
                    batteryPercent = 85,
                    batteryTempCelsius = 35.0f,
                    foregroundApp = "com.miHoYo.GenshinImpact",
                    frameTimeMs = 16.67f,
                    onePercentLowFps = 55,
                    powerWatts = 4.50f,
                ),
                TelemetrySample(
                    timestampMillis = 1_765_456_002_000L,
                    fps = 50,
                    batteryPercent = null,
                    batteryTempCelsius = 36.2f,
                    foregroundApp = "App, \"Quoted\" Name",
                    frameTimeMs = null,
                    onePercentLowFps = null,
                    powerWatts = null,
                ),
            ),
        )

        val csv = SessionCsvExporter.buildCsv(detail)
        val lines = csv.trimEnd('\n').lines()
        assertEquals(3, lines.size)
        assertEquals(
            "timestamp_iso,elapsed_seconds,fps,one_percent_low_fps,frame_time_ms,battery_percent,battery_temp_c,power_watts,foreground_app",
            lines[0],
        )
        assertTrue(lines[1].endsWith(",0.00,60,55,16.67,85,35.0,4.50,com.miHoYo.GenshinImpact"))
        assertTrue(lines[2].endsWith(",2.00,50,,,,36.2,,\"App, \"\"Quoted\"\" Name\""))

        val filename = SessionCsvExporter.buildFileName(summary)
        assertTrue(filename.startsWith("stride_GenshinImpact_"))
        assertTrue(filename.endsWith(".csv"))
    }

    @Test
    fun telemetryRepository_overlayLockResetsWhenOverlayStops() {
        val repo = DefaultTelemetryRepository(StubShizukuDataSource())

        // Cannot lock when overlay is not active
        repo.setOverlayLocked(true)
        assertFalse(repo.controlState.value.isOverlayLocked)

        repo.setOverlayActive(true)
        repo.setOverlayLocked(true)
        assertTrue(repo.controlState.value.isOverlayLocked)

        repo.setOverlayActive(false)
        assertFalse(repo.controlState.value.isOverlayActive)
        assertFalse(repo.controlState.value.isOverlayLocked)
    }

    @Test
    fun telemetryRepository_setPinnedPackageTrimsAndClearsOffScreenFlagOnUnpin() {
        val repo = DefaultTelemetryRepository(StubShizukuDataSource())

        repo.setPinnedPackage("  com.miHoYo.GenshinImpact  ")
        assertEquals("com.miHoYo.GenshinImpact", repo.controlState.value.pinnedPackage)

        repo.publishTelemetry(
            com.stride.monitor.domain.model.TelemetrySnapshot(
                fps = 0,
                foregroundApp = "com.miHoYo.GenshinImpact",
                isPinnedTargetOnScreen = false,
            ),
        )
        assertFalse(repo.liveTelemetry.value.isPinnedTargetOnScreen)

        repo.setPinnedPackage("   ")
        assertNull(repo.controlState.value.pinnedPackage)
        assertTrue(repo.liveTelemetry.value.isPinnedTargetOnScreen)
    }

    @Test
    fun formatDrainRate_computesPercentPerHourOnlyForValidDrops() {
        assertEquals(
            "12.0%/hr",
            TelemetryFormatters.formatDrainRate(80, 74, durationMillis = 30 * 60_000L),
        )
        assertNull(TelemetryFormatters.formatDrainRate(80, 80, durationMillis = 30 * 60_000L))
        assertNull(TelemetryFormatters.formatDrainRate(80, 79, durationMillis = 30_000L))
    }

    @Test
    fun buildContentState_populatesPowerAndTemperatureUnitSeries() {
        val detail = RecordingSessionDetail(
            summary = SessionSummary(
                id = 1L,
                startedAtMillis = 1_000L,
                endedAtMillis = 3_000L,
                sampleCount = 3,
                avgFps = 55f,
                minFps = 45,
                maxFps = 60,
                minTempCelsius = 35f,
                maxTempCelsius = 40f,
                startBatteryPercent = 80,
                endBatteryPercent = 79,
                primaryApp = "com.game.test",
                onePercentLowFps = 42,
                avgFrameTimeMs = 18.5f,
                avgPowerWatts = 4.4f,
                peakPowerWatts = 5.1f,
            ),
            samples = listOf(
                TelemetrySample(1_000L, 60, 80, 35f, "com.game.test", 16.7f, 56, 3.8f),
                TelemetrySample(2_000L, 45, 80, 37.5f, "com.game.test", 22.2f, 38, 5.1f),
                TelemetrySample(3_000L, 60, 79, 40f, "com.game.test", 16.7f, 54, 4.3f),
            ),
        )

        val contentC = SessionDetailViewModel.buildContentState(detail)
        assertEquals(3, contentC.samples.size)
        assertEquals(3, contentC.powerSeries.points.size)
        assertEquals("+4.40 W", contentC.powerSeries.avgLabel)
        assertEquals("+5.10 W", contentC.powerSeries.maxLabel)
        assertEquals("40.0°C", contentC.temperatureSeries.maxLabel)

        val contentF = SessionDetailViewModel.buildContentState(
            detail,
            com.stride.monitor.domain.model.TemperatureUnit.FAHRENHEIT,
        )
        assertEquals("104.0°F", contentF.temperatureSeries.maxLabel)
        assertEquals(104, contentF.temperatureSeries.points.last().roundToInt())
    }

    @Test
    fun buildFilteredAppChartData_computesHighlightRangesAndPerAppStats() {
        val samples = listOf(
            TelemetrySample(10_000L, fps = 60, batteryPercent = 90, batteryTempCelsius = 35f, foregroundApp = "com.game.a", onePercentLowFps = 55, powerWatts = 4.5f),
            TelemetrySample(12_000L, fps = 58, batteryPercent = 90, batteryTempCelsius = 36f, foregroundApp = "com.game.a", onePercentLowFps = 52, powerWatts = 4.7f),
            TelemetrySample(14_000L, fps = 0, batteryPercent = 89, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP, powerWatts = 1.5f),
            TelemetrySample(16_000L, fps = 0, batteryPercent = 89, batteryTempCelsius = 34f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP, powerWatts = 1.4f),
            TelemetrySample(18_000L, fps = 60, batteryPercent = 88, batteryTempCelsius = 36f, foregroundApp = "com.game.a", onePercentLowFps = 56, powerWatts = 4.6f),
        )
        val detail = RecordingSessionDetail(
            summary = SessionSummary(
                id = 5L,
                startedAtMillis = 10_000L,
                endedAtMillis = 18_000L,
                sampleCount = 5,
                avgFps = 35.6f,
                minFps = 0,
                maxFps = 60,
                minTempCelsius = 34f,
                maxTempCelsius = 36f,
                startBatteryPercent = 90,
                endBatteryPercent = 88,
                primaryApp = "com.game.a",
            ),
            samples = samples,
        )

        val content = SessionDetailViewModel.buildContentState(detail)
        val gameFilter = SessionDetailViewModel.buildFilteredAppChartData(content, "com.game.a")!!
        val inBackgroundFilter = SessionDetailViewModel.buildFilteredAppChartData(
            content,
            RecordingSessionDetail.IN_BACKGROUND_APP,
        )!!

        // Game appeared in 2 disjoint segments: [0.0..0.375] and [0.875..1.0]
        assertEquals(2, gameFilter.highlightRanges.size)
        assertEquals(0f, gameFilter.highlightRanges[0].start, 0.001f)
        assertEquals(0.375f, gameFilter.highlightRanges[0].endInclusive, 0.001f)
        assertEquals(0.875f, gameFilter.highlightRanges[1].start, 0.001f)
        assertEquals(1f, gameFilter.highlightRanges[1].endInclusive, 0.001f)

        // Per-app stats for game exclude the 0 FPS "In background" samples
        assertEquals(3, gameFilter.sampleCount)
        assertEquals("58", gameFilter.fpsSeries.minLabel)
        assertEquals("60", gameFilter.fpsSeries.maxLabel)
        assertEquals("59.3", gameFilter.fpsSeries.avgLabel)

        // In background appeared in 1 middle segment: [0.375..0.875] with 0 FPS
        assertEquals(1, inBackgroundFilter.highlightRanges.size)
        assertEquals(0.375f, inBackgroundFilter.highlightRanges[0].start, 0.001f)
        assertEquals(0.875f, inBackgroundFilter.highlightRanges[0].endInclusive, 0.001f)
        assertEquals("0", inBackgroundFilter.fpsSeries.maxLabel)
    }

    @Test
    fun resolveTargetOnScreen_detectsCachedZeroFpsBackgroundLayersVsActiveFloatingWindows() {
        // Pinned and focused (even on a static 0 FPS screen or under notification shade) -> on screen.
        assertTrue(
            ShizukuSurfaceComposerDataSource.resolveTargetOnScreen(
                isPinnedTarget = true,
                targetPackage = "com.game.pinned",
                detectedFocusedApp = "com.game.pinned",
                fps = 0.0,
            ),
        )

        // Pinned and rendering behind a floating window (another app has focus) -> on screen.
        assertTrue(
            ShizukuSurfaceComposerDataSource.resolveTargetOnScreen(
                isPinnedTarget = true,
                targetPackage = "com.game.pinned",
                detectedFocusedApp = "com.whatsapp",
                fps = 60.0,
            ),
        )

        // Pinned and minimized (cached VRI layer with 0 FPS while Launcher is focused) -> in background.
        assertFalse(
            ShizukuSurfaceComposerDataSource.resolveTargetOnScreen(
                isPinnedTarget = true,
                targetPackage = "com.game.pinned",
                detectedFocusedApp = "com.android.launcher3",
                fps = 0.0,
            ),
        )

        // Pinned and screen locked (detectedFocusedApp = null, 0 FPS) -> in background.
        assertFalse(
            ShizukuSurfaceComposerDataSource.resolveTargetOnScreen(
                isPinnedTarget = true,
                targetPackage = "com.game.pinned",
                detectedFocusedApp = null,
                fps = 0.0,
            ),
        )

        // Pinned with newly created primary content layer priming behind floating window -> on screen.
        assertTrue(
            ShizukuSurfaceComposerDataSource.resolveTargetOnScreen(
                isPinnedTarget = true,
                targetPackage = "com.game.pinned",
                detectedFocusedApp = "com.whatsapp",
                fps = 0.0,
                hasNewPrimaryContentLayer = true,
            ),
        )

        // Unpinned mode is always on screen.
        assertTrue(
            ShizukuSurfaceComposerDataSource.resolveTargetOnScreen(
                isPinnedTarget = false,
                targetPackage = "com.android.launcher3",
                detectedFocusedApp = null,
                fps = 0.0,
            ),
        )
    }

    @Test
    fun computeLockedWindowAlpha_staysWithinAndroid12MaxObscuringOpacity() {
        // AOSP default 0.8f -> 0.78f (strictly below limit for touch-through).
        assertEquals(0.78f, OverlayManager.computeLockedWindowAlpha(0.8f), 0.001f)
        // Permissive OEM limit 1.0f -> still dimmed to 0.78f.
        assertEquals(0.78f, OverlayManager.computeLockedWindowAlpha(1.0f), 0.001f)
        // Strict OEM limit 0.5f -> capped below 0.5f.
        assertEquals(0.48f, OverlayManager.computeLockedWindowAlpha(0.5f), 0.001f)
        // Extreme low limit -> never exceeds limit.
        assertEquals(0.01f, OverlayManager.computeLockedWindowAlpha(0.01f), 0.001f)
        // Pre-API 31 (null) -> default 0.78f.
        assertEquals(0.78f, OverlayManager.computeLockedWindowAlpha(null), 0.001f)
    }

    @Test
    fun resolveRecordedSampleApp_usesLocalFrameMonitorOnChoreographerFallbackEvenWhenPinned() {
        val choreographerSnapshot = TelemetrySnapshot(
            fps = 60,
            foregroundApp = null,
            isPinnedTargetOnScreen = true,
            fpsSource = FpsSource.CHOREOGRAPHER,
        )
        assertEquals(
            "Local Frame Monitor",
            MonitoringService.resolveRecordedSampleApp(
                pinnedPackage = "com.game.pinned",
                snapshot = choreographerSnapshot,
            ),
        )

        val shizukuOnScreen = TelemetrySnapshot(
            fps = 60,
            foregroundApp = "com.game.pinned",
            isPinnedTargetOnScreen = true,
            fpsSource = FpsSource.ISURFACE_COMPOSER,
        )
        assertEquals(
            "com.game.pinned",
            MonitoringService.resolveRecordedSampleApp(
                pinnedPackage = "com.game.pinned",
                snapshot = shizukuOnScreen,
            ),
        )

        val shizukuOffScreen = shizukuOnScreen.copy(fps = 0, isPinnedTargetOnScreen = false)
        assertEquals(
            RecordingSessionDetail.IN_BACKGROUND_APP,
            MonitoringService.resolveRecordedSampleApp(
                pinnedPackage = "com.game.pinned",
                snapshot = shizukuOffScreen,
            ),
        )

        val unpinnedShizuku = TelemetrySnapshot(
            fps = 60,
            foregroundApp = "com.google.android.youtube",
            isPinnedTargetOnScreen = true,
            fpsSource = FpsSource.ISURFACE_COMPOSER,
        )
        assertEquals(
            "com.google.android.youtube",
            MonitoringService.resolveRecordedSampleApp(
                pinnedPackage = null,
                snapshot = unpinnedShizuku,
            ),
        )
    }

    @Test
    fun telemetryRepository_tracksUiForegroundState() {
        val repo = DefaultTelemetryRepository(StubShizukuDataSource())
        assertFalse(repo.isUiForeground)
        repo.setUiForeground(true)
        assertTrue(repo.isUiForeground)
        repo.setUiForeground(false)
        assertFalse(repo.isUiForeground)
    }

    @Test
    fun monitoringControlState_recordingElapsedMillisUsesMonotonicClockAcrossWallClockJump() {
        val controls = MonitoringControlState(
            isRecording = true,
            recordingStartedAtMillis = 1_765_456_000_000L,
            recordingStartedElapsedMillis = 100_000L,
        )
        // Wall clock jumped backwards by 1 hour (NTP adjustment), monotonic clock advanced 42s.
        val snapshot = TelemetrySnapshot(
            timestampMillis = 1_765_456_000_000L - 3_600_000L,
            elapsedRealtimeMillis = 142_000L,
        )
        assertEquals(42_000L, controls.recordingElapsedMillis(snapshot))

        // Falls back to wall clock when monotonic clock fields are absent.
        val wallOnlyControls = MonitoringControlState(
            isRecording = true,
            recordingStartedAtMillis = 10_000L,
        )
        val wallOnlySnapshot = TelemetrySnapshot(timestampMillis = 25_000L)
        assertEquals(15_000L, wallOnlyControls.recordingElapsedMillis(wallOnlySnapshot))

        // Always 0 when not recording.
        assertEquals(0L, controls.copy(isRecording = false).recordingElapsedMillis(snapshot))
    }

    @Test
    fun pruneExportCache_retainsCurrentAndNewestFiles() {
        val tempDir = Files.createTempDirectory("stride_export_prune_test").toFile()
        try {
            val files = (1..7).map { idx ->
                File(tempDir, "stride_session_$idx.csv").apply {
                    writeText("csv-$idx")
                    setLastModified(1_000_000L + idx * 1_000L)
                }
            }
            // Even if keepFileName has an older mtime, it must be preserved alongside the newest others.
            files[0].setLastModified(500_000L)

            pruneExportCache(exportDir = tempDir, keepFileName = "stride_session_1.csv", maxFiles = 3)

            val remaining = tempDir.listFiles()?.map { it.name }?.toSet().orEmpty()
            assertEquals(
                setOf("stride_session_1.csv", "stride_session_6.csv", "stride_session_7.csv"),
                remaining,
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun computeControlsPopupPlacement_opensAboveAtBottomAndBelowAtTopWithoutMovingPill() {
        // Pill (320x84) at bottom-right (x=720, y=2280) on a 1080x2400 screen.
        val bottomRight = OverlayManager.computeControlsPopupPlacement(
            pillX = 720,
            pillY = 2280,
            pillWidth = 320,
            pillHeight = 84,
            controlsWidth = 680,
            controlsHeight = 160,
            screenWidth = 1080,
            screenHeight = 2400,
            gapPx = 12,
            bottomSafetyMarginPx = 48,
        )
        assertTrue(bottomRight.expandAbove)
        // Directly above pill: 2280 - 12 - 160 = 2108; right-aligned with pill right edge (1040 - 680 = 360).
        assertEquals(360, bottomRight.x)
        assertEquals(2108, bottomRight.y)
        // Pivot points near the pill center on the right half of the popup.
        assertTrue(bottomRight.pivotFractionX > 0.7f)

        // Pill (320x84) at top-left (x=48, y=140): opens cleanly below pill and left-aligned.
        val topLeft = OverlayManager.computeControlsPopupPlacement(
            pillX = 48,
            pillY = 140,
            pillWidth = 320,
            pillHeight = 84,
            controlsWidth = 680,
            controlsHeight = 160,
            screenWidth = 1080,
            screenHeight = 2400,
            gapPx = 12,
            bottomSafetyMarginPx = 48,
        )
        assertFalse(topLeft.expandAbove)
        assertEquals(48, topLeft.x)
        assertEquals(236, topLeft.y)
        assertTrue(topLeft.pivotFractionX < 0.35f)

        // Portrait gesture-mode inset bounds (e.g., 1280x2772 with top status bar 125px and
        // bottom gesture bar 75px -> usable [0, 125, 1280, 2697]): pill at very bottom opens
        // strictly ABOVE the pill with zero overlap.
        val insetBottom = OverlayManager.computeControlsPopupPlacement(
            pillX = 480,
            pillY = 2597,
            pillWidth = 320,
            pillHeight = 100,
            controlsWidth = 720,
            controlsHeight = 160,
            boundsLeft = 0,
            boundsTop = 125,
            boundsRight = 1280,
            boundsBottom = 2697,
            gapPx = 13,
            bottomSafetyMarginPx = 13,
        )
        assertTrue(insetBottom.expandAbove)
        assertTrue(insetBottom.y + 160 <= 2597)
        assertEquals(2597 - 13 - 160, insetBottom.y)
    }

    @Test
    fun appMetadataHelpers_keepStableOrderAndServeCachedKeysWithoutFlash() {
        val page1Order = orderedDistinctAppKeys(
            primary = listOf("com.app.a", "com.app.b", "com.app.c"),
            fallback = listOf("com.app.a", "com.app.b"),
        )
        val page2Order = orderedDistinctAppKeys(
            primary = listOf("com.app.a", "com.app.b", "com.app.c"),
            fallback = listOf("com.app.c", "com.app.b"),
        )
        assertEquals(page1Order, page2Order)
        assertEquals(listOf("com.app.a", "com.app.b", "com.app.c"), page1Order)

        val metaA = ResolvedAppMeta("com.app.a", "App A", icon = null)
        val metaB = ResolvedAppMeta("com.app.b", "App B", icon = null)
        val metaOld = ResolvedAppMeta("com.app.old", "Old App", icon = null)

        // When all keys are already cached (missingKeys empty), cached map is returned directly
        // without leaking stale async entries from a previous key set.
        val allCached = mergeResolvedAppMetadata(
            cached = mapOf("com.app.a" to metaA),
            asyncLoaded = mapOf("com.app.old" to metaOld),
            missingKeys = emptyList(),
        )
        assertEquals(mapOf("com.app.a" to metaA), allCached)

        // While a missing key is still loading (asyncLoaded empty or stale), cached keys are
        // still immediately served on frame 0.
        val partialPending = mergeResolvedAppMetadata(
            cached = mapOf("com.app.a" to metaA),
            asyncLoaded = mapOf("com.app.old" to metaOld),
            missingKeys = listOf("com.app.b"),
        )
        assertEquals(mapOf("com.app.a" to metaA), partialPending)

        // Once the missing key arrives from IO, both cached and newly loaded entries are present.
        val partialLoaded = mergeResolvedAppMetadata(
            cached = mapOf("com.app.a" to metaA),
            asyncLoaded = mapOf("com.app.b" to metaB, "com.app.old" to metaOld),
            missingKeys = listOf("com.app.b"),
        )
        assertEquals(mapOf("com.app.a" to metaA, "com.app.b" to metaB), partialLoaded)
    }
}

private class StubShizukuDataSource : ShizukuDataSource {
    override val state: StateFlow<ShizukuState> = MutableStateFlow(ShizukuState())
    override fun startListening() = Unit
    override fun stopListening() = Unit
    override fun checkConnection(): Boolean = false
    override fun refreshPermission(): Boolean = false
    override fun requestPermission() = Unit
    override suspend fun executeCommand(command: String): Result<String> = Result.failure(UnsupportedOperationException())
}
