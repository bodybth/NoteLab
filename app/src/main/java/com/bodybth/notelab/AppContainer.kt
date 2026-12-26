package com.bodybth.notelab

import android.content.Context
import com.bodybth.notelab.core.engine.MemoryGovernor
import com.bodybth.notelab.core.engine.PerformanceMonitor
import com.bodybth.notelab.core.pdf.PdfDocumentController
import com.bodybth.notelab.core.pdf.PdfExportManager
import com.bodybth.notelab.core.pdf.PdfImportManager
import com.bodybth.notelab.core.storage.NoteLabDatabase
import com.bodybth.notelab.core.storage.NoteRepository
import com.bodybth.notelab.core.storage.PageStorageManager
import com.bodybth.notelab.core.storage.PreferencesRepository
import com.bodybth.notelab.core.storage.backup.LocalBackupManager
import java.io.File

/**
 * Lightweight manual dependency container keeping cold start fast and RAM usage low on 3GB tablets.
 * Note: [pdfExportManager] is lazy and does NOT touch PDFBox until an export actually starts.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val internalPdfsDir: File by lazy {
        File(appContext.filesDir, "pdfs").apply { mkdirs() }
    }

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
            folderDao = database.folderDao(),
            tagDao = database.tagDao(),
            pageStorage = pageStorageManager,
            internalPdfsDir = internalPdfsDir,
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

    val pdfDocumentController: PdfDocumentController by lazy {
        PdfDocumentController(appContext)
    }

    val pdfImportManager: PdfImportManager by lazy {
        PdfImportManager(
            context = appContext,
            noteRepository = noteRepository,
            pdfController = pdfDocumentController,
            internalPdfsDir = internalPdfsDir,
        )
    }

    val pdfExportManager: PdfExportManager by lazy {
        PdfExportManager(
            context = appContext,
            pageStorage = pageStorageManager,
            pdfController = pdfDocumentController,
        )
    }

    val localBackupManager: LocalBackupManager by lazy {
        LocalBackupManager(
            context = appContext,
            database = database,
            pageStorage = pageStorageManager,
            preferencesRepository = preferencesRepository,
            internalPdfsDir = internalPdfsDir,
        )
    }
}
