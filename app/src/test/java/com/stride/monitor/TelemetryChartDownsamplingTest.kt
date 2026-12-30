package com.stride.monitor

import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.ui.components.DEFAULT_MAX_CHART_POINTS
import com.stride.monitor.ui.components.downsampleMinMax
import com.stride.monitor.ui.components.downsampleMinMaxXY
import com.stride.monitor.ui.components.interpolateValueAtFraction
import com.stride.monitor.ui.detail.SessionDetailViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun downsampleMinMaxXY_preservesTimelinePositionsAndExtremes() {
        val count = 1_000
        val xs = List(count) { i -> (i.toFloat() / (count - 1)) * (i.toFloat() / (count - 1)) } // non-linear X
        val ys = MutableList(count) { 60f }
        ys[250] = 14f
        ys[750] = 120f

        val result = downsampleMinMaxXY(xs, ys, maxPoints = DEFAULT_MAX_CHART_POINTS)

        assertEquals(result.xFractions.size, result.values.size)
        assertTrue(result.values.size <= DEFAULT_MAX_CHART_POINTS)
        assertEquals(0f, result.xFractions.first(), 0.0001f)
        assertEquals(1f, result.xFractions.last(), 0.0001f)

        val dropIndex = result.values.indexOf(14f)
        val peakIndex = result.values.indexOf(120f)
        assertTrue(dropIndex > 0)
        assertTrue(peakIndex > dropIndex)
        assertEquals(xs[250], result.xFractions[dropIndex], 0.0001f)
        assertEquals(xs[750], result.xFractions[peakIndex], 0.0001f)

        for (i in 1 until result.xFractions.size) {
            assertTrue(result.xFractions[i] >= result.xFractions[i - 1])
        }
    }

    @Test
    fun buildContentState_preservesNullTailAndNonUniformTimestampsInXFractions() {
        val startMs = 10_000L
        // Non-uniform timestamps over 10s; powerWatts is only present in the first 4s (0.0..0.4).
        val samples = listOf(
            TelemetrySample(startMs + 0L, fps = 60, batteryPercent = 90, batteryTempCelsius = 35f, foregroundApp = "com.game", powerWatts = 4.0f),
            TelemetrySample(startMs + 2_000L, fps = 58, batteryPercent = 90, batteryTempCelsius = 36f, foregroundApp = "com.game", powerWatts = 5.0f),
            TelemetrySample(startMs + 4_000L, fps = 55, batteryPercent = 89, batteryTempCelsius = 37f, foregroundApp = "com.game", powerWatts = 6.0f),
            TelemetrySample(startMs + 9_000L, fps = 30, batteryPercent = 88, batteryTempCelsius = 38f, foregroundApp = "com.other", powerWatts = null),
            TelemetrySample(startMs + 10_000L, fps = 30, batteryPercent = 88, batteryTempCelsius = 38f, foregroundApp = "com.other", powerWatts = null),
        )
        val detail = RecordingSessionDetail(
            summary = SessionSummary(
                id = 9L,
                startedAtMillis = startMs,
                endedAtMillis = startMs + 10_000L,
                sampleCount = samples.size,
                avgFps = 46.6f,
                minFps = 30,
                maxFps = 60,
                minTempCelsius = 35f,
                maxTempCelsius = 38f,
                startBatteryPercent = 90,
                endBatteryPercent = 88,
                primaryApp = "com.game",
            ),
            samples = samples,
        )

        val content = SessionDetailViewModel.buildContentState(detail)

        assertEquals(listOf(0.0f, 0.2f, 0.4f, 0.9f, 1.0f), content.fpsSeries.xFractions)
        assertEquals(listOf(0.0f, 0.2f, 0.4f), content.powerSeries.xFractions)
        assertEquals(listOf(4.0f, 5.0f, 6.0f), content.powerSeries.points)

        // Scrubbing inside power range interpolates accurately; scrubbing past 0.4 returns null.
        assertEquals(
            4.5f,
            interpolateValueAtFraction(content.powerSeries.points, content.powerSeries.xFractions, 0.1f) ?: 0f,
            0.001f,
        )
        assertNull(
            interpolateValueAtFraction(content.powerSeries.points, content.powerSeries.xFractions, 0.8f),
        )
    }
}
