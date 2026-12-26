package com.bodybth.notelab.core.storage.backup

import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage

enum class RestoreMode {
    MERGE,
    REPLACE_ALL,
}

data class BackupSettingsPayload(
    val freeMovementOfPaper: Boolean,
    val darkCanvasBackground: Boolean,
    val slideToAddNewPage: Boolean,
    val autoAddPageAtBottom: Boolean,
    val quickNotePaperSizeCode: Int,
    val quickNoteTemplateCode: Int,
    val quickNotePaperTintCode: Int,
    val quickNoteSpacingCode: Int,
    val recentColors: List<Int>,
    val favoriteColors: List<Int>,
) {
    fun applyTo(base: UserSettings): UserSettings = base.copy(
        freeMovementOfPaper = freeMovementOfPaper,
        darkCanvasBackground = darkCanvasBackground,
        slideToAddNewPage = slideToAddNewPage,
        autoAddPageAtBottom = autoAddPageAtBottom,
        quickNotePaperSize = com.bodybth.notelab.core.model.PaperSize.fromCode(quickNotePaperSizeCode),
        quickNoteTemplate = com.bodybth.notelab.core.model.PageTemplateType.fromCode(quickNoteTemplateCode),
        quickNotePaperTint = com.bodybth.notelab.core.model.PaperTint.fromCode(quickNotePaperTintCode),
        quickNoteSpacing = com.bodybth.notelab.core.model.TemplateSpacing.fromCode(quickNoteSpacingCode),
        recentColors = recentColors.ifEmpty { base.recentColors },
        favoriteColors = favoriteColors.ifEmpty { base.favoriteColors },
    )

    companion object {
        fun fromUserSettings(s: UserSettings): BackupSettingsPayload = BackupSettingsPayload(
            freeMovementOfPaper = s.freeMovementOfPaper,
            darkCanvasBackground = s.darkCanvasBackground,
            slideToAddNewPage = s.slideToAddNewPage,
            autoAddPageAtBottom = s.autoAddPageAtBottom,
            quickNotePaperSizeCode = s.quickNotePaperSize.code,
            quickNoteTemplateCode = s.quickNoteTemplate.code,
            quickNotePaperTintCode = s.quickNotePaperTint.code,
            quickNoteSpacingCode = s.quickNoteSpacing.code,
            recentColors = s.recentColors,
            favoriteColors = s.favoriteColors,
        )
    }
}

data class BackupManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val createdAt: Long,
    val includesCopiedPdfs: Boolean,
    val folders: List<Folder>,
    val tags: List<Tag>,
    val documents: List<Document>,
    val documentTagRefs: List<DocumentTagRef>,
    val pages: List<VirtualPage>,
    val penPresets: List<PenPreset>,
    val settings: BackupSettingsPayload?,
    /** Maps documentId or extraPdfKey -> archive entry filename inside `pdfs/` (e.g. `docId.pdf`). */
    val bundledPdfFiles: Map<String, String> = emptyMap(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MANIFEST_ENTRY_NAME = "manifest.json"
    }
}

data class BackupInspection(
    val schemaVersion: Int,
    val createdAt: Long,
    val includesCopiedPdfs: Boolean,
    val folderCount: Int,
    val tagCount: Int,
    val documentCount: Int,
    val pageCount: Int,
    val bundledPdfCount: Int,
    val bundledAssetCount: Int = 0,
)

data class BackupProgress(
    val message: String,
    val completedSteps: Int,
    val totalSteps: Int,
) {
    val fraction: Float
        get() = if (totalSteps <= 0) 0f else (completedSteps.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
}

data class BackupSummary(
    val documentCount: Int,
    val pageCount: Int,
    val folderCount: Int,
    val tagCount: Int,
    val pdfFileCount: Int,
    val assetFileCount: Int = 0,
)

/**
 * Storage abstraction so [LocalBackupEngine] can run both against Room + DataStore on Android
 * and against an in-memory store in pure JVM unit tests.
 */
interface BackupDataStoreAdapter {
    suspend fun flushAllPendingWals()
    suspend fun readAllFolders(): List<Folder>
    suspend fun readAllTags(): List<Tag>
    suspend fun readAllDocuments(): List<Document>
    suspend fun readAllDocumentTagRefs(): List<DocumentTagRef>
    suspend fun readAllPages(): List<VirtualPage>
    suspend fun readPenPresets(): List<PenPreset>
    suspend fun readSettings(): UserSettings

    suspend fun commitReplaceAll(
        folders: List<Folder>,
        tags: List<Tag>,
        documents: List<Document>,
        documentTagRefs: List<DocumentTagRef>,
        pages: List<VirtualPage>,
        penPresets: List<PenPreset>?,
        settings: BackupSettingsPayload?,
    )

    suspend fun commitMerge(
        folders: List<Folder>,
        tags: List<Tag>,
        documents: List<Document>,
        documentTagRefs: List<DocumentTagRef>,
        pages: List<VirtualPage>,
        penPresets: List<PenPreset>?,
        settings: BackupSettingsPayload?,
    )
}
