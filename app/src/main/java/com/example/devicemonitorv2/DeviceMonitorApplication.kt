package com.example.devicemonitorv2

import android.app.Application
import com.example.devicemonitorv2.di.AppContainer
import com.example.devicemonitorv2.di.DefaultAppContainer

class DeviceMonitorApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
    }
}
