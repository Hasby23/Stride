package com.example.devicemonitorv2

import com.example.devicemonitorv2.data.repository.DefaultSessionRepository
import com.example.devicemonitorv2.data.repository.DefaultTelemetryRepository
import com.example.devicemonitorv2.data.source.AndroidBatteryDataSource
import com.example.devicemonitorv2.data.source.LayerLatencyState
import com.example.devicemonitorv2.data.source.ShizukuDataSource
import com.example.devicemonitorv2.data.source.SurfaceFlingerLatencyData
import com.example.devicemonitorv2.data.source.SurfaceFlingerParser
import com.example.devicemonitorv2.domain.export.SessionCsvExporter
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.ShizukuState
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.ui.components.TelemetryFormatters
import com.example.devicemonitorv2.ui.components.interpolateValueAtFraction
import com.example.devicemonitorv2.ui.detail.SessionDetailViewModel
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
    fun computePowerReading_handlesStandardMicroAmpNegativeAndPositiveConventions() {
        val standardDischarge = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = -1_200_000,
            rawVoltage = 4_000,
            isCharging = false,
        )
        assertEquals(1200, standardDischarge.currentMilliamps)
        assertEquals(4000, standardDischarge.voltageMillivolts)
        assertEquals(4.80f, standardDischarge.powerWatts ?: 0f, 0.01f)

        val oemPositiveDischarge = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 1_200_000,
            rawVoltage = 4_000_000, // microvolts
            isCharging = false,
        )
        assertEquals(1200, oemPositiveDischarge.currentMilliamps)
        assertEquals(4000, oemPositiveDischarge.voltageMillivolts)
        assertEquals(4.80f, oemPositiveDischarge.powerWatts ?: 0f, 0.01f)
    }

    @Test
    fun computePowerReading_handlesLegacyMilliampHeuristicAndTrickleChargeSeparately() {
        val legacyMilliampDischarge = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 850,
            rawVoltage = 3_900,
            isCharging = false,
        )
        assertEquals(850, legacyMilliampDischarge.currentMilliamps)
        assertEquals(3.315f, legacyMilliampDischarge.powerWatts ?: 0f, 0.01f)

        val trickleChargeMicroAmps = AndroidBatteryDataSource.computePowerReading(
            rawCurrent = 5_000,
            rawVoltage = 4_300,
            isCharging = true,
        )
        assertEquals(5, trickleChargeMicroAmps.currentMilliamps)
        assertEquals(0.0215f, trickleChargeMicroAmps.powerWatts ?: 0f, 0.002f)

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
            com.example.devicemonitorv2.domain.model.TelemetrySnapshot(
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
        assertEquals("4.40 W", contentC.powerSeries.avgLabel)
        assertEquals("5.10 W", contentC.powerSeries.maxLabel)
        assertEquals("40.0°C", contentC.temperatureSeries.maxLabel)

        val contentF = SessionDetailViewModel.buildContentState(
            detail,
            com.example.devicemonitorv2.domain.model.TemperatureUnit.FAHRENHEIT,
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
