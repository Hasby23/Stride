package com.example.devicemonitorv2.data.source

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.InputStream

internal data class ProcessOutput(val stdout: String, val stderr: String)

/**
 * Reads [stdout] and [stderr] concurrently so a process filling one pipe buffer can never
 * deadlock while the other stream is being read.
 *
 * Stream reads are blocking and ignore coroutine cancellation, so on cancellation (or a read
 * failure) [abort] is invoked *before* waiting for the readers. It should stop the process
 * (e.g. `process.destroy()`) so both streams reach EOF and the readers finish.
 */
internal suspend fun drainProcessStreams(
    stdout: InputStream,
    stderr: InputStream,
    abort: () -> Unit,
): ProcessOutput = coroutineScope {
    // ATOMIC: readers always start, so each stream is always consumed and closed.
    val errDeferred = async(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
        stderr.bufferedReader().use { it.readText() }
    }
    val outDeferred = async(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
        stdout.bufferedReader().use { it.readText() }
    }
    try {
        ProcessOutput(stdout = outDeferred.await(), stderr = errDeferred.await())
    } catch (t: Throwable) {
        runCatching(abort)
        throw t
    }
}
