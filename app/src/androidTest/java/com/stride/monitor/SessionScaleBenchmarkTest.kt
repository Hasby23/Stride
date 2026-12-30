package com.stride.monitor

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.stride.monitor.data.local.AppDatabase
import com.stride.monitor.data.repository.DefaultSessionRepository
import com.stride.monitor.domain.export.SessionCsvExporter
import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.ui.detail.SessionDetailViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sin

/**
 * Benchmarks History fetch, Session Detail load, app-filter switching, finalization, CSV export,
 * and CASCADE deletion against a realistic on-disk Room database populated with 40 sessions
 * lasting 30 minutes to 2 hours at a 1-second sampling interval (~180,000 sample rows total).
 *
 * Uses an isolated temporary database (`test_scale_benchmark.db`) and cleans it up in `finally`,
 * leaving the user's real `stride_db` untouched.
 */
@RunWith(AndroidJUnit4::class)
class SessionScaleBenchmarkTest {

    @Test
    fun benchmarkHistoryAndLongSessions_30MinTo2HoursAt1Hz() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "test_scale_benchmark.db"
        context.deleteDatabase(dbName)

        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        val repo = DefaultSessionRepository(db.sessionDao())

        try {
            // 40 realistic sessions: 10x 30m (1,800), 10x 60m (3,600), 10x 90m (5,400), 10x 120m (7,200)
            // Total = 180,000 samples across 40 sessions (~50 hours of telemetry).
            val durationMinutesPattern = listOf(30, 60, 90, 120)
            val appPackages = listOf(
                "com.miHoYo.GenshinImpact",
                "com.kurogame.wutheringwaves",
                "com.google.android.youtube",
                "com.tencent.ig",
                "com.android.chrome",
            )

            val sessionIdsByMinutes = LinkedHashMap<Int, Long>()
            var totalSamplesInserted = 0
            val baseStartMs = 1_765_000_000_000L

            val seedStartMs = SystemClock.elapsedRealtime()
            for (index in 0 until 40) {
                val minutes = durationMinutesPattern[index % durationMinutesPattern.size]
                val sampleCount = minutes * 60
                val primaryPkg = appPackages[index % appPackages.size]
                val secondaryPkg = appPackages[(index + 1) % appPackages.size]
                val samples = generateDummySamples(
                    startMillis = baseStartMs + index * 10_000_000L,
                    sampleCount = sampleCount,
                    primaryApp = primaryPkg,
                    secondaryApp = secondaryPkg,
                )
                val id = repo.saveSession(samples)!!
                sessionIdsByMinutes[minutes] = id
                totalSamplesInserted += sampleCount
            }
            val seedElapsedMs = SystemClock.elapsedRealtime() - seedStartMs

            val dbFile = context.getDatabasePath(dbName)
            val walFile = java.io.File("${dbFile.path}-wal")
            val dbSizeBytes = dbFile.length() + (if (walFile.exists()) walFile.length() else 0L)
            val dbSizeMb = dbSizeBytes / (1024.0 * 1024.0)

            // 1. History fetch (all 40 sessions)
            val historyColdStart = SystemClock.elapsedRealtimeNanos()
            val historySessions = repo.observeSessions().first()
            val historyColdMs = (SystemClock.elapsedRealtimeNanos() - historyColdStart) / 1_000_000.0
            assertEquals(40, historySessions.size)

            var historyWarmTotalNs = 0L
            repeat(5) {
                val t0 = SystemClock.elapsedRealtimeNanos()
                val rows = repo.observeSessions().first()
                historyWarmTotalNs += SystemClock.elapsedRealtimeNanos() - t0
                assertEquals(40, rows.size)
            }
            val historyWarmAvgMs = (historyWarmTotalNs / 5.0) / 1_000_000.0

            // 2. Open 30-min session (1,800 samples)
            val id30m = sessionIdsByMinutes[30]!!
            val t30Db0 = SystemClock.elapsedRealtimeNanos()
            val detail30m = repo.observeSessionDetail(id30m).first()!!
            val db30mMs = (SystemClock.elapsedRealtimeNanos() - t30Db0) / 1_000_000.0
            assertEquals(1_800, detail30m.samples.size)

            val t30Build0 = SystemClock.elapsedRealtimeNanos()
            val content30m = SessionDetailViewModel.buildContentState(detail30m)
            val build30mMs = (SystemClock.elapsedRealtimeNanos() - t30Build0) / 1_000_000.0

            val t30Filter0 = SystemClock.elapsedRealtimeNanos()
            val filtered30m = SessionDetailViewModel.buildFilteredAppChartData(
                content30m,
                content30m.appBreakdown.first().appName,
            )
            val filter30mMs = (SystemClock.elapsedRealtimeNanos() - t30Filter0) / 1_000_000.0
            assertNotNull(filtered30m)

            // 3. Open 2-hour session (7,200 samples)
            val id2h = sessionIdsByMinutes[120]!!
            val t2hDb0 = SystemClock.elapsedRealtimeNanos()
            val detail2h = repo.observeSessionDetail(id2h).first()!!
            val db2hMs = (SystemClock.elapsedRealtimeNanos() - t2hDb0) / 1_000_000.0
            assertEquals(7_200, detail2h.samples.size)

            val t2hBuild0 = SystemClock.elapsedRealtimeNanos()
            val content2h = SessionDetailViewModel.buildContentState(detail2h)
            val build2hMs = (SystemClock.elapsedRealtimeNanos() - t2hBuild0) / 1_000_000.0

            val t2hFilter0 = SystemClock.elapsedRealtimeNanos()
            val filtered2h = SessionDetailViewModel.buildFilteredAppChartData(
                content2h,
                content2h.appBreakdown.first().appName,
            )
            val filter2hMs = (SystemClock.elapsedRealtimeNanos() - t2hFilter0) / 1_000_000.0
            assertNotNull(filtered2h)

            val t2hCsv0 = SystemClock.elapsedRealtimeNanos()
            val csv2h = SessionCsvExporter.buildCsv(detail2h)
            val csv2hMs = (SystemClock.elapsedRealtimeNanos() - t2hCsv0) / 1_000_000.0
            assertTrue(csv2h.length > 100_000)

            // 4. Finalize a 2-hour draft session (simulates tapping Stop after a 2-hour recording)
            val draftSamples = generateDummySamples(
                startMillis = baseStartMs + 999_000_000L,
                sampleCount = 7_200,
                primaryApp = "com.miHoYo.GenshinImpact",
                secondaryApp = "com.google.android.youtube",
            )
            val draftId = repo.startDraftSession(draftSamples.first().timestampMillis)
            for (chunk in draftSamples.dropLast(15).chunked(30)) {
                repo.appendSamples(draftId, chunk)
            }
            val tFinalize0 = SystemClock.elapsedRealtimeNanos()
            val finalizedId = repo.finalizeSession(draftId, draftSamples.takeLast(15))
            val finalize2hMs = (SystemClock.elapsedRealtimeNanos() - tFinalize0) / 1_000_000.0
            assertEquals(draftId, finalizedId)

            // 5. CASCADE delete a 2-hour session (7,200 sample rows)
            val tDelete0 = SystemClock.elapsedRealtimeNanos()
            repo.deleteSession(draftId)
            val delete2hMs = (SystemClock.elapsedRealtimeNanos() - tDelete0) / 1_000_000.0

            val report = buildString {
                appendLine("=== STRIDE ON-DEVICE SCALE BENCHMARK (40 sessions, $totalSamplesInserted samples, ${"%.2f".format(dbSizeMb)} MB DB) ===")
                appendLine("Seed 40 sessions (180k rows): ${seedElapsedMs} ms")
                appendLine("History fetch (40 sessions): cold=${"%.2f".format(historyColdMs)} ms, warmAvg=${"%.2f".format(historyWarmAvgMs)} ms")
                appendLine("30m session (1,800 rows): db=${"%.2f".format(db30mMs)} ms, buildState=${"%.2f".format(build30mMs)} ms, appFilter=${"%.2f".format(filter30mMs)} ms")
                appendLine("2h session (7,200 rows): db=${"%.2f".format(db2hMs)} ms, buildState=${"%.2f".format(build2hMs)} ms, appFilter=${"%.2f".format(filter2hMs)} ms, csvExport=${"%.2f".format(csv2hMs)} ms")
                appendLine("2h stop/finalize (7,200 rows): ${"%.2f".format(finalize2hMs)} ms")
                appendLine("2h CASCADE delete (7,200 rows): ${"%.2f".format(delete2hMs)} ms")
            }
            Log.i(TAG, report)
            InstrumentationRegistry.getInstrumentation().sendStatus(
                0,
                Bundle().apply { putString("benchmark_report", report) },
            )
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    private fun generateDummySamples(
        startMillis: Long,
        sampleCount: Int,
        primaryApp: String,
        secondaryApp: String,
    ): List<TelemetrySample> {
        val list = ArrayList<TelemetrySample>(sampleCount)
        for (i in 0 until sampleCount) {
            val phase = i.toDouble() / sampleCount.toDouble()
            val app = when {
                i % 900 in 810..845 -> RecordingSessionDetail.IN_BACKGROUND_APP
                i % 900 in 700..809 -> secondaryApp
                else -> primaryApp
            }
            val wave = sin(i * 0.03)
            val fps = if (app == RecordingSessionDetail.IN_BACKGROUND_APP) {
                0
            } else {
                (56 + (wave * 6.0)).toInt().coerceIn(32, 60)
            }
            val onePercentLow = if (fps > 0) (fps - 7).coerceAtLeast(24) else null
            val frameTimeMs = if (fps > 0) 1_000f / fps else null
            val tempC = (33.0 + phase * 7.5 + wave * 0.6).toFloat()
            val batteryPct = (92 - (phase * 42.0).toInt()).coerceIn(10, 100)
            // Simulate occasional plugged-in charging segment mid-session.
            val powerW = if (i in (sampleCount / 2)..(sampleCount / 2 + 180)) {
                (12.0 + wave * 1.5).toFloat()
            } else if (app == RecordingSessionDetail.IN_BACKGROUND_APP) {
                -1.2f
            } else {
                (-4.8 - wave * 0.9).toFloat()
            }
            list.add(
                TelemetrySample(
                    timestampMillis = startMillis + i * 1_000L,
                    fps = fps,
                    batteryPercent = batteryPct,
                    batteryTempCelsius = tempC,
                    foregroundApp = app,
                    frameTimeMs = frameTimeMs,
                    onePercentLowFps = onePercentLow,
                    powerWatts = powerW,
                ),
            )
        }
        return list
    }

    companion object {
        private const val TAG = "StrideScaleBench"
    }
}
