package com.bodybth.notelab

import android.app.Application

class NoteLabApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) {
            container.memoryGovernor.onTrimMemory(level)
        }
    }
}
