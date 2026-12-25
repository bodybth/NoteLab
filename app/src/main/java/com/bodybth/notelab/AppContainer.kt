package com.bodybth.notelab

import android.content.Context
import com.bodybth.notelab.core.engine.MemoryGovernor
import com.bodybth.notelab.core.engine.PerformanceMonitor
import com.bodybth.notelab.core.storage.NoteLabDatabase
import com.bodybth.notelab.core.storage.NoteRepository
import com.bodybth.notelab.core.storage.PageStorageManager
import com.bodybth.notelab.core.storage.PreferencesRepository
import java.io.File

/**
 * Lightweight manual dependency container keeping cold start fast and RAM usage low on 3GB tablets.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: NoteLabDatabase by lazy {
        NoteLabDatabase.create(appContext)
    }

    val pageStorageManager: PageStorageManager by lazy {
        PageStorageManager(File(appContext.filesDir, "pages"))
    }

    val noteRepository: NoteRepository by lazy {
        NoteRepository(
            documentDao = database.documentDao(),
            pageMetaDao = database.pageMetaDao(),
            pageStorage = pageStorageManager,
        )
    }

    val preferencesRepository: PreferencesRepository by lazy {
        PreferencesRepository(appContext)
    }

    val memoryGovernor: MemoryGovernor by lazy {
        MemoryGovernor(appContext)
    }

    val performanceMonitor: PerformanceMonitor by lazy {
        PerformanceMonitor(memoryGovernor)
    }
}
