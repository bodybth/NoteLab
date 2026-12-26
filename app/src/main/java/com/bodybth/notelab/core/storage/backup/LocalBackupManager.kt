package com.bodybth.notelab.core.storage.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.storage.DocumentEntity
import com.bodybth.notelab.core.storage.DocumentTagCrossRef
import com.bodybth.notelab.core.storage.FolderEntity
import com.bodybth.notelab.core.storage.NoteLabDatabase
import com.bodybth.notelab.core.storage.PageMetaEntity
import com.bodybth.notelab.core.storage.PageStorageManager
import com.bodybth.notelab.core.storage.PreferencesRepository
import com.bodybth.notelab.core.storage.TagEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Android SAF-backed Local Backup & Restore manager bridging [LocalBackupEngine]
 * with [NoteLabDatabase], [PageStorageManager], [PreferencesRepository], and `ContentResolver`.
 */
class LocalBackupManager(
    context: Context,
    private val database: NoteLabDatabase,
    private val pageStorage: PageStorageManager,
    private val preferencesRepository: PreferencesRepository,
    internalPdfsDir: File,
    assetsDir: File,
) {
    private val appContext = context.applicationContext

    private val adapter = object : BackupDataStoreAdapter {
        override suspend fun flushAllPendingWals() {
            pageStorage.flushAllPendingWals()
        }

        override suspend fun readAllFolders(): List<Folder> =
            database.folderDao().getAllOnce().map { it.toModel() }

        override suspend fun readAllTags(): List<Tag> =
            database.tagDao().getAllTagsOnce().map { it.toModel() }

        override suspend fun readAllDocuments(): List<Document> =
            database.documentDao().getAllOnce().map { it.toModel() }

        override suspend fun readAllDocumentTagRefs(): List<DocumentTagRef> =
            database.tagDao().getAllRefsOnce().map { it.toModel() }

        override suspend fun readAllPages(): List<VirtualPage> =
            database.pageMetaDao().getAllOnce().map { it.toModel() }

        override suspend fun readPenPresets(): List<PenPreset> =
            preferencesRepository.getCurrentPresetsOnce()

        override suspend fun readSettings(): UserSettings =
            preferencesRepository.getCurrentSettingsOnce()

        override suspend fun commitReplaceAll(
            folders: List<Folder>,
            tags: List<Tag>,
            documents: List<Document>,
            documentTagRefs: List<DocumentTagRef>,
            pages: List<VirtualPage>,
            penPresets: List<PenPreset>?,
            settings: BackupSettingsPayload?,
        ) {
            database.withTransaction {
                database.tagDao().deleteAllRefs()
                database.pageMetaDao().deleteAll()
                database.documentDao().deleteAll()
                database.folderDao().deleteAll()
                database.tagDao().deleteAllTags()

                if (folders.isNotEmpty()) {
                    database.folderDao().upsertAll(folders.map { FolderEntity.fromModel(it) })
                }
                if (tags.isNotEmpty()) {
                    database.tagDao().upsertTags(tags.map { TagEntity.fromModel(it) })
                }
                if (documents.isNotEmpty()) {
                    database.documentDao().upsertAll(documents.map { DocumentEntity.fromModel(it) })
                }
                if (pages.isNotEmpty()) {
                    database.pageMetaDao().upsertAll(pages.map { PageMetaEntity.fromModel(it) })
                }
                if (documentTagRefs.isNotEmpty()) {
                    database.tagDao().insertRefs(documentTagRefs.map { DocumentTagCrossRef.fromModel(it) })
                }
            }

            if (settings != null || penPresets != null) {
                val base = preferencesRepository.getCurrentSettingsOnce()
                val restoredSettings = settings?.applyTo(base)
                preferencesRepository.restoreBackupPreferences(restoredSettings, penPresets)
            }
        }

        override suspend fun commitMerge(
            folders: List<Folder>,
            tags: List<Tag>,
            documents: List<Document>,
            documentTagRefs: List<DocumentTagRef>,
            pages: List<VirtualPage>,
            penPresets: List<PenPreset>?,
            settings: BackupSettingsPayload?,
        ) {
            database.withTransaction {
                if (folders.isNotEmpty()) {
                    database.folderDao().upsertAll(folders.map { FolderEntity.fromModel(it) })
                }
                if (tags.isNotEmpty()) {
                    database.tagDao().upsertTags(tags.map { TagEntity.fromModel(it) })
                }
                if (documents.isNotEmpty()) {
                    database.documentDao().upsertAll(documents.map { DocumentEntity.fromModel(it) })
                }
                if (pages.isNotEmpty()) {
                    database.pageMetaDao().upsertAll(pages.map { PageMetaEntity.fromModel(it) })
                }
                if (documentTagRefs.isNotEmpty()) {
                    database.tagDao().insertRefs(documentTagRefs.map { DocumentTagCrossRef.fromModel(it) })
                }
            }
        }
    }

    private val engine = LocalBackupEngine(
        store = adapter,
        pagesDir = pageStorage.rootDir,
        internalPdfsDir = internalPdfsDir,
        stagingRootDir = File(appContext.cacheDir, "backup_staging"),
        assetsDir = assetsDir,
    )

    suspend fun createBackupToUri(
        destUri: Uri,
        includeCopiedPdfs: Boolean,
        onProgress: (BackupProgress) -> Unit = {},
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val out = appContext.contentResolver.openOutputStream(destUri)
                ?: throw IOException("Unable to open destination URI for backup.")
            out.use { os ->
                engine.createBackupToStream(
                    outputStream = os,
                    includeCopiedPdfs = includeCopiedPdfs,
                    onProgress = onProgress,
                )
            }
        }
    }

    suspend fun inspectBackupUri(sourceUri: Uri): Result<BackupInspection> = withContext(Dispatchers.IO) {
        runCatching {
            val ins = appContext.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("Unable to open backup file.")
            ins.use { engine.inspectBackupFromStream(it) }
        }
    }

    suspend fun restoreBackupFromUri(
        sourceUri: Uri,
        mode: RestoreMode,
        onProgress: (BackupProgress) -> Unit = {},
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val ins = appContext.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("Unable to open backup file.")
            ins.use {
                engine.restoreBackupFromStream(
                    inputStream = it,
                    mode = mode,
                    onProgress = onProgress,
                )
            }
        }
    }
}
