package com.stride.monitor.data.source

import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.stride.monitor.domain.model.FpsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import kotlin.math.roundToInt

data class SurfaceComposerReading(
    val fps: Int,
    val foregroundApp: String?,
    val source: FpsSource,
    val frameTimeMs: Float? = null,
    val onePercentLowFps: Int? = null,
    val displayRefreshRateHz: Float? = null,
    val detectedFocusedApp: String? = foregroundApp,
    val isTargetOnScreen: Boolean = true,
)

interface SurfaceComposerDataSource {
    suspend fun sampleTelemetry(pinnedPackage: String? = null): SurfaceComposerReading?
    fun reset()
}

/**
 * Reads system-wide frame rate and foreground package directly from Android's native
 * `ISurfaceComposer` ("SurfaceFlinger") and `IWindowManager` ("window") binders via
 * [ShizukuBinderWrapper], avoiding shell process forks whenever permitted.
 *
 * Strategy order:
 * 1. Direct `android.ui.ISurfaceComposer` page-flip counter (`transact(1013)`) when available
 *    (root Shizuku / devices permitting the transaction).
 * 2. Direct `IBinder.DUMP_TRANSACTION` nanosecond presentation timestamps via
 *    `SurfaceFlinger --list` + `SurfaceFlinger --latency <layer>` and `window displays`,
 *    avoiding `TimeStats`'s integer-millisecond truncation bias.
 * 3. Direct `IBinder.DUMP_TRANSACTION` on `SurfaceFlinger --timestats` when no focused buffer
 *    layer is available for `--latency` (e.g. lock screen or system transitions).
 * 4. Fallback to batched `Shizuku.newProcess` shell command if Binder/SELinux restricts direct
 *    pipe transfer on the device.
 *
 * Thread-safety: all mutable state below is only touched by a single serialized sampling block
 * run through [workRunner] (on [Dispatchers.IO]). [reset] can be called from any thread; it only
 * requests a reset, which is applied under the lock before the next sample. Binder `transact()`
 * calls block and ignore cancellation, so a timed-out sample may still be running when the
 * caller moves on; overlapping calls return `null` until it finishes instead of racing it.
 */
class ShizukuSurfaceComposerDataSource(
    private val shizukuDataSource: ShizukuDataSource,
) : SurfaceComposerDataSource {

    private var cachedSurfaceFlinger: IBinder? = null
    private var cachedWindowManager: IBinder? = null

    private var pageFlipSupported: Boolean? = null
    private var lastPageFlipCount: Int? = null
    private var lastPageFlipElapsedMs: Long = 0L

    private var binderDumpRetryAfterElapsedMs: Long = 0L
    private val layerLatencyTrackers = mutableMapOf<String, LayerLatencyState>()
    private val nonBufferLayerMissCounts = mutableMapOf<String, Int>()
    private var timestatsPrimed: Boolean = false
    private var lastTimestatsResetElapsedMs: Long = 0L

    private val workRunner = SerializedWorkRunner(onReset = ::clearStateLocked)

    override fun reset() {
        workRunner.requestReset()
    }

    private fun clearStateLocked() {
        cachedSurfaceFlinger = null
        cachedWindowManager = null
        pageFlipSupported = null
        lastPageFlipCount = null
        lastPageFlipElapsedMs = 0L
        binderDumpRetryAfterElapsedMs = 0L
        layerLatencyTrackers.clear()
        nonBufferLayerMissCounts.clear()
        timestatsPrimed = false
        lastTimestatsResetElapsedMs = 0L
    }

    private fun isBinderDumpAllowed(): Boolean {
        val retryAfter = binderDumpRetryAfterElapsedMs
        return retryAfter == 0L || SystemClock.elapsedRealtime() >= retryAfter
    }

    private fun markBinderDumpFailure() {
        binderDumpRetryAfterElapsedMs = SystemClock.elapsedRealtime() + BINDER_DUMP_RETRY_COOLDOWN_MS
        cachedSurfaceFlinger = null
        cachedWindowManager = null
        layerLatencyTrackers.clear()
        nonBufferLayerMissCounts.clear()
        timestatsPrimed = false
        lastTimestatsResetElapsedMs = 0L
    }

    override suspend fun sampleTelemetry(pinnedPackage: String?): SurfaceComposerReading? {
        val normalizedTarget = pinnedPackage?.trim()?.takeIf { it.isNotEmpty() }
        return workRunner.runExclusive { sampleTelemetryLocked(normalizedTarget) }
    }

    private suspend fun sampleTelemetryLocked(pinnedPackage: String?): SurfaceComposerReading? {
        val sfBinder = getWrappedService(SERVICE_SURFACE_FLINGER)
        val wmBinder = getWrappedService(SERVICE_WINDOW)

        if (sfBinder != null && wmBinder != null) {
            // Global page-flip counts every layer on screen (including floating windows and
            // notification shade), so bypass it whenever a specific target package is pinned.
            if (pinnedPackage == null && pageFlipSupported != false) {
                val pageFlipReading = trySampleViaPageFlip(sfBinder, wmBinder)
                if (pageFlipReading != null) {
                    return pageFlipReading
                }
            } else {
                // Reset baseline while bypassed so unpinning later doesn't average across the pinned interval.
                lastPageFlipCount = null
                lastPageFlipElapsedMs = 0L
            }

            if (isBinderDumpAllowed()) {
                val binderDumpReading = trySampleViaBinderDump(sfBinder, wmBinder, pinnedPackage)
                if (binderDumpReading != null) {
                    return binderDumpReading
                }
            }
        }

        return sampleViaShellFallback(pinnedPackage)
    }

    private fun getWrappedService(serviceName: String): IBinder? {
        val existing = when (serviceName) {
            SERVICE_SURFACE_FLINGER -> cachedSurfaceFlinger
            SERVICE_WINDOW -> cachedWindowManager
            else -> null
        }
        if (existing != null && existing.isBinderAlive) {
            return existing
        }

        val raw = runCatching { SystemServiceHelper.getSystemService(serviceName) }
            .onFailure { Log.w(TAG, "Failed to look up service '$serviceName'", it) }
            .getOrNull()
            ?: return null

        val wrapped = ShizukuBinderWrapper(raw)
        when (serviceName) {
            SERVICE_SURFACE_FLINGER -> cachedSurfaceFlinger = wrapped
            SERVICE_WINDOW -> cachedWindowManager = wrapped
        }
        return wrapped
    }

    private suspend fun trySampleViaPageFlip(
        sfBinder: IBinder,
        wmBinder: IBinder,
    ): SurfaceComposerReading? {
        currentCoroutineContext().ensureActive()
        // On Android 14+, ISurfaceComposer transaction 1013 requires root UID (0) or
        // ACCESS_SURFACE_FLINGER. Probe once; if denied, disable for the session.
        val count = transactPageFlipCount(sfBinder)
        if (count == null) {
            pageFlipSupported = false
            lastPageFlipCount = null
            lastPageFlipElapsedMs = 0L
            return null
        }

        pageFlipSupported = true
        val nowMs = SystemClock.elapsedRealtime()
        val prevCount = lastPageFlipCount
        val prevElapsedMs = lastPageFlipElapsedMs
        lastPageFlipCount = count
        lastPageFlipElapsedMs = nowMs

        val fps = if (prevCount != null && prevElapsedMs > 0L) {
            val elapsedMs = (nowMs - prevElapsedMs).coerceAtLeast(100L)
            val deltaFrames = (count - prevCount).coerceAtLeast(0)
            ((deltaFrames * 1_000.0) / elapsedMs).roundToInt()
        } else {
            0
        }

        val focusedApp = readFocusedPackageViaBinderOrShell(wmBinder)
        return SurfaceComposerReading(
            fps = fps,
            foregroundApp = focusedApp,
            source = FpsSource.ISURFACE_COMPOSER,
            frameTimeMs = if (fps > 0) 1_000f / fps else null,
        )
    }

    private fun transactPageFlipCount(sfBinder: IBinder): Int? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SURFACE_COMPOSER_DESCRIPTOR)
            val ok = sfBinder.transact(TRANSACTION_GET_PAGE_FLIP_COUNT, data, reply, 0)
            if (!ok || reply.dataSize() < Int.SIZE_BYTES) {
                null
            } else {
                val value = reply.readInt()
                if (value >= 0) value else null
            }
        } catch (e: Throwable) {
            Log.d(TAG, "ISurfaceComposer page-flip transact unavailable: ${e.message}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private suspend fun trySampleViaBinderDump(
        sfBinder: IBinder,
        wmBinder: IBinder,
        pinnedPackage: String?,
    ): SurfaceComposerReading? {
        return try {
            val windowDump = dumpBinder(wmBinder, WINDOW_DISPLAYS_ARGS)
            if (windowDump.isNullOrBlank()) {
                Log.w(TAG, "Direct window Binder dump returned empty; falling back to shell")
                markBinderDumpFailure()
                return null
            }

            val focusedPackage = SurfaceFlingerParser.parseFocusedPackage(windowDump)
            val targetPackage = pinnedPackage ?: focusedPackage
            val latencyResult = trySampleViaLatencyDump(
                sfBinder = sfBinder,
                targetPackage = targetPackage,
                detectedFocusedApp = focusedPackage,
                isPinnedTarget = pinnedPackage != null,
            )
            if (latencyResult != null) {
                binderDumpRetryAfterElapsedMs = 0L
                if (timestatsPrimed) {
                    try {
                        dumpBinder(sfBinder, SF_DISABLE_ARGS)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort cleanup of global TimeStats when returning to --latency.
                    }
                    timestatsPrimed = false
                    lastTimestatsResetElapsedMs = 0L
                }
                return latencyResult
            }

            trySampleViaTimestatsDump(
                sfBinder = sfBinder,
                targetPackage = targetPackage,
                detectedFocusedApp = focusedPackage,
                isPinnedTarget = pinnedPackage != null,
            )
        } catch (e: CancellationException) {
            // A timeout/cancellation is not a Binder dump failure; don't disable the path.
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "Direct Binder dump failed; falling back to shell", e)
            markBinderDumpFailure()
            null
        }
    }

    private suspend fun trySampleViaLatencyDump(
        sfBinder: IBinder,
        targetPackage: String?,
        detectedFocusedApp: String?,
        isPinnedTarget: Boolean,
    ): SurfaceComposerReading? {
        if (targetPackage.isNullOrBlank()) return null

        val listDump = dumpBinder(sfBinder, SF_LIST_ARGS)
        if (listDump.isNullOrBlank()) return null

        val allNodes = SurfaceFlingerParser.parseLayerNodes(listDump)
        val candidates = SurfaceFlingerParser.selectCandidateLayersFromNodes(
            allNodes = allNodes,
            targetPackage = targetPackage,
            maxCandidates = MAX_LATENCY_CANDIDATE_LAYERS,
        )
        if (candidates.isEmpty()) {
            layerLatencyTrackers.clear()
            nonBufferLayerMissCounts.clear()
            if (isPinnedTarget) {
                val isFocused = detectedFocusedApp.equals(targetPackage, ignoreCase = true)
                return SurfaceComposerReading(
                    fps = 0,
                    foregroundApp = targetPackage,
                    source = FpsSource.ISURFACE_COMPOSER,
                    detectedFocusedApp = detectedFocusedApp,
                    isTargetOnScreen = isFocused,
                )
            }
            return null
        }

        val candidateSet = candidates.toSet()
        val previousTrackerKeys = layerLatencyTrackers.keys.toSet()
        layerLatencyTrackers.keys.retainAll(candidateSet)
        nonBufferLayerMissCounts.keys.retainAll(candidateSet)

        val polledLayers = HashSet<String>(candidates.size)
        var bestPrimaryResult: LatencyFpsResult? = null
        var bestFallbackResult: LatencyFpsResult? = null
        var hasNewPrimaryContentLayer = false
        var hasBufferLayer = false

        for (layerName in candidates) {
            val isPrimary = SurfaceFlingerParser.isPrimaryContentLayer(layerName)
            // Primary layers ([BBQ] / BLAST SurfaceView) are sorted ahead of UI/container layers.
            // Once an active primary layer wins, fallback layers cannot override it—skip their IPCs.
            if (!isPrimary && shouldShortCircuitFallbackLayers(bestPrimaryResult, hasNewPrimaryContentLayer)) {
                break
            }
            if (isNonBufferContainerCandidate(layerName) &&
                (nonBufferLayerMissCounts[layerName] ?: 0) >= NON_BUFFER_MISS_THRESHOLD
            ) {
                continue
            }

            val latencyDump = dumpBinder(sfBinder, arrayOf(SF_LATENCY_FLAG, layerName)) ?: continue
            val nowMonoNs = System.nanoTime()
            val nowBootNs = SystemClock.elapsedRealtimeNanos()
            val parsed = SurfaceFlingerParser.parseLatencyDump(latencyDump)
            val result = if (parsed != null) {
                SurfaceFlingerParser.computeLatencyFps(
                    data = parsed,
                    previousState = layerLatencyTrackers[layerName],
                    nowPollMonoNs = nowMonoNs,
                    nowClockCandidatesNs = listOf(nowMonoNs, nowBootNs),
                )
            } else {
                null
            }
            if (result == null) {
                if (isNonBufferContainerCandidate(layerName)) {
                    nonBufferLayerMissCounts[layerName] =
                        ((nonBufferLayerMissCounts[layerName] ?: 0) + 1).coerceAtMost(NON_BUFFER_MISS_THRESHOLD)
                }
                continue
            }

            nonBufferLayerMissCounts.remove(layerName)
            polledLayers.add(layerName)
            layerLatencyTrackers[layerName] = result.nextState
            hasBufferLayer = true

            if (isPrimary) {
                if (layerName !in previousTrackerKeys) {
                    hasNewPrimaryContentLayer = true
                }
                val currentBest = bestPrimaryResult
                if (currentBest == null || result.fps > currentBest.fps) {
                    bestPrimaryResult = result
                }
            } else {
                val currentBest = bestFallbackResult
                if (currentBest == null || result.fps > currentBest.fps) {
                    bestFallbackResult = result
                }
            }
        }

        layerLatencyTrackers.keys.retainAll(polledLayers)

        if (!hasBufferLayer) {
            if (isPinnedTarget) {
                layerLatencyTrackers.clear()
                val isFocused = detectedFocusedApp.equals(targetPackage, ignoreCase = true)
                return SurfaceComposerReading(
                    fps = 0,
                    foregroundApp = targetPackage,
                    source = FpsSource.ISURFACE_COMPOSER,
                    detectedFocusedApp = detectedFocusedApp,
                    isTargetOnScreen = isFocused,
                )
            }
            return null
        }

        // Prefer active primary content layers ([BBQ] / BLAST SurfaceView) over window UI layers
        // (VRI-...) so 120 Hz OS resume/transition animations never override a 60 FPS game. Also
        // suppress a 1-tick VRI resume burst on the exact tick a game's SurfaceView is recreating.
        val winning = when {
            bestPrimaryResult != null && bestPrimaryResult.fps > 0.0 -> bestPrimaryResult
            hasNewPrimaryContentLayer && bestPrimaryResult != null -> bestPrimaryResult
            bestFallbackResult != null -> bestFallbackResult
            else -> bestPrimaryResult
        }
        val winningFps = winning?.fps ?: 0.0
        val isOnScreen = resolveTargetOnScreen(
            isPinnedTarget = isPinnedTarget,
            targetPackage = targetPackage,
            detectedFocusedApp = detectedFocusedApp,
            fps = winningFps,
            hasNewPrimaryContentLayer = hasNewPrimaryContentLayer,
        )
        return SurfaceComposerReading(
            fps = winningFps.roundToInt(),
            foregroundApp = targetPackage,
            source = FpsSource.ISURFACE_COMPOSER,
            frameTimeMs = winning?.avgFrameTimeMs,
            onePercentLowFps = winning?.onePercentLowFps,
            displayRefreshRateHz = winning?.refreshRateHz,
            detectedFocusedApp = detectedFocusedApp,
            isTargetOnScreen = isOnScreen,
        )
    }

    private suspend fun trySampleViaTimestatsDump(
        sfBinder: IBinder,
        targetPackage: String?,
        detectedFocusedApp: String?,
        isPinnedTarget: Boolean,
    ): SurfaceComposerReading? {
        if (!timestatsPrimed) {
            dumpBinder(sfBinder, SF_DISABLE_ARGS)
            dumpBinder(sfBinder, SF_CLEAR_ENABLE_ARGS)

            timestatsPrimed = true
            lastTimestatsResetElapsedMs = SystemClock.elapsedRealtime()

            val isOnScreen = !isPinnedTarget ||
                detectedFocusedApp.equals(targetPackage, ignoreCase = true)
            return SurfaceComposerReading(
                fps = 0,
                foregroundApp = targetPackage,
                source = FpsSource.ISURFACE_COMPOSER,
                detectedFocusedApp = detectedFocusedApp,
                isTargetOnScreen = isOnScreen,
            )
        }

        val statsDump = dumpBinder(sfBinder, SF_DUMP_ARGS)
        val dumpCompletedMs = SystemClock.elapsedRealtime()
        val elapsedWindowMs = (dumpCompletedMs - lastTimestatsResetElapsedMs)
            .takeIf { lastTimestatsResetElapsedMs > 0L && it > 0L }
            ?: DEFAULT_WINDOW_MS

        dumpBinder(sfBinder, SF_DISABLE_ARGS)
        dumpBinder(sfBinder, SF_CLEAR_ENABLE_ARGS)
        lastTimestatsResetElapsedMs = SystemClock.elapsedRealtime()

        if (statsDump.isNullOrBlank() ||
            (!statsDump.contains("SurfaceFlinger") && !statsDump.contains("totalFrames"))
        ) {
            Log.w(TAG, "Direct SurfaceFlinger Binder dump returned invalid payload; falling back to shell")
            markBinderDumpFailure()
            return null
        }

        binderDumpRetryAfterElapsedMs = 0L
        val parsedFps = SurfaceFlingerParser.parseFps(
            rawOutput = statsDump,
            targetLayerQuery = targetPackage,
            elapsedWindowMillis = elapsedWindowMs,
            allowGlobalFallback = !isPinnedTarget,
        )
        val isOnScreen = resolveTargetOnScreen(
            isPinnedTarget = isPinnedTarget,
            targetPackage = targetPackage,
            detectedFocusedApp = detectedFocusedApp,
            fps = parsedFps ?: 0.0,
        )
        val fps = parsedFps?.roundToInt() ?: 0
        val refreshRateHz = SurfaceFlingerParser.parseDisplayRefreshRate(statsDump)?.toFloat()

        return SurfaceComposerReading(
            fps = fps,
            foregroundApp = targetPackage,
            source = FpsSource.ISURFACE_COMPOSER,
            frameTimeMs = if (fps > 0) 1_000f / fps else null,
            displayRefreshRateHz = refreshRateHz,
            detectedFocusedApp = detectedFocusedApp,
            isTargetOnScreen = isOnScreen,
        )
    }

    private suspend fun readFocusedPackageViaBinderOrShell(wmBinder: IBinder): String? {
        if (isBinderDumpAllowed()) {
            val windowDump = try {
                dumpBinder(wmBinder, WINDOW_DISPLAYS_ARGS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!windowDump.isNullOrBlank()) {
                return SurfaceFlingerParser.parseFocusedPackage(windowDump)
            }
        }
        val shellOutput = shizukuDataSource
            .executeCommand(SHELL_WINDOW_ONLY_COMMAND)
            .getOrNull()
            .orEmpty()
        return SurfaceFlingerParser.parseFocusedPackage(shellOutput)
    }

    /**
     * Executes `IBinder.DUMP_TRANSACTION` on a [ShizukuBinderWrapper] while draining the
     * pipe concurrently so outputs larger than the 64 KB pipe buffer never deadlock.
     *
     * `transact()` blocks and ignores coroutine cancellation, so the reader is started with
     * [CoroutineStart.ATOMIC]: even if the caller is cancelled before it gets scheduled, it
     * still drains the pipe to EOF and closes [readFd]. Otherwise a cancelled reader would leave
     * the remote service (and this thread) stuck writing a full pipe. EOF happens once
     * `transact()` returns and the local [writeFd] is closed in `finally`.
     */
    @OptIn(DelicateCoroutinesApi::class)
    private suspend fun dumpBinder(binder: IBinder, args: Array<String>): String? = coroutineScope {
        ensureActive()
        val pipe = ParcelFileDescriptor.createPipe()
        val readFd = pipe[0]
        val writeFd = pipe[1]

        val readerJob = async(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            ParcelFileDescriptor.AutoCloseInputStream(readFd)
                .bufferedReader()
                .use { it.readText() }
        }

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        val ok = try {
            data.writeFileDescriptor(writeFd.fileDescriptor)
            data.writeStringArray(args)
            binder.transact(IBinder.DUMP_TRANSACTION, data, reply, 0)
        } finally {
            reply.recycle()
            data.recycle()
            try {
                writeFd.close()
            } catch (_: Throwable) {
            }
        }

        val output = readerJob.await()
        if (ok) output else null
    }

    private suspend fun sampleViaShellFallback(pinnedPackage: String?): SurfaceComposerReading? {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) return null
        val isPinnedTarget = pinnedPackage != null

        if (!timestatsPrimed) {
            val initOutput = shizukuDataSource.executeCommand(SHELL_INIT_COMMAND)
                .getOrNull()
                ?: return null
            timestatsPrimed = true
            lastTimestatsResetElapsedMs = SystemClock.elapsedRealtime()
            val focusedPackage = SurfaceFlingerParser.parseFocusedPackage(initOutput)
            val targetPackage = pinnedPackage ?: focusedPackage
            val isOnScreen = !isPinnedTarget ||
                focusedPackage.equals(targetPackage, ignoreCase = true)
            return SurfaceComposerReading(
                fps = 0,
                foregroundApp = targetPackage,
                source = FpsSource.SHIZUKU_SURFACE_FLINGER,
                detectedFocusedApp = focusedPackage,
                isTargetOnScreen = isOnScreen,
            )
        }

        val combinedOutput = shizukuDataSource.executeCommand(SHELL_POLL_COMMAND)
            .getOrNull()
            ?: return null
        val pollCompletedMs = SystemClock.elapsedRealtime()
        val elapsedWindowMs = (pollCompletedMs - lastTimestatsResetElapsedMs)
            .takeIf { lastTimestatsResetElapsedMs > 0L && it > 0L }
            ?: DEFAULT_WINDOW_MS
        lastTimestatsResetElapsedMs = pollCompletedMs

        val windowSection = combinedOutput.substringBefore(SHELL_SECTION_DELIMITER)
        val statsSection = combinedOutput.substringAfter(SHELL_SECTION_DELIMITER, "")
        if (statsSection.isBlank() ||
            (!statsSection.contains("SurfaceFlinger") && !statsSection.contains("totalFrames"))
        ) {
            Log.w(TAG, "Shell SurfaceFlinger dump returned invalid payload")
            timestatsPrimed = false
            return null
        }

        val focusedPackage = SurfaceFlingerParser.parseFocusedPackage(windowSection)
        val targetPackage = pinnedPackage ?: focusedPackage
        val parsedFps = SurfaceFlingerParser.parseFps(
            rawOutput = statsSection,
            targetLayerQuery = targetPackage,
            elapsedWindowMillis = elapsedWindowMs,
            allowGlobalFallback = !isPinnedTarget,
        )
        val isOnScreen = resolveTargetOnScreen(
            isPinnedTarget = isPinnedTarget,
            targetPackage = targetPackage,
            detectedFocusedApp = focusedPackage,
            fps = parsedFps ?: 0.0,
        )
        val fps = parsedFps?.roundToInt() ?: 0
        val refreshRateHz = SurfaceFlingerParser.parseDisplayRefreshRate(statsSection)?.toFloat()

        return SurfaceComposerReading(
            fps = fps,
            foregroundApp = targetPackage,
            source = FpsSource.SHIZUKU_SURFACE_FLINGER,
            frameTimeMs = if (fps > 0) 1_000f / fps else null,
            displayRefreshRateHz = refreshRateHz,
            detectedFocusedApp = focusedPackage,
            isTargetOnScreen = isOnScreen,
        )
    }

    companion object {
        private const val TAG = "SurfaceComposerDS"

        private const val SERVICE_SURFACE_FLINGER = "SurfaceFlinger"
        private const val SERVICE_WINDOW = "window"
        private const val SURFACE_COMPOSER_DESCRIPTOR = "android.ui.ISurfaceComposer"
        private const val TRANSACTION_GET_PAGE_FLIP_COUNT = 1013
        private const val DEFAULT_WINDOW_MS = 1_000L
        private const val MAX_LATENCY_CANDIDATE_LAYERS = 8
        private const val NON_BUFFER_MISS_THRESHOLD = 2
        private const val BINDER_DUMP_RETRY_COOLDOWN_MS = 15_000L

        internal fun shouldShortCircuitFallbackLayers(
            bestPrimaryResult: LatencyFpsResult?,
            hasNewPrimaryContentLayer: Boolean,
        ): Boolean {
            return bestPrimaryResult != null &&
                (bestPrimaryResult.fps > 0.0 || hasNewPrimaryContentLayer)
        }

        internal fun isNonBufferContainerCandidate(layerName: String): Boolean {
            return !SurfaceFlingerParser.isPrimaryContentLayer(layerName) &&
                !layerName.startsWith("VRI-", ignoreCase = true)
        }

        /**
         * Determines whether a pinned target app is genuinely on screen rather than leaving a
         * stale 0 FPS layer cached in SurfaceFlinger while another fullscreen app is focused.
         */
        internal fun resolveTargetOnScreen(
            isPinnedTarget: Boolean,
            targetPackage: String?,
            detectedFocusedApp: String?,
            fps: Double,
            hasNewPrimaryContentLayer: Boolean = false,
        ): Boolean {
            if (!isPinnedTarget) return true
            if (!targetPackage.isNullOrBlank() &&
                detectedFocusedApp.equals(targetPackage, ignoreCase = true)
            ) {
                return true
            }
            return fps > 0.0 || hasNewPrimaryContentLayer
        }

        private val WINDOW_DISPLAYS_ARGS = arrayOf("displays")
        private val SF_LIST_ARGS = arrayOf("--list")
        private const val SF_LATENCY_FLAG = "--latency"
        private val SF_DUMP_ARGS = arrayOf("--timestats", "-dump")
        private val SF_DISABLE_ARGS = arrayOf("--timestats", "-disable")
        private val SF_CLEAR_ENABLE_ARGS = arrayOf("--timestats", "-clear", "-enable")

        private const val SHELL_SECTION_DELIMITER = "===SF_TIMESTATS==="
        private const val SHELL_WINDOW_ONLY_COMMAND =
            "dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'"
        private const val SHELL_INIT_COMMAND =
            "dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'; " +
                "dumpsys SurfaceFlinger --timestats -disable >/dev/null 2>&1; " +
                "dumpsys SurfaceFlinger --timestats -clear -enable >/dev/null 2>&1"
        private const val SHELL_POLL_COMMAND =
            "dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'; " +
                "echo '$SHELL_SECTION_DELIMITER'; " +
                "dumpsys SurfaceFlinger --timestats -dump; " +
                "dumpsys SurfaceFlinger --timestats -disable >/dev/null 2>&1; " +
                "dumpsys SurfaceFlinger --timestats -clear -enable >/dev/null 2>&1"
    }
}
