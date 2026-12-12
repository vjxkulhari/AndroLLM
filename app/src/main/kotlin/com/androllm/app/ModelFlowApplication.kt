package com.androllm.app

import android.app.Application
import android.content.res.Configuration
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class ModelFlowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LauncherIconManager.syncWithSystemTheme(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LauncherIconManager.syncWithSystemTheme(this, newConfig)
    }
}
