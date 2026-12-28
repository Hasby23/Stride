package com.stride.monitor

import android.app.Application
import com.stride.monitor.di.AppContainer
import com.stride.monitor.di.DefaultAppContainer

class StrideApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
    }
}
