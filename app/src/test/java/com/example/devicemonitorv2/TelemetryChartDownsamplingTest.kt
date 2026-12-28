package com.example.devicemonitorv2

import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.ui.components.DEFAULT_MAX_CHART_POINTS
import com.example.devicemonitorv2.ui.components.downsampleMinMax
import com.example.devicemonitorv2.ui.detail.SessionDetailViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryChartDownsamplingTest {

    @Test
    fun downsampleMinMax_returnsOriginalWhenUnderLimit() {
        val values = listOf(60f, 58f, 59f, 60f)
        assertEquals(values, downsampleMinMax(values, maxPoints = 180))
    }

    @Test
    fun downsampleMinMax_capsLongSessionAndPreservesExtremes() {
        // 1 hour 6 minutes at 1 sample/second = 3,960 samples
        val samples = MutableList(3_960) { i ->
            if (i % 2 == 0) 60f else 54f
        }
        // Inject sharp FPS drop and high spike inside the session
        samples[1_234] = 12f
        samples[2_567] = 120f

        val downsampled = downsampleMinMax(samples, maxPoints = DEFAULT_MAX_CHART_POINTS)

        assertTrue(downsampled.size <= DEFAULT_MAX_CHART_POINTS)
        assertEquals(samples.first(), downsampled.first(), 0.001f)
        assertEquals(samples.last(), downsampled.last(), 0.001f)
        assertTrue("Expected FPS drop to be preserved", downsampled.contains(12f))
        assertTrue("Expected FPS peak to be preserved", downsampled.contains(120f))
    }

    @Test
    fun buildContentState_precomputesDownsampledSeriesAndStats() {
        val sampleCount = 3_960
        val startMs = 1_765_456_000_000L
        val samples = List(sampleCount) { i ->
            TelemetrySample(
                timestampMillis = startMs + i * 1_000L,
                fps = if (i == 500) 15 else 60,
                batteryPercent = 100 - (i * 11 / (sampleCount - 1)),
                batteryTempCelsius = 34.0f + (i % 10) * 0.5f,
                foregroundApp = if (i < 3_000) "com.game.heavy" else "com.android.launcher3",
            )
        }
        val detail = RecordingSessionDetail(
            summary = SessionSummary(
                id = 1L,
                startedAtMillis = startMs,
                endedAtMillis = startMs + (sampleCount - 1) * 1_000L,
                sampleCount = sampleCount,
                avgFps = 59.98f,
                minFps = 15,
                maxFps = 60,
                minTempCelsius = 34.0f,
                maxTempCelsius = 38.5f,
                startBatteryPercent = 100,
                endBatteryPercent = 89,
                primaryApp = "com.game.heavy",
            ),
            samples = samples,
        )

        val content = SessionDetailViewModel.buildContentState(detail)

        assertTrue(content.fpsSeries.points.size <= DEFAULT_MAX_CHART_POINTS)
        assertTrue(content.temperatureSeries.points.size <= DEFAULT_MAX_CHART_POINTS)
        assertTrue(content.batterySeries.points.size <= DEFAULT_MAX_CHART_POINTS)
        assertTrue(content.fpsSeries.points.contains(15f))
        assertEquals("15", content.fpsSeries.minLabel)
        assertEquals("60", content.fpsSeries.maxLabel)
        assertEquals("89%", content.batterySeries.minLabel)
        assertEquals("100%", content.batterySeries.maxLabel)
        assertEquals(2, content.appBreakdown.size)
        assertEquals("com.game.heavy", content.appBreakdown.first().appName)
    }
}
