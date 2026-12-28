package com.example.devicemonitorv2.ui.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.devicemonitorv2.di.AppContainer
import com.example.devicemonitorv2.ui.dashboard.DashboardRoute
import com.example.devicemonitorv2.ui.dashboard.DashboardViewModel
import com.example.devicemonitorv2.ui.detail.SessionDetailRoute
import com.example.devicemonitorv2.ui.detail.SessionDetailViewModel
import com.example.devicemonitorv2.ui.history.HistoryRoute
import com.example.devicemonitorv2.ui.history.HistoryViewModel
import com.example.devicemonitorv2.ui.settings.SettingsRoute
import com.example.devicemonitorv2.ui.settings.SettingsViewModel

private object Routes {
    const val DASHBOARD = "dashboard"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val SESSION_DETAIL = "session_detail/{sessionId}"

    fun sessionDetail(sessionId: Long) = "session_detail/$sessionId"
}

private enum class TopLevelDestination(
    val route: String,
    val label: String,
    val topBarTitle: String,
    val icon: ImageVector,
) {
    DASHBOARD(
        route = Routes.DASHBOARD,
        label = "Live",
        topBarTitle = "Stride",
        icon = Icons.Rounded.Speed,
    ),
    HISTORY(
        route = Routes.HISTORY,
        label = "History",
        topBarTitle = "History",
        icon = Icons.Rounded.History,
    ),
    SETTINGS(
        route = Routes.SETTINGS,
        label = "Settings",
        topBarTitle = "Settings",
        icon = Icons.Rounded.Tune,
    ),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceMonitorApp(
    appContainer: AppContainer,
    onToggleOverlay: () -> Unit,
    onToggleOverlayLock: () -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPinnedApp: (String?) -> Unit,
    onSyncAutomation: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val activeTopLevel = TopLevelDestination.entries.firstOrNull { destination ->
        currentDestination?.hierarchy?.any { it.route == destination.route } == true
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            if (activeTopLevel != null) {
                TopAppBar(
                    title = {
                        Text(
                            text = activeTopLevel.topBarTitle,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            }
        },
        bottomBar = {
            if (activeTopLevel != null) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    TopLevelDestination.entries.forEach { destination ->
                        val selected = activeTopLevel == destination
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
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
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(route = Routes.DASHBOARD) {
                val dashboardViewModel: DashboardViewModel = viewModel(
                    factory = DashboardViewModel.provideFactory(
                        telemetryRepository = appContainer.telemetryRepository,
                        settingsRepository = appContainer.settingsRepository,
                        deviceInfoDataSource = appContainer.deviceInfoDataSource,
                        installedAppsDataSource = appContainer.installedAppsDataSource,
                    ),
                )
                DashboardRoute(
                    viewModel = dashboardViewModel,
                    onToggleOverlay = onToggleOverlay,
                    onToggleOverlayLock = onToggleOverlayLock,
                    onToggleRecording = onToggleRecording,
                    onSelectPinnedApp = onSelectPinnedApp,
                    onRequestShizukuPermission = onRequestShizukuPermission,
                    modifier = Modifier.padding(innerPadding),
                )
            }

            composable(route = Routes.HISTORY) {
                val historyViewModel: HistoryViewModel = viewModel(
                    factory = HistoryViewModel.provideFactory(
                        sessionRepository = appContainer.sessionRepository,
                    ),
                )
                HistoryRoute(
                    viewModel = historyViewModel,
                    onSessionClick = { sessionId ->
                        navController.navigate(Routes.sessionDetail(sessionId))
                    },
                    modifier = Modifier.padding(innerPadding),
                )
            }

            composable(route = Routes.SETTINGS) {
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.provideFactory(
                        settingsRepository = appContainer.settingsRepository,
                        telemetryRepository = appContainer.telemetryRepository,
                        installedAppsDataSource = appContainer.installedAppsDataSource,
                    ),
                )
                SettingsRoute(
                    viewModel = settingsViewModel,
                    onSyncAutomation = onSyncAutomation,
                    onRequestShizukuPermission = onRequestShizukuPermission,
                    modifier = Modifier.padding(innerPadding),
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
                    factory = SessionDetailViewModel.provideFactory(
                        sessionId = sessionId,
                        sessionRepository = appContainer.sessionRepository,
                        settingsRepository = appContainer.settingsRepository,
                    ),
                )
                SessionDetailRoute(
                    viewModel = detailViewModel,
                    onNavigateBack = { navController.popBackStack() },
                )
            }
        }
    }
}
