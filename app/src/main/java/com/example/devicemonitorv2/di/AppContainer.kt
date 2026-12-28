package com.example.devicemonitorv2.di

import android.content.Context
import android.util.Log
import com.example.devicemonitorv2.data.local.AppDatabase
import com.example.devicemonitorv2.data.repository.DefaultSessionRepository
import com.example.devicemonitorv2.data.repository.DefaultTelemetryRepository
import com.example.devicemonitorv2.data.repository.SessionRepository
import com.example.devicemonitorv2.data.repository.SettingsRepository
import com.example.devicemonitorv2.data.repository.SharedPrefsSettingsRepository
import com.example.devicemonitorv2.data.repository.TelemetryRepository
import com.example.devicemonitorv2.data.source.AndroidBatteryDataSource
import com.example.devicemonitorv2.data.source.AndroidDeviceInfoDataSource
import com.example.devicemonitorv2.data.source.AndroidInstalledAppsDataSource
import com.example.devicemonitorv2.data.source.BatteryDataSource
import com.example.devicemonitorv2.data.source.DefaultShizukuDataSource
import com.example.devicemonitorv2.data.source.DeviceInfoDataSource
import com.example.devicemonitorv2.data.source.InstalledAppsDataSource
import com.example.devicemonitorv2.data.source.ShizukuDataSource
import com.example.devicemonitorv2.data.source.ShizukuSurfaceComposerDataSource
import com.example.devicemonitorv2.data.source.SurfaceComposerDataSource
import com.example.devicemonitorv2.service.IncrementalSessionRecorder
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
