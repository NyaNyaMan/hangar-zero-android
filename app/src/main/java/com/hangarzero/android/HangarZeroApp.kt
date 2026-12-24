package com.hangarzero.android

import android.app.Application
import com.hangarzero.android.core.AppUpdater
import com.hangarzero.android.core.SettingsRepository
import com.hangarzero.android.engine.EngineManager
import com.hangarzero.android.engine.YtdlpPluginManager
import com.hangarzero.android.service.TaskRepository

class HangarZeroApp : Application() {
    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var ytdlpPluginManager: YtdlpPluginManager
        private set

    lateinit var engineManager: EngineManager
        private set

    lateinit var taskRepository: TaskRepository
        private set

    lateinit var appUpdater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        ytdlpPluginManager = YtdlpPluginManager(this)
        engineManager = EngineManager(this, ytdlpPluginManager)
        taskRepository = TaskRepository(engineManager)
        appUpdater = AppUpdater(this)
    }
}
