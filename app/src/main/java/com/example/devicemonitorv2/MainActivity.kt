package com.example.devicemonitorv2

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.devicemonitorv2.di.AppContainer
import com.example.devicemonitorv2.domain.model.AppThemeMode
import com.example.devicemonitorv2.service.MonitoringService
import com.example.devicemonitorv2.ui.navigation.DeviceMonitorApp
import com.example.devicemonitorv2.ui.theme.DeviceMonitorTheme

class MainActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as DeviceMonitorApplication).container

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (Settings.canDrawOverlays(this)) {
            requestNotificationPermissionIfNeeded()
            MonitoringService.sendAction(this, MonitoringService.ACTION_START_OVERLAY)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Foreground service runs regardless; notification shows if granted. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContent {
            val settings by appContainer.settingsRepository.settings.collectAsStateWithLifecycle()
            val darkTheme = when (settings.themeMode) {
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }

            val appliedDarkHolder = remember { arrayOfNulls<Boolean>(1) }
            SideEffect {
                if (appliedDarkHolder[0] != darkTheme) {
                    appliedDarkHolder[0] = darkTheme
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ) { darkTheme },
                        navigationBarStyle = SystemBarStyle.auto(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ) { darkTheme },
                    )
                }
            }

            DeviceMonitorTheme(
                darkTheme = darkTheme,
                temperatureUnit = settings.temperatureUnit,
            ) {
                DeviceMonitorApp(
                    appContainer = appContainer,
                    onToggleOverlay = ::handleToggleOverlay,
                    onToggleOverlayLock = ::handleToggleOverlayLock,
                    onToggleRecording = ::handleToggleRecording,
                    onSelectPinnedApp = ::handleSelectPinnedApp,
                    onSyncAutomation = ::handleSyncAutomation,
                    onRequestShizukuPermission = ::handleRequestShizukuPermission,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Started on every return to the foreground (not just onCreate): while the HUD and
        // recording are off the service is a plain background service, which the OS may stop
        // (or we stop in onStop). startMonitoringLoop() guards against duplicate loops.
        MonitoringService.sendAction(this, MonitoringService.ACTION_START_MONITORING)
        if (appContainer.settingsRepository.settings.value.isAutoRecordArmed) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_SYNC_AUTOMATION)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            // Stop idle polling while backgrounded; no-op if HUD, recording, or auto-record is active.
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_IF_IDLE)
        }
    }

    override fun onResume() {
        super.onResume()
        appContainer.telemetryRepository.refreshShizukuPermission()
    }

    private fun handleToggleOverlay() {
        val isOverlayActive = appContainer.telemetryRepository.controlState.value.isOverlayActive
        if (isOverlayActive) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_OVERLAY)
        } else if (Settings.canDrawOverlays(this)) {
            requestNotificationPermissionIfNeeded()
            MonitoringService.sendAction(this, MonitoringService.ACTION_START_OVERLAY)
        } else {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "package:$packageName".toUri(),
            )
            overlayPermissionLauncher.launch(intent)
        }
    }

    private fun handleToggleOverlayLock() {
        MonitoringService.sendAction(this, MonitoringService.ACTION_TOGGLE_OVERLAY_LOCK)
    }

    private fun handleToggleRecording() {
        val isRecording = appContainer.telemetryRepository.controlState.value.isRecording
        if (isRecording) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_RECORDING)
        } else {
            requestNotificationPermissionIfNeeded()
            MonitoringService.sendAction(this, MonitoringService.ACTION_START_RECORDING)
        }
    }

    private fun handleSelectPinnedApp(packageName: String?) {
        MonitoringService.pinApp(this, packageName)
    }

    private fun handleSyncAutomation() {
        if (appContainer.settingsRepository.settings.value.isAutoRecordArmed) {
            requestNotificationPermissionIfNeeded()
        }
        MonitoringService.sendAction(this, MonitoringService.ACTION_SYNC_AUTOMATION)
    }

    private fun handleRequestShizukuPermission() {
        MonitoringService.sendAction(this, MonitoringService.ACTION_REQUEST_SHIZUKU_PERMISSION)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
