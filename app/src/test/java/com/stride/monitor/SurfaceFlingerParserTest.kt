package com.stride.monitor

import com.stride.monitor.data.source.LatencyFpsResult
import com.stride.monitor.data.source.LayerLatencyState
import com.stride.monitor.data.source.ShizukuSurfaceComposerDataSource
import com.stride.monitor.data.source.SurfaceFlingerLatencyData
import com.stride.monitor.data.source.SurfaceFlingerParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class SurfaceFlingerParserTest {

    @Test
    fun parseFocusedPackage_extractsFromCurrentFocus() {
        val dump = """
            mCurrentFocus=Window{a1b2c3d u0 com.miHoYo.GenshinImpact/com.miHoYo.GetMobileInfo.MainActivity}
            mFocusedApp=ActivityRecord{9f8e7d6 u0 com.android.launcher3/.Launcher t12}
        """.trimIndent()

        assertEquals("com.miHoYo.GenshinImpact", SurfaceFlingerParser.parseFocusedPackage(dump))
    }

    @Test
    fun parseFocusedPackage_fallsBackToFocusedAppWhenCurrentFocusNull() {
        val dump = """
            mCurrentFocus=null
            mFocusedApp=ActivityRecord{9f8e7d6 u0 com.google.android.youtube/.HomeActivity t42}
        """.trimIndent()

        assertEquals("com.google.android.youtube", SurfaceFlingerParser.parseFocusedPackage(dump))
    }

    @Test
    fun parseFocusedPackage_ignoresNotificationShadeAndSystemUiFocus() {
        val shadeDump = """
            mCurrentFocus=Window{a1b2c3d u0 NotificationShade}
            mFocusedApp=ActivityRecord{9f8e7d6 u0 com.miHoYo.GenshinImpact/com.miHoYo.GetMobileInfo.MainActivity t12}
        """.trimIndent()

        assertEquals("com.miHoYo.GenshinImpact", SurfaceFlingerParser.parseFocusedPackage(shadeDump))

        val systemUiDump = """
            mCurrentFocus=Window{a1b2c3d u0 com.android.systemui/com.android.systemui.shade.NotificationShadeWindowView}
            mFocusedApp=ActivityRecord{9f8e7d6 u0 com.kurogame.wutheringwaves/.MainActivity t18}
        """.trimIndent()

        assertEquals("com.kurogame.wutheringwaves", SurfaceFlingerParser.parseFocusedPackage(systemUiDump))

        val lockScreenOnlyDump = """
            mCurrentFocus=Window{a1b2c3d u0 NotificationShade}
            mFocusedApp=null
        """.trimIndent()

        assertNull(SurfaceFlingerParser.parseFocusedPackage(lockScreenOnlyDump))
    }

    @Test
    fun parseBestLayerStats_prefersLayerWithHighestTotalFrames() {
        val rawDump = """
            layerName = Splash Screen com.example.game#0
            totalFrames = 2
            droppedFrames = 0
            jankyFrames = 0
            averageFPS = 5.0
            layerName = SurfaceView[com.example.game/com.example.game.MainActivity]#1
            totalFrames = 59
            droppedFrames = 1
            jankyFrames = 2
            averageFPS = 59.42
            displayRefreshRate = 60.0
        """.trimIndent()

        val best = SurfaceFlingerParser.parseBestLayerStats(rawDump, "com.example.game")

        assertEquals("SurfaceView[com.example.game/com.example.game.MainActivity]#1", best?.layerName)
        assertEquals(59L, best?.totalFrames)
        assertEquals(59.42, best?.averageFPS ?: 0.0, 0.001)
    }

    @Test
    fun parseBestLayerStats_matchesByPackageNameWhenLayerNameIsNone() {
        val rawDump = """
            displayRefreshRate = 120 fps
            layerName = none
            packageName = com.stride.monitor
            totalFrames = 48
            averageFPS = 48.5
        """.trimIndent()

        val fps = SurfaceFlingerParser.parseFps(rawDump, "com.stride.monitor", 1_000L)

        assertEquals(48.5, fps ?: 0.0, 0.001)
    }

    @Test
    fun parseFps_fallsBackToLegacyTotalFramesOnAndroid16Dump() {
        val rawDump = """
            SurfaceFlinger TimeStats:
            Legacy stats are as follows:
            statsStart = 1796999151
            statsEnd = 1796999152
            totalFrames = 58
            missedFrames = 0
            displayRefreshRate = 120 fps
            layerName = none
            packageName =
            totalFrames = 0
        """.trimIndent()

        val fps = SurfaceFlingerParser.parseFps(
            rawOutput = rawDump,
            targetLayerQuery = "com.stride.monitor",
            elapsedWindowMillis = 1_000L,
        )

        assertEquals(58.0, fps ?: 0.0, 0.001)

        // When pinned to a specific app (allowGlobalFallback = false), missing layer must NOT
        // fall back to global legacy display frames.
        assertNull(
            SurfaceFlingerParser.parseFps(
                rawOutput = rawDump,
                targetLayerQuery = "com.miHoYo.GenshinImpact",
                elapsedWindowMillis = 1_000L,
                allowGlobalFallback = false,
            ),
        )
    }

    @Test
    fun parseFps_snapsTimestatsTruncationOvershootToDisplayRefreshRate() {
        val rawDump = """
            displayRefreshRate = 60 fps
            layerName = SurfaceView[com.google.android.youtube/HomeActivity](BLAST)#2608
            totalFrames = 60
            averageFPS = 62.5
        """.trimIndent()

        val fps = SurfaceFlingerParser.parseFps(rawDump, "com.google.android.youtube", 1_000L)

        assertEquals(60.0, fps ?: 0.0, 0.001)
    }

    @Test
    fun parseAverageFps_returnsNullWhenNoLayerMatches() {
        val rawDump = """
            layerName = StatusBar#0
            totalFrames = 10
            averageFPS = 60.0
        """.trimIndent()

        assertNull(SurfaceFlingerParser.parseAverageFps(rawDump, "com.nonexistent.app"))
    }

    @Test
    fun parseLayerList_andSelectCandidateLayers_handlesAndroid17RequestedLayerState() {
        val rawList = """
            RequestedLayerState{ActivityRecord{111846826 u0 com.google.android.youtube/.app.honeycomb.Shell${'$'}HomeActivity t5247}#2590 parentId=2588}
            RequestedLayerState{fbf84c ActivityRecordInputSink com.google.android.youtube/com.google.android.apps.youtube.app.watchwhile.MainActivity#2595 parentId=2590 z=-2147483648}
            RequestedLayerState{538b2a8 com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell${'$'}HomeActivity#2599 parentId=2590}
            RequestedLayerState{VRI-com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell${'$'}HomeActivity#2600 parentId=2599}
            RequestedLayerState{Bounds for - com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell${'$'}HomeActivity#2606 parentId=2600}
            RequestedLayerState{24a581 SurfaceView[com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell${'$'}HomeActivity]#2607 parentId=2606 relativeParentId=2600 z=-2}
            RequestedLayerState{24a581 SurfaceView[com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell${'$'}HomeActivity](BLAST)#2608 parentId=2607}
            RequestedLayerState{Background for 24a581 SurfaceView[com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell${'$'}HomeActivity]#2609 parentId=2607 relativeParentId=2600 z=-2147483648}
        """.trimIndent()

        val allLayers = SurfaceFlingerParser.parseLayerList(rawList)
        val candidates = SurfaceFlingerParser.selectCandidateLayers(
            allLayers = allLayers,
            targetPackage = "com.google.android.youtube",
        )

        assertEquals(
            listOf(
                "24a581 SurfaceView[com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell\$HomeActivity](BLAST)#2608",
                "VRI-com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell\$HomeActivity#2600",
                "24a581 SurfaceView[com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell\$HomeActivity]#2607",
                "538b2a8 com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell\$HomeActivity#2599",
            ),
            candidates,
        )
    }

    @Test
    fun parseLayerNodes_discoversReparentedChildBbqVideoLayersAndExcludesIme() {
        val rawList = """
            RequestedLayerState{ActivityRecord{f8d580f u0 com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity t1148}#121048 parentId=121047}
            RequestedLayerState{ImeContainer#13 parentId=121048}
            RequestedLayerState{InputMethod#121250 parentId=13}
            RequestedLayerState{9770e3f com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity#121077 parentId=121048}
            RequestedLayerState{VRI-com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity#121078 parentId=121077}
            RequestedLayerState{Bounds for - com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity#121130 parentId=121078}
            RequestedLayerState{24fa845 SurfaceView[com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity]#121131 parentId=121130 relativeParentId=121078 z=-2}
            RequestedLayerState{24fa845 SurfaceView[com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity](BLAST)#121132 parentId=121131}
            RequestedLayerState{TTPS-Player-5#121299 parentId=121131}
            RequestedLayerState{[BBQ] TTPS-Player-5#121299#121300 parentId=121299}
            RequestedLayerState{TTPS-Player-2#121280 parentId=0}
            RequestedLayerState{[BBQ] TTPS-Player-2#121280#121281 parentId=121280}
        """.trimIndent()

        val nodes = SurfaceFlingerParser.parseLayerNodes(rawList)
        val candidates = SurfaceFlingerParser.selectCandidateLayersFromNodes(
            allNodes = nodes,
            targetPackage = "com.ss.android.ugc.trill",
        )

        assertEquals(
            "[BBQ] TTPS-Player-5#121299#121300",
            candidates.firstOrNull(),
        )
        assertEquals(
            listOf(
                "[BBQ] TTPS-Player-5#121299#121300",
                "24fa845 SurfaceView[com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity](BLAST)#121132",
                "VRI-com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity#121078",
                "24fa845 SurfaceView[com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity]#121131",
                "9770e3f com.ss.android.ugc.trill/com.ss.android.ugc.aweme.splash.SplashActivity#121077",
                "TTPS-Player-5#121299",
            ),
            candidates,
        )
    }

    @Test
    fun selectCandidateLayersFromNodes_ignoresDetachedOffscreenParentZeroLayers() {
        val rawList = """
            RequestedLayerState{VRI-com.game.minimized/com.game.minimized.MainActivity#500 parentId=0}
            RequestedLayerState{SurfaceView[com.game.minimized/com.game.minimized.MainActivity](BLAST)#501 parentId=0}
        """.trimIndent()

        val nodes = SurfaceFlingerParser.parseLayerNodes(rawList)
        val candidates = SurfaceFlingerParser.selectCandidateLayersFromNodes(
            allNodes = nodes,
            targetPackage = "com.game.minimized",
        )

        assertEquals(emptyList<String>(), candidates)
    }

    @Test
    fun parseLatencyDump_filtersPendingAndZeroFrames() {
        val rawDump = """
            16666667
            0	0	0
            10098404077166  10098430900908  10098361230524
            10098420695562  10098447319370  10098379004908
            10098437313958  9223372036854775807  10098392619755
        """.trimIndent()

        val parsed = SurfaceFlingerParser.parseLatencyDump(rawDump)

        assertNotNull(parsed)
        assertEquals(16_666_667L, parsed?.refreshPeriodNs)
        assertEquals(listOf(10098430900908L, 10098447319370L), parsed?.presentTimestampsNs)
    }

    @Test
    fun computeLatencyFps_reportsExact60FpsWithoutOvershootOn60Hz() {
        val periodNs = 16_666_667L
        val baseNs = 10_000_000_000_000L
        val allFrames = (0..120).map { i -> baseNs + i * periodNs }
        val prevState = LayerLatencyState(
            lastPresentNs = allFrames[59],
            lastPollMonoNs = allFrames[59] + 5_000_000L,
            wasActive = true,
        )

        // Even if 61 new frames arrive because the poll woke up 17ms late, exact ns math yields 60 FPS.
        val result = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, allFrames),
            previousState = prevState,
            nowPollMonoNs = allFrames[120] + 5_000_000L,
        )

        assertEquals(60, result?.fps?.roundToInt())
    }

    @Test
    fun computeLatencyFps_reportsExact120FpsWithout125OvershootOn120Hz() {
        val periodNs = 8_333_333L
        val baseNs = 20_000_000_000_000L
        val ringBuffer = (0 until 127).map { i -> baseNs + i * periodNs }
        val prevState = LayerLatencyState(
            lastPresentNs = ringBuffer[6],
            lastPollMonoNs = ringBuffer[6] + 2_000_000L,
            wasActive = true,
        )

        val result = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, ringBuffer),
            previousState = prevState,
            nowPollMonoNs = ringBuffer.last() + 2_000_000L,
        )

        assertEquals(120, result?.fps?.roundToInt())
    }

    @Test
    fun computeLatencyFps_handlesRingBufferWraparoundAt144Hz() {
        val periodNs = 6_944_444L
        val baseNs = 30_000_000_000_000L
        val prevLastPresentNs = baseNs - 20 * periodNs
        val ringBuffer = (0 until 127).map { i -> baseNs + i * periodNs }
        val prevState = LayerLatencyState(
            lastPresentNs = prevLastPresentNs,
            lastPollMonoNs = prevLastPresentNs + 2_000_000L,
            wasActive = true,
        )

        val result = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, ringBuffer),
            previousState = prevState,
            nowPollMonoNs = ringBuffer.last() + 2_000_000L,
        )

        assertEquals(144, result?.fps?.roundToInt())
    }

    @Test
    fun computeLatencyFps_reportsZeroWhenStaticAndPartialCountForShortBurst() {
        val periodNs = 8_333_333L
        val baseNs = 40_000_000_000_000L
        val oldFrames = (0 until 100).map { i -> baseNs + i * periodNs }
        val idleState = LayerLatencyState(
            lastPresentNs = oldFrames.last(),
            lastPollMonoNs = oldFrames.last() + 1_000_000_000L,
            wasActive = false,
        )

        // Static screen: ring buffer still holds 100 old frames, zero new frames -> 0 FPS.
        val staticResult = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, oldFrames),
            previousState = idleState,
            nowPollMonoNs = idleState.lastPollMonoNs + 1_000_000_000L,
        )
        assertEquals(0, staticResult?.fps?.roundToInt())

        // User flicks for 200ms (24 frames at 120Hz) inside a 1s window -> 24 FPS.
        val burstStartNs = idleState.lastPollMonoNs + 800_000_000L
        val burstFrames = oldFrames + (0 until 24).map { i -> burstStartNs + i * periodNs }
        val burstResult = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, burstFrames),
            previousState = staticResult!!.nextState,
            nowPollMonoNs = staticResult.nextState.lastPollMonoNs + 1_000_000_000L,
        )
        assertEquals(24, burstResult?.fps?.roundToInt())
    }

    @Test
    fun computeLatencyFps_doesNotInflate60FpsGameWhenPreviousPollWasSlowOnResume() {
        // Reproduces returning to a 60 FPS-locked game on a 120 Hz screen when poll 1 finishes
        // 350ms after its last frame, leaving only a 650ms pollDeltaNs while 57 frames span 950ms.
        val refreshPeriod120HzNs = 8_333_333L
        val framePeriod60FpsNs = 16_666_667L
        val baseNs = 50_000_000_000_000L
        val frames = (0..60).map { i -> baseNs + i * framePeriod60FpsNs }

        val prevState = LayerLatencyState(
            lastPresentNs = frames[3], // t = 50ms
            lastPollMonoNs = frames[3] + 350_000_000L, // poll 1 finished 350ms late
            wasActive = true,
        )

        // Poll 2 arrives 650ms after poll 1 finished, capturing 57 frames spanning 950ms -> exact 60 FPS (NOT 88/74 FPS).
        val result = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(refreshPeriod120HzNs, frames),
            previousState = prevState,
            nowPollMonoNs = prevState.lastPollMonoNs + 650_000_000L,
        )

        assertEquals(60, result?.fps?.roundToInt())
    }

    @Test
    fun isPrimaryContentLayer_distinguishesGameVideoLayersFromWindowUiLayers() {
        assertEquals(true, SurfaceFlingerParser.isPrimaryContentLayer("[BBQ] TTPS-Player-5#121299#121300"))
        assertEquals(
            true,
            SurfaceFlingerParser.isPrimaryContentLayer("24a581 SurfaceView[com.game/MainActivity](BLAST)#2608"),
        )
        assertEquals(
            false,
            SurfaceFlingerParser.isPrimaryContentLayer("VRI-com.game/com.game.MainActivity#2600"),
        )
    }

    @Test
    fun selectCandidateLayersFromNodes_ignoresChildrenUnderDetachedAncestorAndNegativeParentId() {
        val rawList = """
            RequestedLayerState{ActivityRecord{abc u0 com.game.bg/com.game.bg.MainActivity t10}#100 parentId=0}
            RequestedLayerState{538b2a8 com.game.bg/com.game.bg.MainActivity#101 parentId=100}
            RequestedLayerState{VRI-com.game.bg/com.game.bg.MainActivity#102 parentId=101}
            RequestedLayerState{24a581 SurfaceView[com.game.bg/com.game.bg.MainActivity](BLAST)#103 parentId=102}
            RequestedLayerState{VRI-com.game.neg/com.game.neg.MainActivity#200 parentId=-1 relativeParentId=-1 z=0}
            RequestedLayerState{SurfaceView[com.game.neg/com.game.neg.MainActivity](BLAST)#201 parentId=200}
        """.trimIndent()

        val nodes = SurfaceFlingerParser.parseLayerNodes(rawList)
        assertEquals(
            "VRI-com.game.neg/com.game.neg.MainActivity#200",
            nodes.firstOrNull { it.id == 200L }?.name,
        )
        assertEquals(-1L, nodes.firstOrNull { it.id == 200L }?.parentId)

        assertEquals(
            emptyList<String>(),
            SurfaceFlingerParser.selectCandidateLayersFromNodes(nodes, "com.game.bg"),
        )
        assertEquals(
            emptyList<String>(),
            SurfaceFlingerParser.selectCandidateLayersFromNodes(nodes, "com.game.neg"),
        )
    }

    @Test
    fun selectCandidateLayersFromNodes_handlesCyclicParentIdsWithoutHanging() {
        val nodes = listOf(
            com.stride.monitor.data.source.SurfaceFlingerLayerNode(
                name = "VRI-com.game.cycle/com.game.cycle.MainActivity#1",
                id = 1L,
                parentId = 2L,
            ),
            com.stride.monitor.data.source.SurfaceFlingerLayerNode(
                name = "Bounds for - com.game.cycle/com.game.cycle.MainActivity#2",
                id = 2L,
                parentId = 1L,
            ),
        )

        val candidates = SurfaceFlingerParser.selectCandidateLayersFromNodes(nodes, "com.game.cycle")
        assertEquals(listOf("VRI-com.game.cycle/com.game.cycle.MainActivity#1"), candidates)
    }

    @Test
    fun packageMatching_avoidsPrefixSubstringCollisionsInListAndTimestats() {
        val rawList = """
            RequestedLayerState{VRI-com.example.app.pro/com.example.app.pro.MainActivity#100 parentId=99}
            RequestedLayerState{VRI-com.example.app2/com.example.app2.MainActivity#101 parentId=99}
        """.trimIndent()
        val nodes = SurfaceFlingerParser.parseLayerNodes(rawList)
        assertEquals(
            emptyList<String>(),
            SurfaceFlingerParser.selectCandidateLayersFromNodes(nodes, "com.example.app"),
        )

        val timestats = """
            layerName = SurfaceView[com.example.app.pro/MainActivity](BLAST)#10
            packageName = com.example.app.pro
            totalFrames = 60
            averageFPS = 60.0
        """.trimIndent()
        assertNull(SurfaceFlingerParser.parseBestLayerStats(timestats, "com.example.app"))
    }

    @Test
    fun parseFocusedPackage_prefersDefaultDisplayOverSecondaryDisplay() {
        val multiDisplayDump = """
            WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
              Display: mDisplayId=0
                mCurrentFocus=null
                mFocusedApp=ActivityRecord{9f8e7d6 u0 com.game.primary/.MainActivity t12}
              Display: mDisplayId=2
                mCurrentFocus=Window{a1b2c3d u0 com.virtual.display/.MirrorActivity}
                mFocusedApp=ActivityRecord{1a2b3c4 u0 com.virtual.display/.MirrorActivity t99}
        """.trimIndent()

        assertEquals("com.game.primary", SurfaceFlingerParser.parseFocusedPackage(multiDisplayDump))
    }

    @Test
    fun computeLatencyFps_doesNotInflateShortBurstAfterBufferResetAsWraparound() {
        val periodNs = 8_333_333L
        val baseNs = 60_000_000_000_000L
        val prevState = LayerLatencyState(
            lastPresentNs = baseNs,
            lastPollMonoNs = baseNs + 2_000_000L,
            wasActive = true,
        )
        // Layer buffer reset: only 3 new frames (spanning 16.7ms) over a 1.0s poll window.
        val resetFrames = listOf(
            baseNs + 500_000_000L,
            baseNs + 500_000_000L + periodNs,
            baseNs + 500_000_000L + periodNs * 2L,
        )

        val result = SurfaceFlingerParser.computeLatencyFps(
            data = SurfaceFlingerLatencyData(periodNs, resetFrames),
            previousState = prevState,
            nowPollMonoNs = prevState.lastPollMonoNs + 1_000_000_000L,
        )

        assertEquals(3, result?.fps?.roundToInt())
    }

    @Test
    fun latencyScanHelpers_shortCircuitAfterActivePrimaryAndClassifyContainers() {
        val dummyState = LayerLatencyState(lastPresentNs = 1L, lastPollMonoNs = 1L, wasActive = true)
        val activePrimary = LatencyFpsResult(fps = 60.0, nextState = dummyState)
        val idlePrimary = LatencyFpsResult(fps = 0.0, nextState = dummyState)

        assertTrue(
            ShizukuSurfaceComposerDataSource.shouldShortCircuitFallbackLayers(
                bestPrimaryResult = activePrimary,
                hasNewPrimaryContentLayer = false,
            ),
        )
        assertTrue(
            ShizukuSurfaceComposerDataSource.shouldShortCircuitFallbackLayers(
                bestPrimaryResult = idlePrimary,
                hasNewPrimaryContentLayer = true,
            ),
        )
        assertFalse(
            ShizukuSurfaceComposerDataSource.shouldShortCircuitFallbackLayers(
                bestPrimaryResult = idlePrimary,
                hasNewPrimaryContentLayer = false,
            ),
        )
        assertFalse(
            ShizukuSurfaceComposerDataSource.shouldShortCircuitFallbackLayers(
                bestPrimaryResult = null,
                hasNewPrimaryContentLayer = false,
            ),
        )

        assertFalse(
            ShizukuSurfaceComposerDataSource.isNonBufferContainerCandidate("[BBQ] TTPS-Player-5#121299#121300"),
        )
        assertFalse(
            ShizukuSurfaceComposerDataSource.isNonBufferContainerCandidate(
                "24a581 SurfaceView[com.game/MainActivity](BLAST)#2608",
            ),
        )
        assertFalse(
            ShizukuSurfaceComposerDataSource.isNonBufferContainerCandidate(
                "VRI-com.game/com.game.MainActivity#2600",
            ),
        )
        assertTrue(
            ShizukuSurfaceComposerDataSource.isNonBufferContainerCandidate(
                "538b2a8 com.game/com.game.MainActivity#2599",
            ),
        )
        assertTrue(
            ShizukuSurfaceComposerDataSource.isNonBufferContainerCandidate(
                "24a581 SurfaceView[com.game/MainActivity]#2607",
            ),
        )
    }
}
