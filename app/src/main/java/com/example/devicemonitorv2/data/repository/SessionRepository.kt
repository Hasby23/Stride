package com.example.devicemonitorv2.data.repository

import com.example.devicemonitorv2.data.local.RecordingSessionEntity
import com.example.devicemonitorv2.data.local.SessionDao
import com.example.devicemonitorv2.data.local.buildSessionSummaryEntity
import com.example.devicemonitorv2.data.local.toDomain
import com.example.devicemonitorv2.data.local.toEntity
import com.example.devicemonitorv2.domain.model.RecordingSessionDetail
import com.example.devicemonitorv2.domain.model.SessionSummary
import com.example.devicemonitorv2.domain.model.TelemetrySample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface SessionRepository {
    fun observeSessions(): Flow<List<SessionSummary>>
    fun observeSessionDetail(sessionId: Long): Flow<RecordingSessionDetail?>
    suspend fun saveSession(samples: List<TelemetrySample>): Long?
    suspend fun startDraftSession(startedAtMillis: Long): Long
    suspend fun appendSamples(sessionId: Long, samples: List<TelemetrySample>)
    suspend fun finalizeSession(
        sessionId: Long,
        trailingSamples: List<TelemetrySample> = emptyList(),
    ): Long?
    suspend fun recoverUnfinishedSessions(excludeSessionId: Long? = null): Int
    suspend fun deleteSession(sessionId: Long)
    suspend fun clearAllSessions()
}

class DefaultSessionRepository(
    private val sessionDao: SessionDao,
) : SessionRepository {

    override fun observeSessions(): Flow<List<SessionSummary>> =
        sessionDao.observeAllSessions().map { entities ->
            entities.map { it.toDomain() }
        }

    override fun observeSessionDetail(sessionId: Long): Flow<RecordingSessionDetail?> =
        sessionDao.observeSessionDetail(sessionId).map { entity ->
            entity?.toDomain()
        }

    override suspend fun saveSession(samples: List<TelemetrySample>): Long? {
        val summaryEntity = buildSessionEntity(samples) ?: return null
        val sampleEntities = samples.map { it.toEntity() }
        return sessionDao.insertSessionWithSamples(summaryEntity, sampleEntities)
    }

    override suspend fun startDraftSession(startedAtMillis: Long): Long {
        val draft = RecordingSessionEntity(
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
            isInProgress = true,
        )
        return sessionDao.insertSession(draft)
    }

    override suspend fun appendSamples(sessionId: Long, samples: List<TelemetrySample>) {
        if (samples.isEmpty()) return
        sessionDao.appendSamplesToSession(
            sessionId = sessionId,
            samples = samples.map { it.toEntity(sessionId = sessionId) },
        )
    }

    override suspend fun finalizeSession(
        sessionId: Long,
        trailingSamples: List<TelemetrySample>,
    ): Long? {
        return sessionDao.appendSamplesAndFinalizeSession(
            sessionId = sessionId,
            trailingSamples = trailingSamples.map { it.toEntity(sessionId = sessionId) },
        )
    }

    override suspend fun recoverUnfinishedSessions(excludeSessionId: Long?): Int {
        return sessionDao.recoverInProgressSessions(excludeSessionId = excludeSessionId)
    }

    override suspend fun deleteSession(sessionId: Long) {
        sessionDao.deleteSessionById(sessionId)
    }

    override suspend fun clearAllSessions() {
        sessionDao.clearAllSessions()
    }

    companion object {
        fun buildSessionEntity(
            samples: List<TelemetrySample>,
            sessionId: Long = 0L,
        ): RecordingSessionEntity? = buildSessionSummaryEntity(samples = samples, sessionId = sessionId)
    }
}
