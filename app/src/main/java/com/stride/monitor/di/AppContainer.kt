package com.stride.monitor.di

import android.content.Context
import android.util.Log
import com.stride.monitor.data.local.AppDatabase
import com.stride.monitor.data.repository.DefaultSessionRepository
import com.stride.monitor.data.repository.DefaultTelemetryRepository
import com.stride.monitor.data.repository.SessionRepository
import com.stride.monitor.data.repository.SettingsRepository
import com.stride.monitor.data.repository.SharedPrefsSettingsRepository
import com.stride.monitor.data.repository.TelemetryRepository
import com.stride.monitor.data.source.AndroidBatteryDataSource
import com.stride.monitor.data.source.AndroidDeviceInfoDataSource
import com.stride.monitor.data.source.AndroidInstalledAppsDataSource
import com.stride.monitor.data.source.BatteryDataSource
import com.stride.monitor.data.source.DefaultShizukuDataSource
import com.stride.monitor.data.source.DeviceInfoDataSource
import com.stride.monitor.data.source.InstalledAppsDataSource
import com.stride.monitor.data.source.ShizukuDataSource
import com.stride.monitor.data.source.ShizukuSurfaceComposerDataSource
import com.stride.monitor.data.source.SurfaceComposerDataSource
import com.stride.monitor.service.IncrementalSessionRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

interface AppContainer {
    val applicationScope: CoroutineScope
    val batteryDataSource: BatteryDataSource
    val deviceInfoDataSource: DeviceInfoDataSource
    val installedAppsDataSource: InstalledAppsDataSource
    val shizukuDataSource: ShizukuDataSource
    val surfaceComposerDataSource: SurfaceComposerDataSource
    val settingsRepository: SettingsRepository
    val telemetryRepository: TelemetryRepository
    val sessionRepository: SessionRepository
    val sessionRecorder: IncrementalSessionRecorder
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val applicationScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val database: AppDatabase by lazy {
        AppDatabase.getInstance(appContext)
    }

    override val batteryDataSource: BatteryDataSource by lazy {
        AndroidBatteryDataSource(appContext)
    }

    override val deviceInfoDataSource: DeviceInfoDataSource by lazy {
        AndroidDeviceInfoDataSource(appContext)
    }

    override val installedAppsDataSource: InstalledAppsDataSource by lazy {
        AndroidInstalledAppsDataSource(appContext)
    }

    override val shizukuDataSource: ShizukuDataSource by lazy {
        DefaultShizukuDataSource()
    }

    override val surfaceComposerDataSource: SurfaceComposerDataSource by lazy {
        ShizukuSurfaceComposerDataSource(shizukuDataSource)
    }

    override val settingsRepository: SettingsRepository by lazy {
        SharedPrefsSettingsRepository(appContext)
    }

    override val telemetryRepository: TelemetryRepository by lazy {
        DefaultTelemetryRepository(shizukuDataSource)
    }

    override val sessionRepository: SessionRepository by lazy {
        DefaultSessionRepository(database.sessionDao())
    }

    override val sessionRecorder: IncrementalSessionRecorder by lazy {
        IncrementalSessionRecorder(
            sessionRepository = sessionRepository,
            persistenceScope = applicationScope,
            onError = { message, throwable ->
                Log.e("SessionRecorder", message, throwable)
            },
        )
    }
}
