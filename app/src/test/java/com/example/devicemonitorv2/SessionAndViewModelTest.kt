package com.example.devicemonitorv2

import com.example.devicemonitorv2.data.repository.DefaultSessionRepository
import com.example.devicemonitorv2.data.repository.SessionRepository
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.TelemetrySample
import com.example.devicemonitorv2.ui.history.HistoryUiState
import com.example.devicemonitorv2.ui.history.HistoryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionAndViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun buildSessionEntity_returnsNullForEmptySamples() {
        assertNull(DefaultSessionRepository.buildSessionEntity(emptyList()))
    }

    @Test
    fun buildSessionEntity_aggregatesStatsAndPrimaryAppCorrectly() {
        val samples = listOf(
            TelemetrySample(2_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 36.0f, foregroundApp = "com.game.a"),
            TelemetrySample(1_000L, fps = 30, batteryPercent = 81, batteryTempCelsius = 34.5f, foregroundApp = "com.launcher"),
            TelemetrySample(3_000L, fps = 60, batteryPercent = 79, batteryTempCelsius = null, foregroundApp = "com.game.a"),
        )

        val entity = DefaultSessionRepository.buildSessionEntity(samples)!!

        assertEquals(1_000L, entity.startedAtMillis)
        assertEquals(3_000L, entity.endedAtMillis)
        assertEquals(3, entity.sampleCount)
        assertEquals(30, entity.minFps)
        assertEquals(60, entity.maxFps)
        assertEquals(50.0f, entity.avgFps, 0.01f)
        assertEquals(34.5f, entity.minTempCelsius ?: 0f, 0.01f)
        assertEquals(36.0f, entity.maxTempCelsius ?: 0f, 0.01f)
        assertEquals(81, entity.startBatteryPercent)
        assertEquals(79, entity.endBatteryPercent)
        assertEquals("com.game.a", entity.primaryApp)
    }

    @Test
    fun buildSessionEntity_prefersActiveAppOverInBackgroundForPrimaryApp() {
        val samples = listOf(
            TelemetrySample(1_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 36f, foregroundApp = "com.game.pinned"),
            TelemetrySample(2_000L, fps = 0, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP),
            TelemetrySample(3_000L, fps = 0, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP),
            TelemetrySample(4_000L, fps = 0, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP),
        )

        val entity = DefaultSessionRepository.buildSessionEntity(samples)!!
        assertEquals("com.game.pinned", entity.primaryApp)

        val detail = RecordingSessionDetail(
            summary = SessionSummary(
                id = 1L,
                startedAtMillis = 1_000L,
                endedAtMillis = 4_000L,
                sampleCount = 4,
                avgFps = entity.avgFps,
                minFps = entity.minFps,
                maxFps = entity.maxFps,
                minTempCelsius = entity.minTempCelsius,
                maxTempCelsius = entity.maxTempCelsius,
                startBatteryPercent = entity.startBatteryPercent,
                endBatteryPercent = entity.endBatteryPercent,
                primaryApp = entity.primaryApp,
            ),
            samples = samples,
        )

        val breakdown = detail.appBreakdown.associateBy { it.appName }
        assertEquals(2, breakdown.size)
        assertTrue(breakdown.containsKey("com.game.pinned"))
        assertTrue(breakdown.containsKey(RecordingSessionDetail.IN_BACKGROUND_APP))
        assertEquals(500L, breakdown["com.game.pinned"]?.durationMillis)
        assertEquals(2_500L, breakdown[RecordingSessionDetail.IN_BACKGROUND_APP]?.durationMillis)
    }

    @Test
    fun historyViewModel_emitsEmptyThenContentAndDeletesSession() = runTest {
        val fakeRepo = FakeSessionRepository()
        val viewModel = HistoryViewModel(fakeRepo)

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        advanceUntilIdle()
        assertEquals(HistoryUiState.Empty, viewModel.uiState.value)

        val sessionId = fakeRepo.saveSession(
            listOf(
                TelemetrySample(1_000L, 60, 90, 35.0f, "com.example.app"),
                TelemetrySample(2_000L, 58, 90, 35.5f, "com.example.app"),
            ),
        )!!
        advanceUntilIdle()

        val contentState = viewModel.uiState.value
        assertTrue(contentState is HistoryUiState.Content)
        assertEquals(1, (contentState as HistoryUiState.Content).sessions.size)

        viewModel.deleteSession(sessionId)
        advanceUntilIdle()
        assertEquals(HistoryUiState.Empty, viewModel.uiState.value)

        collectJob.cancel()
    }

    @Test
    fun appBreakdown_computesElapsedDurationAcrossNonOneSecondIntervals() {
        // Unsorted input with uneven gaps:
        // t=1s (A) --[4s]--> t=5s (A) --[2s]--> t=7s (B) --[2s]--> t=9s (B)
        // Expected: A = 4s + 1s = 5s (62.5%), B = 1s + 2s = 3s (37.5%), total = 8s.
        val samples = listOf(
            TelemetrySample(7_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = "com.app.b"),
            TelemetrySample(1_000L, fps = 60, batteryPercent = 81, batteryTempCelsius = 35f, foregroundApp = "com.app.a"),
            TelemetrySample(9_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = "com.app.b"),
            TelemetrySample(5_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = "com.app.a"),
        )
        val summary = SessionSummary(
            id = 1L,
            startedAtMillis = 1_000L,
            endedAtMillis = 9_000L,
            sampleCount = 4,
            avgFps = 60f,
            minFps = 60,
            maxFps = 60,
            minTempCelsius = 35f,
            maxTempCelsius = 35f,
            startBatteryPercent = 81,
            endBatteryPercent = 80,
            primaryApp = "com.app.a",
        )

        val breakdown = RecordingSessionDetail(summary, samples).appBreakdown

        assertEquals(2, breakdown.size)
        assertEquals("com.app.a", breakdown[0].appName)
        assertEquals(2, breakdown[0].sampleCount)
        assertEquals(5_000L, breakdown[0].durationMillis)
        assertEquals(0.625f, breakdown[0].fraction, 0.001f)

        assertEquals("com.app.b", breakdown[1].appName)
        assertEquals(2, breakdown[1].sampleCount)
        assertEquals(3_000L, breakdown[1].durationMillis)
        assertEquals(0.375f, breakdown[1].fraction, 0.001f)
        assertEquals(summary.durationMillis, breakdown.sumOf { it.durationMillis })
    }

    @Test
    fun appBreakdown_handlesSingleSampleSessionGracefully() {
        val sample = TelemetrySample(5_000L, fps = 60, batteryPercent = 90, batteryTempCelsius = 34f, foregroundApp = "com.solo")
        val summary = SessionSummary(
            id = 2L,
            startedAtMillis = 5_000L,
            endedAtMillis = 5_000L,
            sampleCount = 1,
            avgFps = 60f,
            minFps = 60,
            maxFps = 60,
            minTempCelsius = 34f,
            maxTempCelsius = 34f,
            startBatteryPercent = 90,
            endBatteryPercent = 90,
            primaryApp = "com.solo",
        )

        val breakdown = RecordingSessionDetail(summary, listOf(sample)).appBreakdown

        assertEquals(1, breakdown.size)
        assertEquals("com.solo", breakdown.single().appName)
        assertEquals(1, breakdown.single().sampleCount)
        assertEquals(0L, breakdown.single().durationMillis)
        assertEquals(1.0f, breakdown.single().fraction, 0.001f)
    }
}

private class FakeSessionRepository : SessionRepository {
    private data class StoredSession(
        val summary: SessionSummary,
        val samples: List<TelemetrySample>,
        val isInProgress: Boolean,
    )

    private var nextId = 1L
    private val sessions = MutableStateFlow<List<StoredSession>>(emptyList())

    override fun observeSessions(): Flow<List<SessionSummary>> =
        sessions.map { list -> list.filterNot { it.isInProgress }.map { it.summary } }

    override fun observeSessionDetail(sessionId: Long): Flow<RecordingSessionDetail?> =
        sessions.map { list ->
            list.firstOrNull { it.summary.id == sessionId }
                ?.let { RecordingSessionDetail(it.summary, it.samples) }
        }

    override suspend fun saveSession(samples: List<TelemetrySample>): Long? {
        val entity = DefaultSessionRepository.buildSessionEntity(samples) ?: return null
        val id = nextId++
        val summary = SessionSummary(
            id = id,
            startedAtMillis = entity.startedAtMillis,
            endedAtMillis = entity.endedAtMillis,
            sampleCount = entity.sampleCount,
            avgFps = entity.avgFps,
            minFps = entity.minFps,
            maxFps = entity.maxFps,
            minTempCelsius = entity.minTempCelsius,
            maxTempCelsius = entity.maxTempCelsius,
            startBatteryPercent = entity.startBatteryPercent,
            endBatteryPercent = entity.endBatteryPercent,
            primaryApp = entity.primaryApp,
        )
        sessions.value = sessions.value + StoredSession(summary, samples, isInProgress = false)
        return id
    }

    override suspend fun startDraftSession(startedAtMillis: Long): Long {
        val id = nextId++
        val draftSummary = SessionSummary(
            id = id,
            startedAtMillis = startedAtMillis,
            endedAtMillis = startedAtMillis,
            sampleCount = 0,
            avgFps = 0f,
            minFps = 0,
            maxFps = 0,
            minTempCelsius = null,
            maxTempCelsius = null,
            startBatteryPercent = null,
            endBatteryPercent = null,
            primaryApp = RecordingSessionDetail.UNKNOWN_APP,
        )
        sessions.value = sessions.value + StoredSession(draftSummary, emptyList(), isInProgress = true)
        return id
    }

    override suspend fun appendSamples(sessionId: Long, samples: List<TelemetrySample>) {
        if (samples.isEmpty()) return
        sessions.value = sessions.value.map { stored ->
            if (stored.summary.id == sessionId) {
                stored.copy(samples = stored.samples + samples)
            } else {
                stored
            }
        }
    }

    override suspend fun finalizeSession(
        sessionId: Long,
        trailingSamples: List<TelemetrySample>,
    ): Long? {
        val existing = sessions.value.firstOrNull { it.summary.id == sessionId } ?: return null
        val allSamples = existing.samples + trailingSamples
        val entity = DefaultSessionRepository.buildSessionEntity(allSamples, sessionId = sessionId)
        if (entity == null) {
            deleteSession(sessionId)
            return null
        }
        val finalizedSummary = SessionSummary(
            id = sessionId,
            startedAtMillis = entity.startedAtMillis,
            endedAtMillis = entity.endedAtMillis,
            sampleCount = entity.sampleCount,
            avgFps = entity.avgFps,
            minFps = entity.minFps,
            maxFps = entity.maxFps,
            minTempCelsius = entity.minTempCelsius,
            maxTempCelsius = entity.maxTempCelsius,
            startBatteryPercent = entity.startBatteryPercent,
            endBatteryPercent = entity.endBatteryPercent,
            primaryApp = entity.primaryApp,
        )
        sessions.value = sessions.value.map { stored ->
            if (stored.summary.id == sessionId) {
                StoredSession(finalizedSummary, allSamples.sortedBy { it.timestampMillis }, isInProgress = false)
            } else {
                stored
            }
        }
        return sessionId
    }

    override suspend fun recoverUnfinishedSessions(excludeSessionId: Long?): Int {
        val draftIds = sessions.value
            .filter { it.isInProgress && it.summary.id != excludeSessionId }
            .map { it.summary.id }
        var recovered = 0
        for (draftId in draftIds) {
            if (finalizeSession(draftId, emptyList()) != null) {
                recovered++
            }
        }
        return recovered
    }

    override suspend fun deleteSession(sessionId: Long) {
        sessions.value = sessions.value.filterNot { it.summary.id == sessionId }
    }

    override suspend fun clearAllSessions() {
        sessions.value = sessions.value.filter { it.isInProgress }
    }
}
