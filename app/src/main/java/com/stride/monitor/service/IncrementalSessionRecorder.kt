package com.stride.monitor.service

import com.stride.monitor.data.repository.SessionRepository
import com.stride.monitor.domain.model.TelemetrySample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates crash-resilient incremental persistence for recorded telemetry sessions.
 *
 * All database writes are strictly serialized in FIFO order on [persistenceScope] so that
 * startup recovery, draft creation, periodic batch flushes, and finalization cannot race
 * even across rapid stop/start transitions or service restarts within the same process.
 */
class IncrementalSessionRecorder(
    private val sessionRepository: SessionRepository,
    private val persistenceScope: CoroutineScope,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val onError: (String, Throwable) -> Unit = { _, _ -> },
) {
    init {
        require(batchSize > 0) { "batchSize must be positive" }
    }

    private class ActiveRecording(
        val startedAtMillis: Long,
    ) {
        val pendingSamples = mutableListOf<TelemetrySample>()

        // Accessed exclusively inside serialized persistence tasks.
        var persistedSessionId: Long? = null
    }

    private class QueueNode(
        var previous: Job?,
    )

    private val stateLock = Any()
    private var activeRecording: ActiveRecording? = null
    private var inFlightFinalizations = 0
    private var lastPersistenceJob: Job? = null
    private var lastFinalizationJob: Job? = null

    // Accessed exclusively inside serialized persistence tasks.
    private var activePersistedSessionId: Long? = null

    fun isRecording(): Boolean = synchronized(stateLock) { activeRecording != null }

    fun hasPendingFinalization(): Boolean = synchronized(stateLock) { inFlightFinalizations > 0 }

    fun currentPendingFinalizationJob(): Job? = synchronized(stateLock) {
        lastFinalizationJob?.takeIf { it.isActive }
    }

    fun recoverUnfinishedSessions(): Job {
        return enqueuePersistence("Failed to recover unfinished recording sessions") {
            sessionRepository.recoverUnfinishedSessions(excludeSessionId = activePersistedSessionId)
        }
    }

    fun startRecording(startedAtMillis: Long): Boolean {
        val recording = synchronized(stateLock) {
            if (activeRecording != null) return false
            ActiveRecording(startedAtMillis).also { activeRecording = it }
        }

        enqueuePersistence("Failed to create draft recording session") {
            val sessionId = sessionRepository.startDraftSession(recording.startedAtMillis)
            recording.persistedSessionId = sessionId
            activePersistedSessionId = sessionId
        }
        return true
    }

    fun recordSample(sample: TelemetrySample): Job? {
        val (recording, batchToFlush) = synchronized(stateLock) {
            val current = activeRecording ?: return null
            current.pendingSamples.add(sample)
            if (current.pendingSamples.size < batchSize) {
                return null
            }
            val batch = current.pendingSamples.toList()
            current.pendingSamples.clear()
            current to batch
        }

        return enqueuePersistence("Failed to flush telemetry sample batch") {
            val sessionId = recording.persistedSessionId
                ?: sessionRepository.startDraftSession(recording.startedAtMillis).also {
                    recording.persistedSessionId = it
                    activePersistedSessionId = it
                }
            sessionRepository.appendSamples(sessionId, batchToFlush)
        }
    }

    fun stopRecording(): Job? {
        val (recording, trailingSamples) = synchronized(stateLock) {
            val current = activeRecording ?: return null
            activeRecording = null
            val trailing = current.pendingSamples.toList()
            current.pendingSamples.clear()
            inFlightFinalizations++
            current to trailing
        }

        return enqueuePersistence(
            errorMessage = "Failed to finalize recording session",
            isFinalization = true,
        ) {
            val sessionId = recording.persistedSessionId
            if (sessionId != null) {
                try {
                    sessionRepository.finalizeSession(sessionId, trailingSamples)
                } finally {
                    if (activePersistedSessionId == sessionId) {
                        activePersistedSessionId = null
                    }
                }
            } else if (trailingSamples.isNotEmpty()) {
                sessionRepository.saveSession(trailingSamples)
            }
        }
    }

    private fun enqueuePersistence(
        errorMessage: String,
        isFinalization: Boolean = false,
        block: suspend () -> Unit,
    ): Job {
        var finalizationAccounted = false
        fun markFinalizationDone() {
            if (!isFinalization) return
            synchronized(stateLock) {
                if (!finalizationAccounted) {
                    finalizationAccounted = true
                    inFlightFinalizations = (inFlightFinalizations - 1).coerceAtLeast(0)
                }
            }
        }

        lateinit var job: Job
        synchronized(stateLock) {
            val node = QueueNode(previous = lastPersistenceJob)
            job = persistenceScope.launch {
                try {
                    val previous = node.previous
                    node.previous = null
                    previous?.join()
                    try {
                        block()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        onError(errorMessage, t)
                    }
                } finally {
                    markFinalizationDone()
                }
            }
            lastPersistenceJob = job
            if (isFinalization) {
                lastFinalizationJob = job
            }
        }
        job.invokeOnCompletion {
            markFinalizationDone()
            synchronized(stateLock) {
                if (lastPersistenceJob === job) {
                    lastPersistenceJob = null
                }
                if (lastFinalizationJob === job) {
                    lastFinalizationJob = null
                }
            }
        }
        return job
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 10
    }
}
