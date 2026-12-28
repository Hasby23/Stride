package com.example.devicemonitorv2.data.source

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serializes access to mutable sampling state that is touched by blocking, non-cancellable work
 * (e.g. Binder `transact()` calls).
 *
 * - At most one [runExclusive] block runs at a time. A call made while a previous block is still
 *   running (for example one whose caller timed out but which is stuck in a blocking IPC) returns
 *   `null` immediately instead of running concurrently with it.
 * - The block runs in an internal scope so callers that are cancelled (e.g. by `withTimeoutOrNull`)
 *   return promptly. The abandoned block is cancelled and keeps exclusive access until it
 *   finishes its blocking call and stops.
 * - [requestReset] can be called from any thread. The reset is applied ([onReset]) under the
 *   lock right before the next block runs, so it never races with an in-flight block.
 */
internal class SerializedWorkRunner(
    private val onReset: () -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val resetRequested = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** True while a block (possibly abandoned by its caller) still holds exclusive access. */
    val isBusy: Boolean
        get() = mutex.isLocked

    fun requestReset() {
        resetRequested.set(true)
    }

    suspend fun <T : Any> runExclusive(block: suspend () -> T?): T? {
        currentCoroutineContext().ensureActive()
        if (!mutex.tryLock()) return null

        // ATOMIC: the block always starts, even if cancelled right away, so the finally
        // below always releases the lock. ensureActive() avoids starting blocking work if
        // work was cancelled before it began executing.
        val work = scope.async(start = CoroutineStart.ATOMIC) {
            try {
                ensureActive()
                if (resetRequested.getAndSet(false)) onReset()
                block()
            } finally {
                mutex.unlock()
            }
        }

        return try {
            work.await()
        } catch (e: CancellationException) {
            work.cancel()
            // Rethrow only if the caller itself was cancelled; if just the work was
            // cancelled, report "no reading" without cancelling the caller.
            currentCoroutineContext().ensureActive()
            null
        }
    }
}
