package com.stride.monitor.data.source

import kotlin.math.ceil
import kotlin.math.roundToInt

data class FrameTimingMetrics(
    val avgFrameTimeMs: Float?,
    val onePercentLowFps: Int?,
)

data class SurfaceFlingerLayerNode(
    val name: String,
    val id: Long? = null,
    val parentId: Long? = null,
)

data class SurfaceFlingerLayerStats(
    val layerName: String,
    val packageName: String = "",
    val totalFrames: Long,
    val droppedFrames: Long = 0,
    val jankyFrames: Long = 0,
    val averageFPS: Double = 0.0,
)

data class SurfaceFlingerLatencyData(
    val refreshPeriodNs: Long,
    val presentTimestampsNs: List<Long>,
)

data class LayerLatencyState(
    val lastPresentNs: Long,
    val lastPollMonoNs: Long,
    val wasActive: Boolean,
)

data class LatencyFpsResult(
    val fps: Double,
    val nextState: LayerLatencyState,
    val avgFrameTimeMs: Float? = null,
    val onePercentLowFps: Int? = null,
    val refreshRateHz: Float? = null,
)

object SurfaceFlingerParser {

    private const val NANOS_PER_SECOND = 1_000_000_000.0
    private const val NANOS_PER_MILLI = 1_000_000.0
    private const val ONE_SECOND_NS = 1_000_000_000L
    private const val MIN_POLL_DELTA_NS = 100_000_000L
    private const val MIN_TRAILING_TOLERANCE_NS = 50_000_000L
    private const val MIN_FRAME_DELTA_NS = 500_000L
    private const val MAX_ACTIVE_FRAME_DELTA_NS = 1_000_000_000L
    private const val RING_BUFFER_WRAP_MIN_FRAMES = 64
    private const val LATENCY_VSYNC_SNAP_RATIO = 1.02
    private const val TIMESTATS_VSYNC_SNAP_RATIO = 1.06

    private val displaySectionHeaderRegex = Regex(
        """(?m)^\s*Display(?::\s*mDisplayId=| #)(\d+)\b""",
    )
    private val currentFocusRegex = Regex(
        """mCurrentFocus=Window\{[0-9a-fA-F]+\s+\S+\s+([a-zA-Z0-9._]+)(?:/[^\s}]*)?\}""",
    )
    private val focusedAppRegex = Regex(
        """mFocusedApp=ActivityRecord\{[0-9a-fA-F]+\s+\S+\s+([a-zA-Z0-9._]+)/""",
    )
    private val requestedLayerMetadataRegex = Regex(
        """(?:\s+(?:parentId=-?\d+|relativeParentId=-?\d+|z=-?\d+|!handle))+$""",
    )
    private val trailingLayerIdRegex = Regex("""#(\d+)$""")
    private val parentIdRegex = Regex("""\bparentId=(-?\d+)\b""")
    private val displayRefreshRateRegex = Regex(
        """displayRefreshRate\s*=\s*([0-9]+(?:\.[0-9]+)?)""",
    )
    private val whitespaceRegex = Regex("""\s+""")

    private val excludedLayerTokens = listOf(
        "ActivityRecord{",
        "ActivityRecordInputSink",
        "Background for ",
        "Bounds for ",
        "Dim layer",
        "StatusBar Container",
        "StatusBar",
        "NavigationBar",
        "ImeContainer",
        "InputMethod",
        "Splash Screen",
        "SnapshotStartingWindow",
        "animation-leash",
        "transition-leash",
    )

    private val excludedTreeTraversalTokens = listOf(
        "ActivityRecord{",
        "ActivityRecordInputSink",
        "Background for ",
        "Dim layer",
        "StatusBar",
        "NavigationBar",
        "ImeContainer",
        "InputMethod",
        "Splash Screen",
        "SnapshotStartingWindow",
        "animation-leash",
        "transition-leash",
    )

    /**
     * Extracts the currently focused Android package name from `dumpsys window displays` output.
     * Supports both `mCurrentFocus` and `mFocusedApp` lines across Android versions, and falls
     * back to `mFocusedApp` whenever `mCurrentFocus` is transient system chrome (such as
     * `NotificationShade` or `com.android.systemui`) so checking notifications doesn't hijack
     * the active app being monitored.
     */
    fun parseFocusedPackage(dumpsysWindowOutput: String): String? {
        if (dumpsysWindowOutput.isBlank()) return null

        val primaryDisplaySection = extractDefaultDisplaySection(dumpsysWindowOutput)
        if (primaryDisplaySection != null) {
            parseFocusedPackageFromSection(primaryDisplaySection)?.let { return it }
        }

        return parseFocusedPackageFromSection(dumpsysWindowOutput)
    }

    private fun extractDefaultDisplaySection(dumpsysWindowOutput: String): String? {
        val headers = displaySectionHeaderRegex.findAll(dumpsysWindowOutput).toList()
        if (headers.size < 2) return null

        val defaultIndex = headers.indexOfFirst { it.groupValues.getOrNull(1) == "0" }
        if (defaultIndex < 0) return null

        val start = headers[defaultIndex].range.first
        val end = headers.getOrNull(defaultIndex + 1)?.range?.first ?: dumpsysWindowOutput.length
        return dumpsysWindowOutput.substring(start, end)
    }

    private fun parseFocusedPackageFromSection(section: String): String? {
        val focusMatch = currentFocusRegex.find(section)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        if (focusMatch != null && !isSystemOverlayFocus(focusMatch)) {
            return focusMatch
        }

        val appMatch = focusedAppRegex.find(section)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        if (appMatch != null && !isSystemOverlayFocus(appMatch)) {
            return appMatch
        }

        return focusMatch?.takeIf { it.contains('.') }
    }

    internal fun matchesPackageToken(text: String, targetPackage: String): Boolean {
        if (targetPackage.isEmpty() || text.length < targetPackage.length) return false
        var startIndex = 0
        while (startIndex <= text.length - targetPackage.length) {
            val found = text.indexOf(targetPackage, startIndex = startIndex, ignoreCase = true)
            if (found < 0) return false
            val leftOk = found == 0 || !isPackageIdentifierChar(text[found - 1])
            val afterIndex = found + targetPackage.length
            val rightOk = afterIndex == text.length || !isPackageIdentifierChar(text[afterIndex])
            if (leftOk && rightOk) return true
            startIndex = found + 1
        }
        return false
    }

    private fun isPackageIdentifierChar(ch: Char): Boolean {
        return ch.isLetterOrDigit() || ch == '.' || ch == '_'
    }

    private fun isSystemOverlayFocus(name: String): Boolean {
        if (!name.contains('.')) return true
        return name.equals("com.android.systemui", ignoreCase = true)
    }

    /**
     * Parses layer names from `dumpsys SurfaceFlinger --list`.
     * Supports both Android 15+ `RequestedLayerState{<name> parentId=...}` entries and
     * legacy plain-line layer names.
     */
    fun parseLayerList(rawListOutput: String): List<String> {
        return parseLayerNodes(rawListOutput).map { it.name }.distinct()
    }

    /**
     * Parses layer entries along with their SurfaceFlinger node `id` and `parentId` metadata so
     * child `SurfaceControl` / `[BBQ]` buffer layers reparented under an app's `SurfaceView` or
     * window (such as TikTok's `TTPS-Player` / `[BBQ]` video layers) can be resolved even when
     * the child layer name does not contain the app's package name.
     */
    fun parseLayerNodes(rawListOutput: String): List<SurfaceFlingerLayerNode> {
        if (rawListOutput.isBlank()) return emptyList()

        val seenNames = HashSet<String>()
        val results = mutableListOf<SurfaceFlingerLayerNode>()

        for (rawLine in rawListOutput.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val (name, parentId) = if (line.startsWith("RequestedLayerState{") && line.endsWith("}")) {
                val inner = line.removePrefix("RequestedLayerState{").removeSuffix("}")
                val parsedParentId = parentIdRegex.find(inner)?.groupValues?.getOrNull(1)?.toLongOrNull()
                val cleanedName = requestedLayerMetadataRegex.replace(inner, "").trim()
                cleanedName to parsedParentId
            } else {
                line to null
            }

            if (name.isEmpty() || !seenNames.add(name)) continue
            val layerId = trailingLayerIdRegex.find(name)?.groupValues?.getOrNull(1)?.toLongOrNull()
            results.add(
                SurfaceFlingerLayerNode(
                    name = name,
                    id = layerId,
                    parentId = parentId,
                ),
            )
        }

        return results
    }

    /**
     * Picks the best renderable buffer layers for [targetPackage] from `SurfaceFlinger --list`,
     * prioritizing BLAST `SurfaceView` layers (video/games) and `VRI-` app UI layers while
     * filtering out non-buffer containers and helper layers.
     */
    fun selectCandidateLayers(
        allLayers: List<String>,
        targetPackage: String,
        maxCandidates: Int = 4,
    ): List<String> {
        if (targetPackage.isBlank() || allLayers.isEmpty()) return emptyList()
        return selectCandidateLayersFromNodes(
            allNodes = allLayers.map { name ->
                SurfaceFlingerLayerNode(
                    name = name,
                    id = trailingLayerIdRegex.find(name)?.groupValues?.getOrNull(1)?.toLongOrNull(),
                    parentId = null,
                )
            },
            targetPackage = targetPackage,
            maxCandidates = maxCandidates,
        )
    }

    /**
     * Selects candidate buffer layers owned by [targetPackage], including child `SurfaceControl`
     * and `[BBQ]` BLASTBufferQueue layers discovered by walking `parentId` edges downward from
     * the app's window / `Bounds` / `SurfaceView` nodes.
     */
    fun selectCandidateLayersFromNodes(
        allNodes: List<SurfaceFlingerLayerNode>,
        targetPackage: String,
        maxCandidates: Int = 8,
    ): List<String> {
        if (targetPackage.isBlank() || allNodes.isEmpty()) return emptyList()

        val nodeById = HashMap<Long, SurfaceFlingerLayerNode>(allNodes.size)
        for (node in allNodes) {
            val id = node.id ?: continue
            nodeById.putIfAbsent(id, node)
        }

        val detachedCache = HashMap<Long, Boolean>()
        fun isDetached(node: SurfaceFlingerLayerNode): Boolean {
            val startPid = node.parentId ?: return false
            if (startPid <= 0L) return true

            val path = ArrayList<Long>()
            val visited = HashSet<Long>()
            var current: SurfaceFlingerLayerNode? = node
            var result = false

            while (current != null) {
                val pid = current.parentId ?: break
                if (pid <= 0L) {
                    result = true
                    break
                }
                val cached = detachedCache[pid]
                if (cached != null) {
                    result = cached
                    break
                }
                if (!visited.add(pid)) break
                path.add(pid)
                current = nodeById[pid]
            }

            for (i in path.indices) {
                detachedCache[path[i]] = result
            }
            return result
        }

        val directPackageNodes = allNodes.filter { node ->
            !isDetached(node) &&
                matchesPackageToken(node.name, targetPackage) &&
                excludedTreeTraversalTokens.none { token -> node.name.contains(token, ignoreCase = true) }
        }
        if (directPackageNodes.isEmpty()) return emptyList()

        val hasComponentScopedLayer = directPackageNodes.any { node ->
            matchesPackageToken(node.name, targetPackage) &&
                node.name.contains("$targetPackage/", ignoreCase = true)
        }
        val seedNodes = if (hasComponentScopedLayer) {
            directPackageNodes.filter { node ->
                node.name.contains("$targetPackage/", ignoreCase = true)
            }
        } else {
            directPackageNodes
        }

        val childrenByParentId = HashMap<Long, MutableList<SurfaceFlingerLayerNode>>()
        for (node in allNodes) {
            val pid = node.parentId ?: continue
            childrenByParentId.getOrPut(pid) { mutableListOf() }.add(node)
        }

        val ownedNodes = LinkedHashMap<String, SurfaceFlingerLayerNode>()
        val queue = ArrayDeque<SurfaceFlingerLayerNode>()
        for (seed in seedNodes) {
            if (ownedNodes.putIfAbsent(seed.name, seed) == null) {
                queue.addLast(seed)
            }
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val currentId = current.id ?: continue
            val children = childrenByParentId[currentId] ?: continue
            for (child in children) {
                if (excludedTreeTraversalTokens.any { token -> child.name.contains(token, ignoreCase = true) }) {
                    continue
                }
                if (ownedNodes.putIfAbsent(child.name, child) == null) {
                    queue.addLast(child)
                }
            }
        }

        return ownedNodes.values
            .asSequence()
            .map { it.name }
            .filter { layer ->
                excludedLayerTokens.none { token -> layer.contains(token, ignoreCase = true) }
            }
            .sortedBy { layerPriority(it, targetPackage) }
            .take(maxCandidates.coerceAtLeast(1))
            .toList()
    }

    /**
     * Returns `true` for dedicated game/video buffer layers (`[BBQ]` and BLAST `SurfaceView`)
     * that should take precedence over window UI chrome layers (`VRI-...`) when actively rendering
     * so 120 Hz OS resume/transition animations on `VRI` never override a 60 FPS-locked game.
     */
    fun isPrimaryContentLayer(layerName: String): Boolean {
        return layerName.contains("[BBQ]", ignoreCase = true) ||
            (layerName.contains("SurfaceView", ignoreCase = true) &&
                layerName.contains("(BLAST)", ignoreCase = true))
    }

    private fun layerPriority(layerName: String, targetPackage: String): Int = when {
        layerName.contains("[BBQ]", ignoreCase = true) -> 0
        layerName.contains("SurfaceView", ignoreCase = true) &&
            layerName.contains("(BLAST)", ignoreCase = true) -> 1
        layerName.startsWith("VRI-", ignoreCase = true) -> 2
        layerName.contains("SurfaceView", ignoreCase = true) -> 3
        layerName.contains("$targetPackage/", ignoreCase = true) -> 4
        else -> 5
    }

    /**
     * Parses nanosecond frame presentation timestamps from `dumpsys SurfaceFlinger --latency <layer>`.
     *
     * Line 1 is the display refresh period in nanoseconds. Subsequent rows contain
     * `(desiredPresentTime, actualPresentTime, frameReadyTime)` in nanoseconds; pending fences
     * (`Long.MAX_VALUE`) and uninitialized (`0`) rows are filtered out.
     */
    fun parseLatencyDump(rawOutput: String): SurfaceFlingerLatencyData? {
        if (rawOutput.isBlank()) return null

        val lines = rawOutput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return null

        val refreshPeriodNs = lines.first().toLongOrNull() ?: return null
        if (refreshPeriodNs <= 0L) return null

        val presentTimestamps = mutableListOf<Long>()
        for (index in 1 until lines.size) {
            val parts = lines[index].split(whitespaceRegex)
            if (parts.size < 3) continue

            val desiredPresentNs = parts[0].toLongOrNull() ?: continue
            val actualPresentNs = parts[1].toLongOrNull() ?: continue

            if (desiredPresentNs <= 0L ||
                actualPresentNs <= 0L ||
                actualPresentNs == Long.MAX_VALUE
            ) {
                continue
            }

            presentTimestamps.add(actualPresentNs)
        }

        presentTimestamps.sort()
        return SurfaceFlingerLatencyData(
            refreshPeriodNs = refreshPeriodNs,
            presentTimestampsNs = presentTimestamps.distinct(),
        )
    }

    /**
     * Computes exact FPS from nanosecond `SurfaceFlinger --latency` presentation timestamps.
     *
     * Uses pure SurfaceFlinger nanosecond deltas between polls for continuous rendering (zero
     * integer-millisecond truncation and zero polling-jitter overshoot), falls back to
     * wall-window frame counts for partial bursts or idle transitions, and handles 127-frame
     * ring-buffer wraparound on high-refresh (>127 Hz) displays.
     */
    fun computeLatencyFps(
        data: SurfaceFlingerLatencyData,
        previousState: LayerLatencyState?,
        nowPollMonoNs: Long,
        nowClockCandidatesNs: List<Long> = listOf(nowPollMonoNs),
    ): LatencyFpsResult? {
        val timestamps = data.presentTimestampsNs
        if (timestamps.isEmpty()) return null

        val latestPresentNs = timestamps.last()
        var wasActive: Boolean
        var rawFps: Double
        val frameDeltasNs = ArrayList<Long>()

        if (previousState == null) {
            val matchedNowNs = nowClockCandidatesNs.firstOrNull { candidateNowNs ->
                val ageNs = candidateNowNs - latestPresentNs
                ageNs in -MIN_TRAILING_TOLERANCE_NS..2_000_000_000L
            }

            if (matchedNowNs != null) {
                val latestAgeNs = matchedNowNs - latestPresentNs
                // Anchor the first-poll window strictly to `latestPresentNs` (pure SurfaceFlinger
                // clock, never wider than 1.000s) so cross-clock tolerance never overcounts frames.
                val recent = if (latestAgeNs <= ONE_SECOND_NS) {
                    timestamps.filter { ts ->
                        val fromLatestNs = latestPresentNs - ts
                        fromLatestNs in 0L..ONE_SECOND_NS
                    }
                } else {
                    emptyList()
                }
                if (recent.isEmpty()) {
                    rawFps = 0.0
                    wasActive = false
                } else if (recent.size >= 3 && recent.last() > recent.first()) {
                    collectConsecutiveDeltas(recent, frameDeltasNs)
                    val spanNs = recent.last() - recent.first()
                    val avgIntervalNs = spanNs.toDouble() / (recent.size - 1)
                    val toleranceNs = maxOf(
                        data.refreshPeriodNs * 3L,
                        (avgIntervalNs * 2.5).toLong(),
                        MIN_TRAILING_TOLERANCE_NS,
                    )
                    rawFps = if (ONE_SECOND_NS - spanNs <= toleranceNs) {
                        (recent.size - 1) * NANOS_PER_SECOND / spanNs
                    } else {
                        recent.size.toDouble()
                    }
                    wasActive = true
                } else {
                    collectConsecutiveDeltas(recent, frameDeltasNs)
                    rawFps = recent.size.toDouble()
                    wasActive = true
                }
            } else {
                // Unknown external clock offset on the very first poll; prime state so the next
                // poll computes exact pure-SurfaceFlinger nanosecond deltas.
                rawFps = 0.0
                wasActive = false
            }
        } else {
            val pollDeltaNs = (nowPollMonoNs - previousState.lastPollMonoNs)
                .coerceAtLeast(MIN_POLL_DELTA_NS)

            if (timestamps.first() > previousState.lastPresentNs &&
                timestamps.size >= RING_BUFFER_WRAP_MIN_FRAMES
            ) {
                // True 127-frame ring buffer wraparound (>64 frames presented in the poll interval, e.g. 144Hz).
                if (timestamps.last() > timestamps.first()) {
                    collectConsecutiveDeltas(timestamps, frameDeltasNs)
                    val spanNs = timestamps.last() - timestamps.first()
                    rawFps = (timestamps.size - 1) * NANOS_PER_SECOND / spanNs
                    wasActive = true
                } else {
                    rawFps = 0.0
                    wasActive = false
                }
            } else {
                val newFrames = timestamps.filter { it > previousState.lastPresentNs }
                val bufferResetOccurred = timestamps.first() > previousState.lastPresentNs
                if (newFrames.isEmpty()) {
                    rawFps = 0.0
                    wasActive = false
                } else if (newFrames.size >= 3) {
                    if (previousState.wasActive && !bufferResetOccurred) {
                        val bridgeDelta = newFrames.first() - previousState.lastPresentNs
                        if (bridgeDelta in MIN_FRAME_DELTA_NS..MAX_ACTIVE_FRAME_DELTA_NS) {
                            frameDeltasNs.add(bridgeDelta)
                        }
                        collectConsecutiveDeltas(newFrames, frameDeltasNs)

                        val frameSpanNs = newFrames.last() - previousState.lastPresentNs
                        val avgIntervalNs = frameSpanNs.toDouble() / newFrames.size
                        val trailingToleranceNs = maxOf(
                            data.refreshPeriodNs * 2L,
                            (avgIntervalNs * 1.75).toLong(),
                            MIN_TRAILING_TOLERANCE_NS,
                        )
                        // Use hardware `frameSpanNs` whenever rendering spans at least the poll
                        // window (including when `frameSpanNs > pollDeltaNs` after a slow poll so
                        // we never inflate FPS by dividing a longer frame span by a shorter poll).
                        val isContinuous = frameSpanNs > 0L &&
                            (pollDeltaNs - frameSpanNs) <= trailingToleranceNs

                        rawFps = if (isContinuous) {
                            newFrames.size * NANOS_PER_SECOND / frameSpanNs
                        } else {
                            newFrames.size * NANOS_PER_SECOND / maxOf(pollDeltaNs, frameSpanNs)
                        }
                    } else {
                        collectConsecutiveDeltas(newFrames, frameDeltasNs)
                        val burstSpanNs = newFrames.last() - newFrames.first()
                        val avgIntervalNs = burstSpanNs.toDouble() / (newFrames.size - 1)
                        val toleranceNs = maxOf(
                            data.refreshPeriodNs * 3L,
                            (avgIntervalNs * 2.5).toLong(),
                            MIN_TRAILING_TOLERANCE_NS,
                        )
                        val fillsWindow = burstSpanNs > 0L && (pollDeltaNs - burstSpanNs) <= toleranceNs

                        rawFps = if (fillsWindow) {
                            (newFrames.size - 1) * NANOS_PER_SECOND / burstSpanNs
                        } else {
                            newFrames.size * NANOS_PER_SECOND / maxOf(pollDeltaNs, burstSpanNs)
                        }
                    }
                    wasActive = true
                } else {
                    if (previousState.wasActive && !bufferResetOccurred) {
                        val bridgeDelta = newFrames.first() - previousState.lastPresentNs
                        if (bridgeDelta in MIN_FRAME_DELTA_NS..MAX_ACTIVE_FRAME_DELTA_NS) {
                            frameDeltasNs.add(bridgeDelta)
                        }
                    }
                    collectConsecutiveDeltas(newFrames, frameDeltasNs)
                    val spanNs = if (previousState.wasActive && !bufferResetOccurred) {
                        maxOf(pollDeltaNs, newFrames.last() - previousState.lastPresentNs)
                    } else {
                        pollDeltaNs
                    }
                    rawFps = newFrames.size * NANOS_PER_SECOND / spanNs
                    wasActive = true
                }
            }
        }

        val refreshHz = NANOS_PER_SECOND / data.refreshPeriodNs
        val snappedFps = snapToRefreshRate(
            fps = rawFps,
            refreshHz = refreshHz,
            maxOvershootRatio = LATENCY_VSYNC_SNAP_RATIO,
        ).coerceAtLeast(0.0)

        val timingMetrics = computeFrameTimingMetrics(
            frameDeltasNs = frameDeltasNs,
            reportedFps = snappedFps,
        )

        return LatencyFpsResult(
            fps = snappedFps,
            nextState = LayerLatencyState(
                lastPresentNs = latestPresentNs,
                lastPollMonoNs = nowPollMonoNs,
                wasActive = wasActive,
            ),
            avgFrameTimeMs = timingMetrics.avgFrameTimeMs,
            onePercentLowFps = timingMetrics.onePercentLowFps,
            refreshRateHz = refreshHz.toFloat().takeIf { it.isFinite() && it > 0f },
        )
    }

    private fun collectConsecutiveDeltas(
        timestampsNs: List<Long>,
        target: MutableList<Long>,
    ) {
        for (i in 1 until timestampsNs.size) {
            val delta = timestampsNs[i] - timestampsNs[i - 1]
            if (delta in MIN_FRAME_DELTA_NS..MAX_ACTIVE_FRAME_DELTA_NS) {
                target.add(delta)
            }
        }
    }

    /**
     * Computes average frame time (ms) and 1% low FPS from per-frame nanosecond deltas.
     *
     * 1% low FPS follows the standard frame-time definition: average the slowest 1% of frames
     * (at least 1 frame) in the sample window, convert to FPS, and cap at [reportedFps].
     */
    fun computeFrameTimingMetrics(
        frameDeltasNs: List<Long>,
        reportedFps: Double,
    ): FrameTimingMetrics {
        val reportedInt = reportedFps.roundToInt().coerceAtLeast(0)
        val validDeltas = frameDeltasNs.filter { it in MIN_FRAME_DELTA_NS..MAX_ACTIVE_FRAME_DELTA_NS }

        if (validDeltas.isEmpty()) {
            val fallbackFrameTime = if (reportedFps > 0.0) (1_000.0 / reportedFps).toFloat() else null
            return FrameTimingMetrics(
                avgFrameTimeMs = fallbackFrameTime,
                onePercentLowFps = null,
            )
        }

        var sumNs = 0.0
        for (i in validDeltas.indices) {
            sumNs += validDeltas[i]
        }
        val avgMs = ((sumNs / validDeltas.size) / NANOS_PER_MILLI).toFloat()

        val sortedDescending = validDeltas.sortedDescending()
        val slowestCount = ceil(sortedDescending.size * 0.01).toInt().coerceAtLeast(1)
        var worstSumNs = 0.0
        for (i in 0 until slowestCount) {
            worstSumNs += sortedDescending[i]
        }
        val worstAvgMs = (worstSumNs / slowestCount) / NANOS_PER_MILLI
        val rawOnePercentLow = if (worstAvgMs > 0.0) (1_000.0 / worstAvgMs).roundToInt() else 0
        val cappedOnePercentLow = if (reportedInt > 0) {
            rawOnePercentLow.coerceIn(0, reportedInt)
        } else {
            0
        }

        return FrameTimingMetrics(
            avgFrameTimeMs = avgMs,
            onePercentLowFps = cappedOnePercentLow,
        )
    }

    /**
     * Parses `dumpsys SurfaceFlinger --timestats -dump` and estimates FPS for [targetLayerQuery].
     *
     * Priority:
     * 1. Best matching per-layer `averageFPS` (matched by `layerName` or `packageName`).
     * 2. Best matching per-layer `totalFrames` normalized by [elapsedWindowMillis].
     * 3. Global legacy composited `totalFrames` normalized by [elapsedWindowMillis] (used on
     *    Android 15/16 devices when per-layer stats report `layerName = none`).
     */
    fun parseFps(
        rawOutput: String,
        targetLayerQuery: String?,
        elapsedWindowMillis: Long = 1_000L,
        allowGlobalFallback: Boolean = true,
    ): Double? {
        val safeWindowMs = elapsedWindowMillis.coerceAtLeast(100L)
        val displayRefreshHz = parseDisplayRefreshRate(rawOutput)

        if (!targetLayerQuery.isNullOrBlank()) {
            val bestLayer = parseBestLayerStats(rawOutput, targetLayerQuery)
            if (bestLayer != null) {
                if (bestLayer.averageFPS > 0.0) {
                    return snapToRefreshRate(
                        fps = bestLayer.averageFPS,
                        refreshHz = displayRefreshHz,
                        maxOvershootRatio = TIMESTATS_VSYNC_SNAP_RATIO,
                    )
                }
                if (bestLayer.totalFrames > 0L) {
                    val computed = (bestLayer.totalFrames * 1_000.0) / safeWindowMs
                    return snapToRefreshRate(
                        fps = computed,
                        refreshHz = displayRefreshHz,
                        maxOvershootRatio = TIMESTATS_VSYNC_SNAP_RATIO,
                    )
                }
            }
        }

        if (!allowGlobalFallback) {
            return null
        }

        val legacyTotalFrames = parseLegacyTotalFrames(rawOutput)
        if (legacyTotalFrames != null) {
            val computed = (legacyTotalFrames * 1_000.0) / safeWindowMs
            return snapToRefreshRate(
                fps = computed,
                refreshHz = displayRefreshHz,
                maxOvershootRatio = TIMESTATS_VSYNC_SNAP_RATIO,
            )
        }

        return null
    }

    /**
     * Extracts the active display refresh rate (in Hz) from `displayRefreshRate = ...` lines
     * inside `dumpsys SurfaceFlinger --timestats -dump`.
     */
    fun parseDisplayRefreshRate(rawOutput: String): Double? {
        return displayRefreshRateRegex.findAll(rawOutput)
            .mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it > 0.0 }
            .maxOrNull()
    }

    private fun snapToRefreshRate(
        fps: Double,
        refreshHz: Double?,
        maxOvershootRatio: Double,
    ): Double {
        if (refreshHz == null || refreshHz <= 0.0) return fps
        return if (fps > refreshHz && fps <= refreshHz * maxOvershootRatio) {
            refreshHz
        } else {
            fps
        }
    }

    fun parseAverageFps(rawOutput: String, targetLayerQuery: String): Double? {
        return parseBestLayerStats(rawOutput, targetLayerQuery)?.averageFPS
    }

    fun parseBestLayerStats(
        rawOutput: String,
        targetLayerQuery: String,
    ): SurfaceFlingerLayerStats? {
        if (targetLayerQuery.isBlank()) return null

        val matchingLayers = parseAllLayers(rawOutput).filter { layer ->
            matchesPackageToken(layer.layerName, targetLayerQuery) ||
                layer.packageName.equals(targetLayerQuery, ignoreCase = true)
        }
        if (matchingLayers.isEmpty()) return null

        return matchingLayers.maxWithOrNull(
            compareBy<SurfaceFlingerLayerStats> { it.averageFPS > 0.0 }
                .thenBy { it.totalFrames }
                .thenBy { it.averageFPS },
        )
    }

    /**
     * Reads `totalFrames` from the `Legacy stats are as follows:` header section of
     * `dumpsys SurfaceFlinger --timestats -dump`.
     */
    fun parseLegacyTotalFrames(rawOutput: String): Long? {
        var inLegacySection = false
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Legacy stats")) {
                inLegacySection = true
                continue
            }
            if (!inLegacySection) continue

            if (trimmed.startsWith("Global aggregated") ||
                trimmed.startsWith("displayRefreshRate =") ||
                trimmed.startsWith("layerName =")
            ) {
                break
            }

            if (trimmed.startsWith("totalFrames =")) {
                return trimmed.substringAfter("=").trim().toLongOrNull()
            }
        }
        return null
    }

    fun parseAllLayers(rawOutput: String): List<SurfaceFlingerLayerStats> {
        val results = mutableListOf<SurfaceFlingerLayerStats>()
        var currentLayerName: String? = null
        var currentPackageName = ""
        var currentTotalFrames: Long? = null
        var currentDroppedFrames = 0L
        var currentJankyFrames = 0L
        var currentAverageFPS = 0.0

        fun flushCurrentLayer() {
            val layer = currentLayerName
            val pkg = currentPackageName
            val frames = currentTotalFrames
            val hasIdentity = (!layer.isNullOrBlank() && !layer.equals("none", ignoreCase = true)) ||
                pkg.isNotBlank()
            if (hasIdentity && frames != null) {
                results.add(
                    SurfaceFlingerLayerStats(
                        layerName = layer.orEmpty(),
                        packageName = pkg,
                        totalFrames = frames,
                        droppedFrames = currentDroppedFrames,
                        jankyFrames = currentJankyFrames,
                        averageFPS = currentAverageFPS,
                    ),
                )
            }
        }

        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()

            when {
                trimmed.startsWith("layerName =") -> {
                    flushCurrentLayer()
                    currentLayerName = trimmed.substringAfter("=").trim()
                    currentPackageName = ""
                    currentTotalFrames = null
                    currentDroppedFrames = 0L
                    currentJankyFrames = 0L
                    currentAverageFPS = 0.0
                }
                trimmed.startsWith("displayRefreshRate =") -> {
                    flushCurrentLayer()
                    currentLayerName = null
                    currentPackageName = ""
                    currentTotalFrames = null
                    currentDroppedFrames = 0L
                    currentJankyFrames = 0L
                    currentAverageFPS = 0.0
                }
                trimmed.startsWith("packageName =") -> {
                    currentPackageName = trimmed.substringAfter("=").trim()
                }
                trimmed.startsWith("totalFrames =") -> {
                    currentTotalFrames = trimmed.substringAfter("=").trim().toLongOrNull()
                }
                trimmed.startsWith("droppedFrames =") -> {
                    currentDroppedFrames = trimmed.substringAfter("=").trim().toLongOrNull() ?: 0L
                }
                trimmed.startsWith("jankyFrames =") -> {
                    currentJankyFrames = trimmed.substringAfter("=").trim().toLongOrNull() ?: 0L
                }
                trimmed.startsWith("averageFPS =") -> {
                    currentAverageFPS = trimmed.substringAfter("=").trim().toDoubleOrNull() ?: 0.0
                }
            }
        }

        flushCurrentLayer()
        return results
    }
}
