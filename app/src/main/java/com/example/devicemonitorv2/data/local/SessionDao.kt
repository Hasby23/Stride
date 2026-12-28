package com.example.devicemonitorv2.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Query("SELECT * FROM recording_sessions WHERE isInProgress = 0 ORDER BY startedAtMillis DESC")
    fun observeAllSessions(): Flow<List<RecordingSessionEntity>>

    @Transaction
    @Query("SELECT * FROM recording_sessions WHERE id = :sessionId")
    fun observeSessionDetail(sessionId: Long): Flow<SessionWithSamplesEntity?>

    @Query("SELECT * FROM recording_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): RecordingSessionEntity?

    @Query("SELECT * FROM telemetry_samples WHERE sessionId = :sessionId ORDER BY timestampMillis ASC")
    suspend fun getSamplesForSession(sessionId: Long): List<TelemetrySampleEntity>

    @Query("SELECT id FROM recording_sessions WHERE isInProgress = 1")
    suspend fun getInProgressSessionIds(): List<Long>

    @Insert
    suspend fun insertSession(session: RecordingSessionEntity): Long

    @Update
    suspend fun updateSession(session: RecordingSessionEntity)

    @Insert
    suspend fun insertSamples(samples: List<TelemetrySampleEntity>)

    @Transaction
    suspend fun insertSessionWithSamples(
        session: RecordingSessionEntity,
        samples: List<TelemetrySampleEntity>,
    ): Long {
        val sessionId = insertSession(session)
        val linkedSamples = samples.map { it.copy(sessionId = sessionId) }
        insertSamples(linkedSamples)
        return sessionId
    }

    @Transaction
    suspend fun appendSamplesToSession(
        sessionId: Long,
        samples: List<TelemetrySampleEntity>,
    ): Boolean {
        if (samples.isEmpty()) return true
        if (getSessionById(sessionId) == null) return false
        insertSamples(samples.map { it.copy(sessionId = sessionId) })
        return true
    }

    @Transaction
    suspend fun appendSamplesAndFinalizeSession(
        sessionId: Long,
        trailingSamples: List<TelemetrySampleEntity>,
    ): Long? {
        if (getSessionById(sessionId) == null) return null
        if (trailingSamples.isNotEmpty()) {
            insertSamples(trailingSamples.map { it.copy(sessionId = sessionId) })
        }
        val persistedSamples = getSamplesForSession(sessionId)
        val summary = buildSessionSummaryEntity(
            samples = persistedSamples.map { it.toDomain() },
            sessionId = sessionId,
        )
        if (summary == null) {
            deleteSessionById(sessionId)
            return null
        }
        updateSession(summary)
        return sessionId
    }

    @Transaction
    suspend fun recoverInProgressSessions(excludeSessionId: Long? = null): Int {
        val draftIds = getInProgressSessionIds().filter { it != excludeSessionId }
        var recoveredCount = 0
        for (draftId in draftIds) {
            if (appendSamplesAndFinalizeSession(draftId, emptyList()) != null) {
                recoveredCount++
            }
        }
        return recoveredCount
    }

    @Query("DELETE FROM recording_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: Long)

    @Query("DELETE FROM recording_sessions WHERE isInProgress = 0")
    suspend fun clearAllSessions()
}
