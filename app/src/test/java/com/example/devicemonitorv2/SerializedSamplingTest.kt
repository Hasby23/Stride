package com.example.devicemonitorv2

import com.example.devicemonitorv2.data.source.SerializedWorkRunner
import com.example.devicemonitorv2.data.source.drainProcessStreams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class SerializedSamplingTest {

    /** Mirrors ShizukuSurfaceComposerDataSource: a plain map mutated by sampling and reset. */
    private class FakeSampler {
        val trackers = mutableMapOf<String, Int>()
        val resets = AtomicInteger(0)
        val runner = SerializedWorkRunner(onReset = {
            resets.incrementAndGet()
            trackers.clear()
        })

        fun mutate(tick: Int) {
            trackers.keys.retainAll { it.hashCode() % 3 != 0 }
            for (i in 0 until 50) trackers["layer-$tick-$i"] = i
            for ((_, v) in trackers) check(v >= 0)
        }
    }

    @Test
    fun concurrentSampleAndReset_neverThrowsConcurrentModification() = runBlocking {
        val sampler = FakeSampler()
        val failure = AtomicReference<Throwable?>(null)
        val stop = AtomicBoolean(false)

        // Reset requested from "Main" (another thread) in a tight loop.
        val resetter = thread {
            while (!stop.get()) sampler.runner.requestReset()
        }

        val samplers = (0 until 8).map { worker ->
            async(Dispatchers.Default) {
                repeat(500) { tick ->
                    try {
                        sampler.runner.runExclusive {
                            sampler.mutate(worker * 1000 + tick)
                            yield()
                            sampler.mutate(worker * 1000 + tick + 1)
                            tick
                        }
                    } catch (t: Throwable) {
                        if (t !is CancellationException) failure.compareAndSet(null, t)
                    }
                }
            }
        }
        samplers.awaitAll()
        stop.set(true)
        resetter.join()

        assertNull("Unexpected failure: ${failure.get()}", failure.get())
        assertTrue("Reset should have been applied", sampler.resets.get() > 0)
    }

    @Test
    fun timeoutDuringBlockingCall_returnsPromptly_skipsOverlap_andResetsCleanlyAfterwards() =
        runBlocking {
            val sampler = FakeSampler()
            val blockingCallEntered = CountDownLatch(1)
            val releaseBlockingCall = CountDownLatch(1)
            val lateWriteHappened = AtomicBoolean(false)

            // 1. Sample stuck in a non-cancellable blocking call (like Binder transact()).
            val startNs = System.nanoTime()
            val timedOut = withTimeoutOrNull(200) {
                sampler.runner.runExclusive {
                    sampler.trackers["stale"] = 1
                    blockingCallEntered.countDown()
                    releaseBlockingCall.await(10, TimeUnit.SECONDS) // ignores cancellation
                    sampler.trackers["late-write"] = 2 // still mutates state after the timeout
                    lateWriteHappened.set(true)
                    "late"
                }
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
            assertNull(timedOut)
            assertTrue("Timeout must not wait for the blocking call (took $elapsedMs ms)", elapsedMs < 2_000)
            assertTrue(blockingCallEntered.await(1, TimeUnit.SECONDS))

            // 2. Overlapping tick and reset while the abandoned call is still blocked.
            assertTrue(sampler.runner.isBusy)
            var overlapRan = false
            assertNull(sampler.runner.runExclusive { overlapRan = true; "overlap" })
            assertFalse("Overlapping sample must be skipped, not run concurrently", overlapRan)
            sampler.runner.requestReset()
            assertEquals("Reset must be deferred while busy", 0, sampler.resets.get())

            // 3. Blocking call returns; abandoned block finishes and releases the lock.
            releaseBlockingCall.countDown()
            withTimeout(5_000) { while (sampler.runner.isBusy) delay(10) }
            assertTrue(lateWriteHappened.get())

            // 4. Next sample applies the reset first: stale state from the timed-out call is gone.
            val seen = sampler.runner.runExclusive { sampler.trackers.keys.toSet() }
            assertEquals(1, sampler.resets.get())
            assertEquals(emptySet<String>(), seen)
        }

    @Test
    fun callerCancelledWhileBlockSuspended_stillReleasesLock() = runBlocking {
        val runner = SerializedWorkRunner(onReset = {})
        val job = launch(Dispatchers.Default) {
            runner.runExclusive { delay(10_000); "never" }
        }
        delay(50)
        job.cancel()
        job.join()
        withTimeout(2_000) { while (runner.isBusy) delay(10) }
        assertEquals("ok", runner.runExclusive { "ok" })
    }

    @Test
    fun alreadyCancelledCaller_skipsBlockAndLeavesRunnerUnlocked() = runBlocking {
        val resets = AtomicInteger(0)
        val blockInvocations = AtomicInteger(0)
        val runner = SerializedWorkRunner(onReset = { resets.incrementAndGet() })
        runner.requestReset()

        val cancelledJob = launch {
            cancel()
            runner.runExclusive {
                blockInvocations.incrementAndGet()
                "should-not-run"
            }
        }
        cancelledJob.join()

        assertFalse(runner.isBusy)
        assertEquals(0, blockInvocations.get())
        assertEquals(0, resets.get())

        // Subsequent active call still applies the pending reset cleanly.
        assertEquals("ok", runner.runExclusive { "ok" })
        assertEquals(1, resets.get())
    }

    @Test
    fun drainProcessStreams_largeStderrBeforeStdoutCloses_doesNotDeadlock() = runBlocking {
        val stdout = PipedInputStream(1024)
        val stderr = PipedInputStream(1024)
        val stdoutWriter = PipedOutputStream(stdout)
        val stderrWriter = PipedOutputStream(stderr)
        val bigError = "e".repeat(256 * 1024)

        // Child writes lots of stderr first (blocks when the pipe is full), then stdout.
        val child = thread {
            stderrWriter.write(bigError.toByteArray())
            stderrWriter.close()
            stdoutWriter.write("hello".toByteArray())
            stdoutWriter.close()
        }

        val result = withTimeout(5_000) {
            drainProcessStreams(stdout, stderr, abort = {})
        }
        child.join()
        assertEquals("hello", result.stdout)
        assertEquals(bigError.length, result.stderr.length)
    }

    @Test
    fun drainProcessStreams_onCancellation_abortsProcessAndReturnsPromptly() = runBlocking {
        val stdout = PipedInputStream()
        val stderr = PipedInputStream()
        val stdoutWriter = PipedOutputStream(stdout)
        val stderrWriter = PipedOutputStream(stderr)
        val aborted = AtomicBoolean(false)

        val startNs = System.nanoTime()
        val result = withTimeoutOrNull(200) {
            // Process that never exits on its own; abort == destroy() closes its pipes.
            drainProcessStreams(stdout, stderr, abort = {
                aborted.set(true)
                stdoutWriter.close()
                stderrWriter.close()
            })
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)

        assertNull(result)
        assertTrue(aborted.get())
        assertTrue("Cancellation must not hang on blocking reads (took $elapsedMs ms)", elapsedMs < 2_000)
    }
}
