package com.stride.monitor.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.stride.monitor.di.AppContainer
import com.stride.monitor.ui.dashboard.DashboardRoute
import com.stride.monitor.ui.dashboard.DashboardViewModel
import com.stride.monitor.ui.detail.SessionDetailRoute
import com.stride.monitor.ui.detail.SessionDetailViewModel
import com.stride.monitor.ui.history.HistoryRoute
import com.stride.monitor.ui.history.HistoryViewModel
import com.stride.monitor.ui.settings.SettingsRoute
import com.stride.monitor.ui.settings.SettingsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private object Routes {
    const val MAIN = "main"
    const val SESSION_DETAIL = "session_detail/{sessionId}"

    fun sessionDetail(sessionId: Long) = "session_detail/$sessionId"
}

private enum class TopLevelDestination(
    val label: String,
    val topBarTitle: String,
    val icon: ImageVector,
) {
    DASHBOARD(
        label = "Live",
        topBarTitle = "Stride",
        icon = Icons.Rounded.Speed,
    ),
    HISTORY(
        label = "History",
        topBarTitle = "History",
        icon = Icons.Rounded.History,
    ),
    SETTINGS(
        label = "Settings",
        topBarTitle = "Settings",
        icon = Icons.Rounded.Tune,
    ),
}

private const val DETAIL_TRANSITION_MS = 260
private const val TAB_EXIT_MS = 75
private const val TAB_ENTER_MS = 150
private const val TAB_ENTER_DELAY_MS = 45
private const val BACK_COMPLETE_EXIT_MS = 140

@Composable
fun StrideApp(
    appContainer: AppContainer,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPinnedApp: (String?) -> Unit,
    onRequestShizukuPermission: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val isMainCurrent = backStackEntry?.destination?.route == Routes.MAIN

    var selectedTab by rememberSaveable { mutableStateOf(TopLevelDestination.DASHBOARD) }
    val dashboardScrollState = rememberScrollState()
    val historyListState = rememberLazyListState()
    val settingsScrollState = rememberScrollState()

    NavHost(
        navController = navController,
        startDestination = Routes.MAIN,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        enterTransition = {
            slideInHorizontally(
                animationSpec = tween(DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                initialOffsetX = { it },
            )
        },
        exitTransition = {
            slideOutHorizontally(
                animationSpec = tween(DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                targetOffsetX = { -it / 5 },
            ) + fadeOut(
                animationSpec = tween(DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                targetAlpha = 0.86f,
            )
        },
        popEnterTransition = {
            slideInHorizontally(
                animationSpec = tween(DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                initialOffsetX = { -it / 5 },
            ) + fadeIn(
                animationSpec = tween(DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                initialAlpha = 0.86f,
            )
        },
        popExitTransition = {
            // Keep popping detail screen 100% opaque so slow predictive back drags cleanly
            // peel it aside without double-exposure ghosting over History.
            slideOutHorizontally(
                animationSpec = tween(DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                targetOffsetX = { it },
            )
        },
    ) {
        composable(route = Routes.MAIN) { entry ->
            val dashboardViewModel: DashboardViewModel = viewModel(
                viewModelStoreOwner = entry,
                factory = DashboardViewModel.provideFactory(
                    telemetryRepository = appContainer.telemetryRepository,
                    settingsRepository = appContainer.settingsRepository,
                    deviceInfoDataSource = appContainer.deviceInfoDataSource,
                    installedAppsDataSource = appContainer.installedAppsDataSource,
                ),
            )
            val historyViewModel: HistoryViewModel = viewModel(
                viewModelStoreOwner = entry,
                factory = HistoryViewModel.provideFactory(
                    sessionRepository = appContainer.sessionRepository,
                    settingsRepository = appContainer.settingsRepository,
                ),
            )
            val settingsViewModel: SettingsViewModel = viewModel(
                viewModelStoreOwner = entry,
                factory = SettingsViewModel.provideFactory(
                    settingsRepository = appContainer.settingsRepository,
                ),
            )

            MainTabsShell(
                selectedTab = selectedTab,
                isMainCurrent = isMainCurrent,
                onSelectTab = { tab -> selectedTab = tab },
                dashboardViewModel = dashboardViewModel,
                historyViewModel = historyViewModel,
                settingsViewModel = settingsViewModel,
                dashboardScrollState = dashboardScrollState,
                historyListState = historyListState,
                settingsScrollState = settingsScrollState,
                onToggleOverlay = onToggleOverlay,
                onToggleOverlayLock = onToggleOverlayLock,
                onToggleRecording = onToggleRecording,
                onSelectPinnedApp = onSelectPinnedApp,
                onRequestShizukuPermission = onRequestShizukuPermission,
                onSessionClick = { sessionId ->
                    navController.navigate(Routes.sessionDetail(sessionId))
                },
            )
        }

        composable(
            route = Routes.SESSION_DETAIL,
            arguments = listOf(
                navArgument("sessionId") { type = NavType.LongType },
            ),
        ) { entry ->
            val sessionId = entry.arguments?.getLong("sessionId") ?: -1L
            val detailViewModel: SessionDetailViewModel = viewModel(
                viewModelStoreOwner = entry,
                factory = SessionDetailViewModel.provideFactory(
                    sessionId = sessionId,
                    sessionRepository = appContainer.sessionRepository,
                    settingsRepository = appContainer.settingsRepository,
                ),
            )
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
                shadowElevation = 12.dp,
            ) {
                SessionDetailRoute(
                    viewModel = detailViewModel,
                    onNavigateBack = { navController.popBackStack() },
                )
            }
        }
    }
}

@Composable
private fun MainTabsShell(
    selectedTab: TopLevelDestination,
    isMainCurrent: Boolean,
    onSelectTab: (TopLevelDestination) -> Unit,
    dashboardViewModel: DashboardViewModel,
    historyViewModel: HistoryViewModel,
    settingsViewModel: SettingsViewModel,
    dashboardScrollState: ScrollState,
    historyListState: LazyListState,
    settingsScrollState: ScrollState,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPinnedApp: (String?) -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onSessionClick: (Long) -> Unit,
) {
    val backEventState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    val backProgress = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val latestSelectedTab by rememberUpdatedState(selectedTab)
    var lastSwipeEdge by remember { mutableIntStateOf(NavigationEvent.EDGE_LEFT) }
    var gestureOriginTab by remember { mutableStateOf<TopLevelDestination?>(null) }
    var isPeekingDashboard by remember { mutableStateOf(false) }
    var completingBackTransition by remember { mutableStateOf(false) }
    // Plain non-observable counter avoids backwards state writes inside transitionSpec.
    val zIndexHolder = remember { FloatArray(1) }

    val tabTransition = updateTransition(targetState = selectedTab, label = "MainTabTransition")
    val isDashboardInAnimatedContent =
        tabTransition.currentState == TopLevelDestination.DASHBOARD ||
            tabTransition.targetState == TopLevelDestination.DASHBOARD

    // Reset History scroll position when the user changes items-per-page in Settings.
    LaunchedEffect(settingsViewModel, historyListState) {
        settingsViewModel.uiState
            .map { it.settings.historyPageSize }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                historyListState.scrollToItem(0)
            }
    }

    // Drive predictive-back progress off Composition via Animatable read only inside graphicsLayer.
    LaunchedEffect(backEventState) {
        snapshotFlow { backEventState.transitionState }.collectLatest { state ->
            when (state) {
                is NavigationEventTransitionState.InProgress -> {
                    val activeTab = latestSelectedTab
                    if (activeTab != TopLevelDestination.DASHBOARD) {
                        completingBackTransition = false
                        gestureOriginTab = activeTab
                        isPeekingDashboard = true
                        lastSwipeEdge = state.latestEvent.swipeEdge
                        backProgress.snapTo(state.latestEvent.progress.coerceIn(0f, 1f))
                    }
                }
                is NavigationEventTransitionState.Idle -> {
                    if (!completingBackTransition && (backProgress.value > 0f || isPeekingDashboard)) {
                        backProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        )
                        gestureOriginTab = null
                        isPeekingDashboard = false
                    }
                }
            }
        }
    }

    LaunchedEffect(completingBackTransition) {
        if (completingBackTransition) {
            // Let AnimatedContent finish fading/scaling out the origin card from its
            // released predictive-back transform before clearing it.
            delay(BACK_COMPLETE_EXIT_MS.toLong() + 20L)
            backProgress.snapTo(0f)
            gestureOriginTab = null
            isPeekingDashboard = false
            completingBackTransition = false
        }
    }

    NavigationBackHandler(
        state = backEventState,
        isBackEnabled = isMainCurrent && selectedTab != TopLevelDestination.DASHBOARD,
        onBackCompleted = {
            completingBackTransition = true
            isPeekingDashboard = false
            onSelectTab(TopLevelDestination.DASHBOARD)
        },
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = selectedTab == destination
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            if (selectedTab != destination) {
                                completingBackTransition = false
                                isPeekingDashboard = false
                                gestureOriginTab = null
                                coroutineScope.launch { backProgress.snapTo(0f) }
                                onSelectTab(destination)
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = destination.label,
                            )
                        },
                        label = { Text(destination.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                    bottom = innerPadding.calculateBottomPadding(),
                ),
        ) {
            if (isPeekingDashboard && !isDashboardInAnimatedContent) {
                val peekScrollState = rememberScrollState(initial = dashboardScrollState.value)
                TabPageContainer(
                    title = TopLevelDestination.DASHBOARD.topBarTitle,
                    modifier = Modifier.graphicsLayer {
                        val p = backProgress.value
                        val scale = 0.96f + 0.04f * p
                        scaleX = scale
                        scaleY = scale
                        alpha = 0.85f + 0.15f * p
                    },
                ) {
                    DashboardRoute(
                        viewModel = dashboardViewModel,
                        onToggleOverlay = onToggleOverlay,
                        onToggleOverlayLock = onToggleOverlayLock,
                        onToggleRecording = onToggleRecording,
                        onSelectPinnedApp = onSelectPinnedApp,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        scrollState = peekScrollState,
                    )
                }
            }

            tabTransition.AnimatedContent(
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val isBackToDashboard =
                        completingBackTransition && targetState == TopLevelDestination.DASHBOARD
                    if (isBackToDashboard) {
                        val enter = fadeIn(
                            animationSpec = tween(BACK_COMPLETE_EXIT_MS, easing = LinearOutSlowInEasing),
                            initialAlpha = 0.92f,
                        ) + scaleIn(
                            animationSpec = tween(BACK_COMPLETE_EXIT_MS, easing = LinearOutSlowInEasing),
                            initialScale = 0.98f,
                        )
                        val exit = fadeOut(
                            animationSpec = tween(BACK_COMPLETE_EXIT_MS, easing = FastOutLinearInEasing),
                        ) + scaleOut(
                            animationSpec = tween(BACK_COMPLETE_EXIT_MS, easing = FastOutLinearInEasing),
                            targetScale = 0.92f,
                        )
                        val z = zIndexHolder[0] - 1f
                        zIndexHolder[0] = z
                        ContentTransform(
                            targetContentEnter = enter,
                            initialContentExit = exit,
                            targetContentZIndex = z,
                        )
                    } else {
                        val enter = fadeIn(
                            animationSpec = tween(
                                durationMillis = TAB_ENTER_MS,
                                delayMillis = TAB_ENTER_DELAY_MS,
                                easing = LinearOutSlowInEasing,
                            ),
                        ) + scaleIn(
                            animationSpec = tween(
                                durationMillis = TAB_ENTER_MS,
                                delayMillis = TAB_ENTER_DELAY_MS,
                                easing = LinearOutSlowInEasing,
                            ),
                            initialScale = 0.985f,
                        )
                        val exit = fadeOut(
                            animationSpec = tween(
                                durationMillis = TAB_EXIT_MS,
                                easing = FastOutLinearInEasing,
                            ),
                        )
                        val z = zIndexHolder[0] + 1f
                        zIndexHolder[0] = z
                        ContentTransform(
                            targetContentEnter = enter,
                            initialContentExit = exit,
                            targetContentZIndex = z,
                        )
                    }
                },
            ) { tab ->
                val predictiveBackModifier = Modifier.graphicsLayer {
                    if (tab == gestureOriginTab) {
                        val p = backProgress.value
                        if (p > 0f) {
                            val direction = if (lastSwipeEdge == NavigationEvent.EDGE_RIGHT) -1f else 1f
                            val scale = 1f - 0.08f * p
                            scaleX = scale
                            scaleY = scale
                            translationX = direction * size.width * 0.12f * p
                            shape = RoundedCornerShape(24.dp * p)
                            clip = true
                            shadowElevation = 14.dp.toPx() * p
                        }
                    }
                }

                TabPageContainer(
                    title = tab.topBarTitle,
                    modifier = predictiveBackModifier,
                ) {
                    when (tab) {
                        TopLevelDestination.DASHBOARD -> {
                            DashboardRoute(
                                viewModel = dashboardViewModel,
                                onToggleOverlay = onToggleOverlay,
                                onToggleOverlayLock = onToggleOverlayLock,
                                onToggleRecording = onToggleRecording,
                                onSelectPinnedApp = onSelectPinnedApp,
                                onRequestShizukuPermission = onRequestShizukuPermission,
                                scrollState = dashboardScrollState,
                            )
                        }
                        TopLevelDestination.HISTORY -> {
                            HistoryRoute(
                                viewModel = historyViewModel,
                                onSessionClick = onSessionClick,
                                listState = historyListState,
                            )
                        }
                        TopLevelDestination.SETTINGS -> {
                            SettingsRoute(
                                viewModel = settingsViewModel,
                                scrollState = settingsScrollState,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabPageContainer(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        TopAppBar(
            title = {
                Text(
                    text = title,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
            ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            content()
        }
    }
}
