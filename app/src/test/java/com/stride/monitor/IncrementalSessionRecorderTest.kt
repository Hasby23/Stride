package com.stride.monitor

import com.stride.monitor.data.repository.DefaultSessionRepository
import com.stride.monitor.data.repository.SessionRepository
import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.service.IncrementalSessionRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IncrementalSessionRecorderTest {

    @Test
    fun periodicFlushes_persistBatchesAndFinalizeComputesExactSummary() = runTest {
        val repo = InMemorySessionRepository()
        val recorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 4,
        )

        assertTrue(recorder.startRecording(startedAtMillis = 1_000L))
        advanceUntilIdle()
        assertEquals(1, repo.draftCount())
        assertTrue(repo.observeSessions().first().isEmpty())

        // Record 9 samples with batchSize = 4 -> 2 periodic flushes (4 + 4), 1 trailing in RAM.
        for (i in 1..9) {
            recorder.recordSample(
                TelemetrySample(
                    timestampMillis = i * 1_000L,
                    fps = 50 + i,
                    batteryPercent = 90 - (i / 3),
                    batteryTempCelsius = 34.0f + i * 0.5f,
                    foregroundApp = if (i <= 6) "com.game.alpha" else "com.launcher",
                ),
            )
        }
        advanceUntilIdle()

        assertEquals(2, repo.appendCallCount)
        assertEquals(8, repo.persistedSampleCountForAllSessions())
        assertTrue(repo.observeSessions().first().isEmpty())

        val finalizeJob = recorder.stopRecording()
        assertNotNull(finalizeJob)
        assertTrue(recorder.hasPendingFinalization())

        finalizeJob!!.join()
        assertFalse(recorder.hasPendingFinalization())
        assertEquals(0, repo.draftCount())

        val summaries = repo.observeSessions().first()
        assertEquals(1, summaries.size)
        val summary = summaries.single()
        assertEquals(9, summary.sampleCount)
        assertEquals(1_000L, summary.startedAtMillis)
        assertEquals(9_000L, summary.endedAtMillis)
        assertEquals(51, summary.minFps)
        assertEquals(59, summary.maxFps)
        assertEquals(55.0f, summary.avgFps, 0.01f)
        assertEquals(90, summary.startBatteryPercent)
        assertEquals(87, summary.endBatteryPercent)
        assertEquals("com.game.alpha", summary.primaryApp)

        val detail = repo.observeSessionDetail(summary.id).first()!!
        assertEquals(9, detail.samples.size)
    }

    @Test
    fun simulatedCrash_recoversAlreadyFlushedBatchesOnNextStartup() = runTest {
        val repo = InMemorySessionRepository()
        val recorderBeforeCrash = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 5,
        )

        recorderBeforeCrash.startRecording(startedAtMillis = 10_000L)
        for (i in 1..12) {
            recorderBeforeCrash.recordSample(
                TelemetrySample(
                    timestampMillis = 10_000L + i * 1_000L,
                    fps = 60,
                    batteryPercent = 80,
                    batteryTempCelsius = 36.5f,
                    foregroundApp = "com.game.crash",
                ),
            )
        }
        advanceUntilIdle()

        // Process dies before stopRecording() is ever called: 10 samples were flushed, 2 lost in RAM.
        assertEquals(1, repo.draftCount())
        assertTrue(repo.observeSessions().first().isEmpty())

        // New process starts a new MonitoringService -> calls recoverUnfinishedSessions().
        val recorderAfterRestart = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 5,
        )
        recorderAfterRestart.recoverUnfinishedSessions().join()

        assertEquals(0, repo.draftCount())
        val recovered = repo.observeSessions().first()
        assertEquals(1, recovered.size)
        assertEquals(10, recovered.single().sampleCount)
        assertEquals("com.game.crash", recovered.single().primaryApp)
        assertEquals(60.0f, recovered.single().avgFps, 0.01f)
    }

    @Test
    fun emptyDraft_isDeletedOnStopAndOnCrashRecovery() = runTest {
        val repo = InMemorySessionRepository()
        val recorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 5,
        )

        // Case 1: Start and immediately stop with 0 samples.
        recorder.startRecording(startedAtMillis = 1_000L)
        recorder.stopRecording()!!.join()
        assertEquals(0, repo.draftCount())
        assertTrue(repo.observeSessions().first().isEmpty())

        // Case 2: Crash before first batch flushes (only 2 samples in RAM, 0 persisted).
        recorder.startRecording(startedAtMillis = 5_000L)
        recorder.recordSample(TelemetrySample(6_000L, 60, 85, 35f, "com.app"))
        recorder.recordSample(TelemetrySample(7_000L, 60, 85, 35f, "com.app"))
        advanceUntilIdle()
        assertEquals(1, repo.draftCount())

        val freshRecorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 5,
        )
        freshRecorder.recoverUnfinishedSessions().join()
        assertEquals(0, repo.draftCount())
        assertTrue(repo.observeSessions().first().isEmpty())
    }

    @Test
    fun recoverUnfinishedSessions_doesNotFinalizeActiveRecordingInSameProcess() = runTest {
        val repo = InMemorySessionRepository()
        val recorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 2,
        )

        recorder.startRecording(startedAtMillis = 1_000L)
        recorder.recordSample(TelemetrySample(1_000L, 60, 90, 35f, "com.active"))
        recorder.recordSample(TelemetrySample(2_000L, 58, 90, 35f, "com.active"))
        advanceUntilIdle()

        // Calling recovery while recording is active must leave the active draft untouched.
        recorder.recoverUnfinishedSessions().join()
        assertEquals(1, repo.draftCount())
        assertTrue(repo.observeSessions().first().isEmpty())

        recorder.recordSample(TelemetrySample(3_000L, 56, 89, 36f, "com.active"))
        recorder.stopRecording()!!.join()

        val sessions = repo.observeSessions().first()
        assertEquals(1, sessions.size)
        assertEquals(3, sessions.single().sampleCount)
    }

    @Test
    fun rapidStopAndRestart_preservesFifoOrderingWithoutCrossContamination() = runTest {
        val finalizeGate = CompletableDeferred<Unit>()
        val repo = InMemorySessionRepository(finalizeGate = finalizeGate)
        val recorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 10,
        )

        // Session A
        recorder.startRecording(startedAtMillis = 1_000L)
        recorder.recordSample(TelemetrySample(1_000L, 30, 80, 35f, "com.session.a"))
        val stopAJob = recorder.stopRecording()!!

        // Immediately start Session B while Session A's finalize is still suspended.
        assertTrue(recorder.startRecording(startedAtMillis = 2_000L))
        recorder.recordSample(TelemetrySample(2_000L, 120, 79, 37f, "com.session.b"))
        val stopBJob = recorder.stopRecording()!!

        assertTrue(recorder.hasPendingFinalization())
        assertNotNull(recorder.currentPendingFinalizationJob())

        // Release finalize gate -> both finalize in strict FIFO order.
        finalizeGate.complete(Unit)
        stopAJob.join()
        stopBJob.join()

        assertFalse(recorder.hasPendingFinalization())
        assertNull(recorder.currentPendingFinalizationJob())

        val sessions = repo.observeSessions().first()
        assertEquals(2, sessions.size)
        val sessionA = sessions.first { it.primaryApp == "com.session.a" }
        val sessionB = sessions.first { it.primaryApp == "com.session.b" }
        assertEquals(1, sessionA.sampleCount)
        assertEquals(30, sessionA.maxFps)
        assertEquals(1, sessionB.sampleCount)
        assertEquals(120, sessionB.maxFps)
    }

    @Test
    fun clearAllSessions_preservesActiveInProgressDraft() = runTest {
        val repo = InMemorySessionRepository()
        val recorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 2,
        )

        // Save one completed session first.
        repo.saveSession(listOf(TelemetrySample(500L, 60, 95, 33f, "com.old")))
        assertEquals(1, repo.observeSessions().first().size)

        // Start a new active recording and flush a batch.
        recorder.startRecording(startedAtMillis = 1_000L)
        recorder.recordSample(TelemetrySample(1_000L, 60, 90, 35f, "com.new"))
        recorder.recordSample(TelemetrySample(2_000L, 60, 90, 35f, "com.new"))
        advanceUntilIdle()

        // User taps "Clear All" in HistoryScreen while recording is still active.
        repo.clearAllSessions()
        assertTrue(repo.observeSessions().first().isEmpty())
        assertEquals(1, repo.draftCount())

        // Continuing and stopping the active recording still persists all its samples.
        recorder.recordSample(TelemetrySample(3_000L, 58, 89, 35.5f, "com.new"))
        recorder.stopRecording()!!.join()

        val remaining = repo.observeSessions().first()
        assertEquals(1, remaining.size)
        assertEquals("com.new", remaining.single().primaryApp)
        assertEquals(3, remaining.single().sampleCount)
    }

    @Test
    fun failedFinalization_clearsActiveSessionExclusionSoRecoverySucceeds() = runTest {
        val repo = InMemorySessionRepository()
        val errors = mutableListOf<String>()
        val recorder = IncrementalSessionRecorder(
            sessionRepository = repo,
            persistenceScope = this,
            batchSize = 2,
            onError = { msg, _ -> errors.add(msg) },
        )

        recorder.startRecording(startedAtMillis = 1_000L)
        recorder.recordSample(TelemetrySample(1_000L, 60, 90, 35f, "com.game.retry"))
        recorder.recordSample(TelemetrySample(2_000L, 58, 90, 35.5f, "com.game.retry"))
        advanceUntilIdle()

        // Simulate transient DB error during finalization.
        repo.failNextFinalize = true
        recorder.stopRecording()!!.join()
        assertEquals(1, errors.size)
        assertEquals(1, repo.draftCount())
        assertTrue(repo.observeSessions().first().isEmpty())

        // Subsequent recovery in the same process must recover the unfinished draft.
        recorder.recoverUnfinishedSessions().join()
        assertEquals(0, repo.draftCount())
        val recovered = repo.observeSessions().first()
        assertEquals(1, recovered.size)
        assertEquals("com.game.retry", recovered.single().primaryApp)
        assertEquals(2, recovered.single().sampleCount)
    }
}

private class InMemorySessionRepository(
    private val finalizeGate: CompletableDeferred<Unit>? = null,
) : SessionRepository {
    var failNextFinalize: Boolean = false
    private data class StoredSession(
        val summary: SessionSummary,
        val samples: List<TelemetrySample>,
        val isInProgress: Boolean,
    )

    private var nextId = 1L
    private val sessions = MutableStateFlow<List<StoredSession>>(emptyList())
    var appendCallCount: Int = 0
        private set

    fun draftCount(): Int = sessions.value.count { it.isInProgress }

    fun persistedSampleCountForAllSessions(): Int = sessions.value.sumOf { it.samples.size }

    override fun observeSessions(): Flow<List<SessionSummary>> =
        sessions.map { list ->
            list.filterNot { it.isInProgress }
                .sortedByDescending { it.summary.startedAtMillis }
                .map { it.summary }
        }

    override fun observeSessionDetail(sessionId: Long): Flow<RecordingSessionDetail?> =
        sessions.map { list ->
            list.firstOrNull { it.summary.id == sessionId }
                ?.let { RecordingSessionDetail(it.summary, it.samples) }
        }

    override suspend fun saveSession(samples: List<TelemetrySample>): Long? {
        val entity = DefaultSessionRepository.buildSessionEntity(samples) ?: return null
        val id = nextId++
        val summary = entityToSummary(id, entity)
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
        appendCallCount++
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
        finalizeGate?.await()
        if (failNextFinalize) {
            failNextFinalize = false
            throw IllegalStateException("Simulated transient finalization failure")
        }
        val existing = sessions.value.firstOrNull { it.summary.id == sessionId } ?: return null
        val allSamples = existing.samples + trailingSamples
        val entity = DefaultSessionRepository.buildSessionEntity(allSamples, sessionId = sessionId)
        if (entity == null) {
            deleteSession(sessionId)
            return null
        }
        val summary = entityToSummary(sessionId, entity)
        sessions.value = sessions.value.map { stored ->
            if (stored.summary.id == sessionId) {
                StoredSession(summary, allSamples.sortedBy { it.timestampMillis }, isInProgress = false)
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

    private fun entityToSummary(
        id: Long,
        entity: com.stride.monitor.data.local.RecordingSessionEntity,
    ): SessionSummary = SessionSummary(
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
}
