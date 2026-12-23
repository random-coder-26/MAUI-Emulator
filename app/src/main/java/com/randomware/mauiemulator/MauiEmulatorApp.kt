package com.randomware.mauiemulator

import android.app.Application
import com.randomware.mauiemulator.data.preferences.UserPreferencesRepository
import com.randomware.mauiemulator.data.repository.VmRepository
import com.randomware.mauiemulator.engine.VmSessionController

class AppContainer(application: Application) {
    val preferencesRepository = UserPreferencesRepository(application)
    val vmRepository = VmRepository(application)
    val vmSessionController = VmSessionController(application, vmRepository)
}

class MauiEmulatorApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
