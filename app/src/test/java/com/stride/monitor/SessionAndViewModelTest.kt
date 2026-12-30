package com.stride.monitor

import com.stride.monitor.data.repository.DefaultSessionRepository
import com.stride.monitor.data.repository.SessionRepository
import com.stride.monitor.domain.model.RecordingSessionDetail
import com.stride.monitor.domain.model.SessionSummary
import com.stride.monitor.domain.model.TelemetrySample
import com.stride.monitor.domain.model.sortedByTimestampIfNeeded
import com.stride.monitor.ui.detail.SessionDetailUiState
import com.stride.monitor.ui.detail.SessionDetailViewModel
import com.stride.monitor.ui.history.HistorySortOption
import com.stride.monitor.ui.history.HistoryUiState
import com.stride.monitor.ui.history.HistoryViewModel
import com.stride.monitor.ui.history.computeVisiblePageNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionAndViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun buildSessionEntity_returnsNullForEmptySamples() {
        assertNull(DefaultSessionRepository.buildSessionEntity(emptyList()))
    }

    @Test
    fun buildSessionEntity_aggregatesStatsAndPrimaryAppCorrectly() {
        val samples = listOf(
            TelemetrySample(2_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 36.0f, foregroundApp = "com.game.a"),
            TelemetrySample(1_000L, fps = 30, batteryPercent = 81, batteryTempCelsius = 34.5f, foregroundApp = "com.launcher"),
            TelemetrySample(3_000L, fps = 60, batteryPercent = 79, batteryTempCelsius = null, foregroundApp = "com.game.a"),
        )

        val entity = DefaultSessionRepository.buildSessionEntity(samples)!!

        assertEquals(1_000L, entity.startedAtMillis)
        assertEquals(3_000L, entity.endedAtMillis)
        assertEquals(3, entity.sampleCount)
        assertEquals(30, entity.minFps)
        assertEquals(60, entity.maxFps)
        assertEquals(50.0f, entity.avgFps, 0.01f)
        assertEquals(34.5f, entity.minTempCelsius ?: 0f, 0.01f)
        assertEquals(36.0f, entity.maxTempCelsius ?: 0f, 0.01f)
        assertEquals(81, entity.startBatteryPercent)
        assertEquals(79, entity.endBatteryPercent)
        assertEquals("com.game.a", entity.primaryApp)
    }

    @Test
    fun buildSessionEntity_prefersActiveAppOverInBackgroundForPrimaryApp() {
        val samples = listOf(
            TelemetrySample(1_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 36f, foregroundApp = "com.game.pinned"),
            TelemetrySample(2_000L, fps = 0, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP),
            TelemetrySample(3_000L, fps = 0, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP),
            TelemetrySample(4_000L, fps = 0, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = RecordingSessionDetail.IN_BACKGROUND_APP),
        )

        val entity = DefaultSessionRepository.buildSessionEntity(samples)!!
        assertEquals("com.game.pinned", entity.primaryApp)

        val detail = RecordingSessionDetail(
            summary = SessionSummary(
                id = 1L,
                startedAtMillis = 1_000L,
                endedAtMillis = 4_000L,
                sampleCount = 4,
                avgFps = entity.avgFps,
                minFps = entity.minFps,
                maxFps = entity.maxFps,
                minTempCelsius = entity.minTempCelsius,
                maxTempCelsius = entity.maxTempCelsius,
                startBatteryPercent = entity.startBatteryPercent,
                endBatteryPercent = entity.endBatteryPercent,
                primaryApp = entity.primaryApp,
            ),
            samples = samples,
        )

        val breakdown = detail.appBreakdown.associateBy { it.appName }
        assertEquals(2, breakdown.size)
        assertTrue(breakdown.containsKey("com.game.pinned"))
        assertTrue(breakdown.containsKey(RecordingSessionDetail.IN_BACKGROUND_APP))
        assertEquals(500L, breakdown["com.game.pinned"]?.durationMillis)
        assertEquals(2_500L, breakdown[RecordingSessionDetail.IN_BACKGROUND_APP]?.durationMillis)
    }

    @Test
    fun historyViewModel_emitsEmptyThenContentAndDeletesSession() = runTest {
        val fakeRepo = FakeSessionRepository()
        val viewModel = HistoryViewModel(fakeRepo)

        val initialEmpty = viewModel.uiState.first { it is HistoryUiState.Empty }
        assertEquals(HistoryUiState.Empty, initialEmpty)

        val sessionId = fakeRepo.saveSession(
            listOf(
                TelemetrySample(1_000L, 60, 90, 35.0f, "com.example.app"),
                TelemetrySample(2_000L, 58, 90, 35.5f, "com.example.app"),
            ),
        )!!

        val contentState = viewModel.uiState.first { it is HistoryUiState.Content } as HistoryUiState.Content
        assertEquals(1, contentState.pageSessions.size)
        assertEquals(1, contentState.totalSessionCount)

        viewModel.deleteSession(sessionId)
        val afterDelete = viewModel.uiState.first { it is HistoryUiState.Empty }
        assertEquals(HistoryUiState.Empty, afterDelete)
    }

    @Test
    fun historyViewModel_reactsToPageSizeSettingAndResetsToPageOne() = runTest {
        val fakeRepo = FakeSessionRepository()
        repeat(15) { idx ->
            val t = (idx + 1) * 10_000L
            fakeRepo.saveSession(
                listOf(
                    TelemetrySample(t, 60, 90, 35.0f, "com.example.app"),
                    TelemetrySample(t + 1_000L, 58, 90, 35.2f, "com.example.app"),
                ),
            )
        }
        val pageSizeFlow = MutableStateFlow(5)
        val viewModel = HistoryViewModel(
            sessionRepository = fakeRepo,
            pageSizeFlow = pageSizeFlow,
        )

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }

        val initial = viewModel.uiState.first { it is HistoryUiState.Content } as HistoryUiState.Content
        assertEquals(5, initial.pageSize)
        assertEquals(3, initial.totalPages)
        assertEquals(1, initial.currentPage)
        assertEquals(5, initial.pageSessions.size)

        // Jump to page 3 under pageSize = 5.
        viewModel.goToPage(3)
        val page3 = viewModel.uiState.first {
            it is HistoryUiState.Content && it.currentPage == 3
        } as HistoryUiState.Content
        assertEquals(11, page3.pageStartIndex)
        assertEquals(15, page3.pageEndIndex)

        // Change page size to 10 -> re-paginates to 2 pages and resets to page 1.
        pageSizeFlow.value = 10
        val resized = viewModel.uiState.first {
            it is HistoryUiState.Content && it.pageSize == 10
        } as HistoryUiState.Content
        assertEquals(2, resized.totalPages)
        assertEquals(1, resized.currentPage)
        assertEquals(10, resized.pageSessions.size)

        // Switching back to 5 stays on page 1 instead of jumping back to old page 3.
        pageSizeFlow.value = 5
        val switchedBack = viewModel.uiState.first {
            it is HistoryUiState.Content && it.pageSize == 5
        } as HistoryUiState.Content
        assertEquals(3, switchedBack.totalPages)
        assertEquals(1, switchedBack.currentPage)

        collectJob.cancel()
    }

    @Test
    fun historyViewModel_preLoadGoToPageStillResetsWhenPageSizeChanges() = runTest {
        val fakeRepo = FakeSessionRepository()
        repeat(15) { idx ->
            val t = (idx + 1) * 10_000L
            fakeRepo.saveSession(
                listOf(
                    TelemetrySample(t, 60, 90, 35.0f, "com.example.app"),
                    TelemetrySample(t + 1_000L, 58, 90, 35.2f, "com.example.app"),
                ),
            )
        }
        val pageSizeFlow = MutableStateFlow(5)
        val viewModel = HistoryViewModel(
            sessionRepository = fakeRepo,
            pageSizeFlow = pageSizeFlow,
        )

        // Call goToPage(2) before the first Content emission completes.
        viewModel.goToPage(2)

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }

        val initialPage2 = viewModel.uiState.first { it is HistoryUiState.Content } as HistoryUiState.Content
        assertEquals(5, initialPage2.pageSize)
        assertEquals(2, initialPage2.currentPage)

        // Changing pageSize afterward still resets cleanly to page 1.
        pageSizeFlow.value = 10
        val resized = viewModel.uiState.first {
            it is HistoryUiState.Content && it.pageSize == 10
        } as HistoryUiState.Content
        assertEquals(1, resized.currentPage)
        assertEquals(2, resized.totalPages)

        collectJob.cancel()
    }

    @Test
    fun historyBuildUiState_filtersSortsPaginatesAndClampsCleanly() {
        val sessions = (1..25).map { idx ->
            val app = if (idx % 3 == 0) "com.app.beta" else "com.app.alpha"
            val durationMs = idx * 60_000L
            SessionSummary(
                id = idx.toLong(),
                startedAtMillis = idx * 1_000_000L,
                endedAtMillis = idx * 1_000_000L + durationMs,
                sampleCount = idx * 60,
                avgFps = (61 - idx).toFloat(),
                minFps = 30,
                maxFps = 60,
                minTempCelsius = 34f,
                maxTempCelsius = 38f,
                startBatteryPercent = 90,
                endBatteryPercent = 85,
                primaryApp = app,
            )
        }

        // Default NEWEST, page 1 of 3 (10 per page)
        val page1 = HistoryViewModel.buildHistoryUiState(
            allSessions = sessions,
            selectedAppFilter = null,
            sortOption = HistorySortOption.NEWEST,
            requestedPage = 1,
            pageSize = 10,
        ) as HistoryUiState.Content
        assertEquals(25, page1.totalSessionCount)
        assertEquals(3, page1.totalPages)
        assertEquals(1, page1.currentPage)
        assertEquals(1, page1.pageStartIndex)
        assertEquals(10, page1.pageEndIndex)
        assertEquals(25L, page1.pageSessions.first().id)

        // Page 3 (last page) has the 5 oldest sessions; out-of-range page 99 clamps to 3.
        val lastPage = HistoryViewModel.buildHistoryUiState(
            allSessions = sessions,
            selectedAppFilter = null,
            sortOption = HistorySortOption.NEWEST,
            requestedPage = 99,
            pageSize = 10,
        ) as HistoryUiState.Content
        assertEquals(3, lastPage.currentPage)
        assertEquals(5, lastPage.pageSessions.size)
        assertEquals(21, lastPage.pageStartIndex)
        assertEquals(25, lastPage.pageEndIndex)
        assertEquals(1L, lastPage.pageSessions.last().id)

        // Sort OLDEST puts id=1 first on page 1.
        val oldest = HistoryViewModel.buildHistoryUiState(
            allSessions = sessions,
            selectedAppFilter = null,
            sortOption = HistorySortOption.OLDEST,
            requestedPage = 1,
            pageSize = 10,
        ) as HistoryUiState.Content
        assertEquals(1L, oldest.pageSessions.first().id)

        // Sort LONGEST puts id=25 first; LOWEST_FPS puts id=25 (36 FPS) first.
        val longest = HistoryViewModel.buildHistoryUiState(
            allSessions = sessions,
            selectedAppFilter = null,
            sortOption = HistorySortOption.LONGEST,
            requestedPage = 1,
            pageSize = 10,
        ) as HistoryUiState.Content
        assertEquals(25L, longest.pageSessions.first().id)

        // Filter to com.app.beta (8 sessions: 3,6,9,12,15,18,21,24) -> 1 page of 8.
        val betaOnly = HistoryViewModel.buildHistoryUiState(
            allSessions = sessions,
            selectedAppFilter = "com.app.beta",
            sortOption = HistorySortOption.NEWEST,
            requestedPage = 1,
            pageSize = 10,
        ) as HistoryUiState.Content
        assertEquals(25, betaOnly.totalSessionCount)
        assertEquals(8, betaOnly.filteredSessionCount)
        assertEquals(1, betaOnly.totalPages)
        assertTrue(betaOnly.pageSessions.all { it.primaryApp == "com.app.beta" })

        // Visible page windowing stays centered and bounded at 5 entries.
        assertEquals(listOf(1, 2, 3, 4, 5), computeVisiblePageNumbers(1, 10))
        assertEquals(listOf(3, 4, 5, 6, 7), computeVisiblePageNumbers(5, 10))
        assertEquals(listOf(6, 7, 8, 9, 10), computeVisiblePageNumbers(10, 10))
        assertEquals(listOf(1, 2, 3), computeVisiblePageNumbers(2, 3))
    }

    @Test
    fun appBreakdown_computesElapsedDurationAcrossNonOneSecondIntervals() {
        // Unsorted input with uneven gaps:
        // t=1s (A) --[4s]--> t=5s (A) --[2s]--> t=7s (B) --[2s]--> t=9s (B)
        // Expected: A = 4s + 1s = 5s (62.5%), B = 1s + 2s = 3s (37.5%), total = 8s.
        val samples = listOf(
            TelemetrySample(7_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = "com.app.b"),
            TelemetrySample(1_000L, fps = 60, batteryPercent = 81, batteryTempCelsius = 35f, foregroundApp = "com.app.a"),
            TelemetrySample(9_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = "com.app.b"),
            TelemetrySample(5_000L, fps = 60, batteryPercent = 80, batteryTempCelsius = 35f, foregroundApp = "com.app.a"),
        )
        val summary = SessionSummary(
            id = 1L,
            startedAtMillis = 1_000L,
            endedAtMillis = 9_000L,
            sampleCount = 4,
            avgFps = 60f,
            minFps = 60,
            maxFps = 60,
            minTempCelsius = 35f,
            maxTempCelsius = 35f,
            startBatteryPercent = 81,
            endBatteryPercent = 80,
            primaryApp = "com.app.a",
        )

        val breakdown = RecordingSessionDetail(summary, samples).appBreakdown

        assertEquals(2, breakdown.size)
        assertEquals("com.app.a", breakdown[0].appName)
        assertEquals(2, breakdown[0].sampleCount)
        assertEquals(5_000L, breakdown[0].durationMillis)
        assertEquals(0.625f, breakdown[0].fraction, 0.001f)

        assertEquals("com.app.b", breakdown[1].appName)
        assertEquals(2, breakdown[1].sampleCount)
        assertEquals(3_000L, breakdown[1].durationMillis)
        assertEquals(0.375f, breakdown[1].fraction, 0.001f)
        assertEquals(summary.durationMillis, breakdown.sumOf { it.durationMillis })
    }

    @Test
    fun appBreakdown_handlesSingleSampleSessionGracefully() {
        val sample = TelemetrySample(5_000L, fps = 60, batteryPercent = 90, batteryTempCelsius = 34f, foregroundApp = "com.solo")
        val summary = SessionSummary(
            id = 2L,
            startedAtMillis = 5_000L,
            endedAtMillis = 5_000L,
            sampleCount = 1,
            avgFps = 60f,
            minFps = 60,
            maxFps = 60,
            minTempCelsius = 34f,
            maxTempCelsius = 34f,
            startBatteryPercent = 90,
            endBatteryPercent = 90,
            primaryApp = "com.solo",
        )

        val breakdown = RecordingSessionDetail(summary, listOf(sample)).appBreakdown

        assertEquals(1, breakdown.size)
        assertEquals("com.solo", breakdown.single().appName)
        assertEquals(1, breakdown.single().sampleCount)
        assertEquals(0L, breakdown.single().durationMillis)
        assertEquals(1.0f, breakdown.single().fraction, 0.001f)
    }

    @Test
    fun sessionDetailViewModel_toggleAppFilterComputesFilteredAppDataOffMain() = runTest {
        val fakeRepo = FakeSessionRepository()
        val sessionId = fakeRepo.saveSession(
            listOf(
                TelemetrySample(1_000L, 60, 90, 35.0f, "com.game.one"),
                TelemetrySample(2_000L, 58, 90, 35.5f, "com.game.one"),
                TelemetrySample(3_000L, 30, 89, 36.0f, "com.launcher"),
            ),
        )!!
        val viewModel = SessionDetailViewModel(
            sessionId = sessionId,
            sessionRepository = fakeRepo,
        )

        val initial = viewModel.uiState.first { it is SessionDetailUiState.Content } as SessionDetailUiState.Content
        assertNull(initial.selectedAppFilter)
        assertNull(initial.filteredAppData)

        viewModel.toggleAppFilter("com.game.one")
        val filtered = viewModel.uiState.first {
            it is SessionDetailUiState.Content && it.selectedAppFilter == "com.game.one"
        } as SessionDetailUiState.Content
        assertEquals(2, filtered.filteredAppData?.sampleCount)
        assertEquals("58", filtered.filteredAppData?.fpsSeries?.minLabel)

        viewModel.toggleAppFilter("com.game.one")
        val cleared = viewModel.uiState.first {
            it is SessionDetailUiState.Content && it.selectedAppFilter == null
        } as SessionDetailUiState.Content
        assertNull(cleared.filteredAppData)
    }

    @Test
    fun sessionDetailViewModel_deleteSessionSuppressesNotFoundFlashAndCallsOnDeleted() = runTest {
        val fakeRepo = FakeSessionRepository()
        val sessionId = fakeRepo.saveSession(
            listOf(
                TelemetrySample(1_000L, 60, 90, 35.0f, "com.game.one"),
                TelemetrySample(2_000L, 59, 90, 35.2f, "com.game.one"),
            ),
        )!!
        val viewModel = SessionDetailViewModel(
            sessionId = sessionId,
            sessionRepository = fakeRepo,
        )

        val observedStates = mutableListOf<SessionDetailUiState>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { observedStates.add(it) }
        }

        // Wait for initial Content state emitted via Dispatchers.Default.
        viewModel.uiState.first { it is SessionDetailUiState.Content }

        var onDeletedCalled = false
        viewModel.deleteSession { onDeletedCalled = true }
        advanceUntilIdle()

        assertTrue(onDeletedCalled)
        assertNull(fakeRepo.observeSessionDetail(sessionId).first())
        assertFalse(observedStates.any { it is SessionDetailUiState.NotFound })
        assertTrue(viewModel.uiState.value is SessionDetailUiState.Content)

        collectJob.cancel()
    }

    @Test
    fun sortedByTimestampIfNeeded_avoidsCopyWhenOrderedAndSortsWhenOutOfOrder() {
        val ordered = listOf(
            TelemetrySample(1_000L, 60, 90, 35f, "com.app"),
            TelemetrySample(2_000L, 60, 90, 35f, "com.app"),
            TelemetrySample(2_000L, 58, 90, 35f, "com.app"),
        )
        assertSame(ordered, ordered.sortedByTimestampIfNeeded())

        val unsorted = listOf(ordered[2], ordered[0], ordered[1])
        val sorted = unsorted.sortedByTimestampIfNeeded()
        assertEquals(listOf(1_000L, 2_000L, 2_000L), sorted.map { it.timestampMillis })
    }
}

private class FakeSessionRepository : SessionRepository {
    private data class StoredSession(
        val summary: SessionSummary,
        val samples: List<TelemetrySample>,
        val isInProgress: Boolean,
    )

    private var nextId = 1L
    private val sessions = MutableStateFlow<List<StoredSession>>(emptyList())

    override fun observeSessions(): Flow<List<SessionSummary>> =
        sessions.map { list -> list.filterNot { it.isInProgress }.map { it.summary } }

    override fun observeSessionDetail(sessionId: Long): Flow<RecordingSessionDetail?> =
        sessions.map { list ->
            list.firstOrNull { it.summary.id == sessionId }
                ?.let { RecordingSessionDetail(it.summary, it.samples) }
        }

    override suspend fun saveSession(samples: List<TelemetrySample>): Long? {
        val entity = DefaultSessionRepository.buildSessionEntity(samples) ?: return null
        val id = nextId++
        val summary = SessionSummary(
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
        val existing = sessions.value.firstOrNull { it.summary.id == sessionId } ?: return null
        val allSamples = existing.samples + trailingSamples
        val entity = DefaultSessionRepository.buildSessionEntity(allSamples, sessionId = sessionId)
        if (entity == null) {
            deleteSession(sessionId)
            return null
        }
        val finalizedSummary = SessionSummary(
            id = sessionId,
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
        sessions.value = sessions.value.map { stored ->
            if (stored.summary.id == sessionId) {
                StoredSession(finalizedSummary, allSamples.sortedBy { it.timestampMillis }, isInProgress = false)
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
}
