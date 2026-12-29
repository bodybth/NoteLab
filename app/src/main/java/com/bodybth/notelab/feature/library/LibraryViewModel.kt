package com.bodybth.notelab.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.LibraryFilter
import com.bodybth.notelab.core.model.LibraryQueryHelper
import com.bodybth.notelab.core.model.LibrarySortOrder
import com.bodybth.notelab.core.model.LibraryViewMode
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.core.pdf.ImageExportFormat
import com.bodybth.notelab.core.pdf.PageRangeParser
import com.bodybth.notelab.core.pdf.PageRangeResult
import com.bodybth.notelab.core.pdf.PdfExportManager
import com.bodybth.notelab.core.storage.NoteRepository
import com.bodybth.notelab.core.storage.PreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class LibraryUiState(
    val allDocuments: List<Document> = emptyList(),
    val displayedDocuments: List<Document> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val visibleSubfolders: List<Folder> = emptyList(),
    val breadcrumbs: List<Folder> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val docTagRefs: List<DocumentTagRef> = emptyList(),
    val tagCounts: Map<String, Int> = emptyMap(),
    val folderCounts: Map<String, Int> = emptyMap(),
    val filter: LibraryFilter = LibraryFilter.AllNotes,
    val searchQuery: String = "",
    val sortOrder: LibrarySortOrder = LibrarySortOrder.LAST_MODIFIED,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val settings: UserSettings = UserSettings(),
    // Direct Export / Quick Share state (Phase 2.1 preserved)
    val exportingDocument: Document? = null,
    val exportingDocumentPages: List<VirtualPage> = emptyList(),
    val isExporting: Boolean = false,
    val exportProgressText: String? = null,
    val lastExportResult: ExportResult? = null,
    val isQuickSharing: Boolean = false,
    val quickShareResult: ExportResult? = null,
    val statusMessage: String? = null,
) {
    val currentFolderId: String?
        get() = (filter as? LibraryFilter.ByFolder)?.folderId

    val favoritesCount: Int
        get() = allDocuments.count { it.isFavorite }
}

class LibraryViewModel(
    private val noteRepository: NoteRepository,
    private val preferencesRepository: PreferencesRepository,
    private val pdfExportManager: PdfExportManager,
) : ViewModel() {

    private val filterFlow = MutableStateFlow<LibraryFilter>(LibraryFilter.AllNotes)
    private val searchQueryFlow = MutableStateFlow("")

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                combine(
                    noteRepository.observeDocuments(),
                    noteRepository.observeFolders(),
                    noteRepository.observeTags(),
                    noteRepository.observeDocumentTagRefs(),
                ) { docs, folders, tags, refs ->
                    Quad(docs, folders, tags, refs)
                },
                combine(
                    preferencesRepository.settingsFlow,
                    filterFlow,
                    searchQueryFlow,
                ) { settings, filter, query ->
                    Triple(settings, filter, query)
                },
            ) { (docs, folders, tags, refs), (settings, filter, query) ->
                val validFilter = when (filter) {
                    is LibraryFilter.ByFolder ->
                        if (folders.any { it.id == filter.folderId }) filter else LibraryFilter.AllNotes
                    is LibraryFilter.ByTag ->
                        if (tags.any { it.id == filter.tagId }) filter else LibraryFilter.AllNotes
                    else -> filter
                }
                val displayed = LibraryQueryHelper.filterAndSortDocuments(
                    documents = docs,
                    folders = folders,
                    tags = tags,
                    docTagRefs = refs,
                    filter = validFilter,
                    searchQuery = query,
                    sortOrder = settings.librarySortOrder,
                )
                val activeFolderId = (validFilter as? LibraryFilter.ByFolder)?.folderId
                val breadcrumbs = LibraryQueryHelper.buildBreadcrumbs(folders, activeFolderId)
                val visibleSubfolders = when {
                    query.isNotBlank() -> emptyList()
                    validFilter is LibraryFilter.ByFolder -> LibraryQueryHelper.childFolders(folders, validFilter.folderId)
                    validFilter is LibraryFilter.AllNotes -> LibraryQueryHelper.childFolders(folders, null)
                    else -> emptyList()
                }
                _uiState.value.copy(
                    allDocuments = docs,
                    displayedDocuments = displayed,
                    folders = folders,
                    visibleSubfolders = visibleSubfolders,
                    breadcrumbs = breadcrumbs,
                    tags = tags,
                    docTagRefs = refs,
                    tagCounts = LibraryQueryHelper.tagDocumentCounts(refs),
                    folderCounts = LibraryQueryHelper.folderDocumentCounts(docs, folders),
                    filter = validFilter,
                    searchQuery = query,
                    sortOrder = settings.librarySortOrder,
                    viewMode = settings.libraryViewMode,
                    settings = settings,
                )
            }.collect { next ->
                _uiState.value = next
            }
        }
    }

    fun selectFilter(filter: LibraryFilter) {
        filterFlow.value = filter
    }

    fun updateSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun setSortOrder(order: LibrarySortOrder) {
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(librarySortOrder = order) }
        }
    }

    fun toggleViewMode() {
        val next = if (_uiState.value.viewMode == LibraryViewMode.GRID) {
            LibraryViewMode.LIST
        } else {
            LibraryViewMode.GRID
        }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(libraryViewMode = next) }
        }
    }

    // ---- Document Creation & Actions ----

    fun createInfiniteCanvas(title: String, onCreated: (String) -> Unit) {
        val folderId = _uiState.value.currentFolderId
        viewModelScope.launch {
            val (doc, _) = noteRepository.createInfiniteCanvasDocument(title = title, folderId = folderId)
            onCreated(doc.id)
        }
    }

    fun createNotebook(
        title: String,
        paperSize: PaperSize,
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
        onCreated: (String) -> Unit,
    ) {
        val folderId = _uiState.value.currentFolderId
        viewModelScope.launch {
            val (doc, _) = noteRepository.createNotebookDocument(
                title = title,
                paperSize = paperSize,
                templateType = templateType,
                paperTint = paperTint,
                spacing = spacing,
                folderId = folderId,
            )
            preferencesRepository.recordRecentTemplate(templateType)
            onCreated(doc.id)
        }
    }

    fun toggleFavorite(doc: Document) {
        viewModelScope.launch {
            noteRepository.toggleFavorite(doc.id, !doc.isFavorite)
        }
    }

    fun renameDocument(documentId: String, newTitle: String) {
        viewModelScope.launch {
            noteRepository.renameDocument(documentId, newTitle)
        }
    }

    fun duplicateDocument(documentId: String) {
        viewModelScope.launch {
            val copy = noteRepository.duplicateDocument(documentId)
            if (copy != null) {
                _uiState.update { it.copy(statusMessage = "Duplicated as \"${copy.title}\"") }
            }
        }
    }

    fun moveDocumentToFolder(documentId: String, folderId: String?) {
        viewModelScope.launch {
            noteRepository.moveDocumentToFolder(documentId, folderId)
            _uiState.update { it.copy(statusMessage = "Note moved") }
        }
    }

    fun deleteDocument(documentId: String) {
        viewModelScope.launch {
            noteRepository.deleteDocument(documentId)
            _uiState.update { it.copy(statusMessage = "Document deleted") }
        }
    }

    fun setDocumentLocked(documentId: String, locked: Boolean) {
        viewModelScope.launch {
            noteRepository.setDocumentLocked(documentId, locked)
            _uiState.update {
                it.copy(statusMessage = if (locked) "Document locked" else "Document unlocked")
            }
        }
    }

    fun savePinHash(pinHash: String) {
        viewModelScope.launch {
            preferencesRepository.resetPinLockoutAndUpgradeHash(pinHash)
        }
    }

    fun recordFailedPinAttempt() {
        viewModelScope.launch {
            preferencesRepository.recordFailedPinAttempt()
        }
    }

    fun onPinVerifiedWithUpgrade(upgradedHash: String?) {
        viewModelScope.launch {
            preferencesRepository.resetPinLockoutAndUpgradeHash(upgradedHash)
        }
    }

    // ---- Folder CRUD ----

    fun createFolder(name: String, parentFolderId: String?, colorArgb: Int) {
        viewModelScope.launch {
            noteRepository.createFolder(name = name, parentFolderId = parentFolderId, colorArgb = colorArgb)
        }
    }

    fun renameFolder(folderId: String, newName: String) {
        viewModelScope.launch {
            noteRepository.renameFolder(folderId, newName)
        }
    }

    fun deleteFolder(folderId: String) {
        viewModelScope.launch {
            noteRepository.deleteFolder(folderId)
            _uiState.update { it.copy(statusMessage = "Folder deleted (notes kept safely)") }
        }
    }

    // ---- Tag CRUD ----

    fun createTag(name: String, colorArgb: Int) {
        viewModelScope.launch {
            noteRepository.createTag(name = name, colorArgb = colorArgb)
        }
    }

    fun deleteTag(tagId: String) {
        viewModelScope.launch {
            noteRepository.deleteTag(tagId)
        }
    }

    fun setDocumentTags(documentId: String, tagIds: Set<String>) {
        viewModelScope.launch {
            noteRepository.setDocumentTags(documentId, tagIds)
        }
    }

    // ---- Direct Export & Quick Share from Library Cards ----

    fun openExportForDocument(doc: Document) {
        viewModelScope.launch {
            val pages = loadActivePagesForExport(doc)
            _uiState.update {
                it.copy(
                    exportingDocument = doc,
                    exportingDocumentPages = pages,
                    isExporting = false,
                    exportProgressText = null,
                    lastExportResult = null,
                )
            }
        }
    }

    fun dismissExportDialog() {
        _uiState.update {
            it.copy(
                exportingDocument = null,
                exportingDocumentPages = emptyList(),
                isExporting = false,
                exportProgressText = null,
                lastExportResult = null,
            )
        }
    }

    fun clearExportResult() {
        _uiState.update { it.copy(lastExportResult = null) }
    }

    fun exportFullPdf(includeAnnotations: Boolean) {
        val state = _uiState.value
        val doc = state.exportingDocument ?: return
        runPdfExport(doc, state.exportingDocumentPages, includeAnnotations)
    }

    fun exportRangePdf(rangeInput: String, includeAnnotations: Boolean) {
        val state = _uiState.value
        val doc = state.exportingDocument ?: return
        when (val parsed = PageRangeParser.parse(rangeInput, state.exportingDocumentPages.size)) {
            is PageRangeResult.Invalid -> {
                _uiState.update { it.copy(statusMessage = parsed.message) }
            }
            is PageRangeResult.Valid -> {
                val selected = parsed.zeroBasedIndices.mapNotNull { state.exportingDocumentPages.getOrNull(it) }
                runPdfExport(doc, selected, includeAnnotations)
            }
        }
    }

    fun exportFirstPageImage(format: ImageExportFormat, scaleFactor: Float, includeAnnotations: Boolean) {
        val state = _uiState.value
        val doc = state.exportingDocument ?: return
        val page = state.exportingDocumentPages.firstOrNull() ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    exportProgressText = "Rendering ${format.name} image…",
                    lastExportResult = null,
                )
            }
            val result = pdfExportManager.exportPageToImage(
                document = doc,
                page = page,
                format = format,
                scaleFactor = scaleFactor,
                includeAnnotations = includeAnnotations,
            )
            result.onSuccess { exported ->
                _uiState.update {
                    it.copy(isExporting = false, exportProgressText = null, lastExportResult = exported)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        statusMessage = err.message ?: "Image export failed",
                    )
                }
            }
        }
    }

    fun saveExportedFileToUri(sourceFile: File, destUri: Uri) {
        viewModelScope.launch {
            val res = pdfExportManager.copyExportToDestinationUri(sourceFile, destUri)
            res.onSuccess {
                _uiState.update { it.copy(statusMessage = "Saved to storage") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Failed to save file") }
            }
        }
    }

    fun quickShareDocument(doc: Document) {
        if (_uiState.value.isQuickSharing) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isQuickSharing = true,
                    quickShareResult = null,
                    statusMessage = "Preparing \"${doc.title}\" for sharing…",
                )
            }
            val pages = loadActivePagesForExport(doc)
            val result = pdfExportManager.exportPagesToPdf(
                document = doc,
                pages = pages,
                includeAnnotations = true,
            )
            result.onSuccess { exported ->
                _uiState.update {
                    it.copy(isQuickSharing = false, quickShareResult = exported, statusMessage = null)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isQuickSharing = false,
                        statusMessage = err.message ?: "Failed to prepare PDF for sharing",
                    )
                }
            }
        }
    }

    fun consumeQuickShareResult() {
        _uiState.update { it.copy(quickShareResult = null) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun runPdfExport(doc: Document, pages: List<VirtualPage>, includeAnnotations: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    exportProgressText = "Preparing vector PDF (0 / ${pages.size})…",
                    lastExportResult = null,
                )
            }
            val result = pdfExportManager.exportPagesToPdf(
                document = doc,
                pages = pages,
                includeAnnotations = includeAnnotations,
                onProgress = { done, total ->
                    _uiState.update { it.copy(exportProgressText = "Exporting page $done / $total…") }
                },
            )
            result.onSuccess { exported ->
                _uiState.update {
                    it.copy(isExporting = false, exportProgressText = null, lastExportResult = exported)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        statusMessage = err.message ?: "PDF export failed",
                    )
                }
            }
        }
    }

    private suspend fun loadActivePagesForExport(doc: Document): List<VirtualPage> {
        return if (doc.mode == DocumentMode.INFINITE_CANVAS) {
            listOf(noteRepository.getOrCreatePrimaryPage(doc.id))
        } else {
            noteRepository.getActivePages(doc.id).ifEmpty {
                listOf(noteRepository.getOrCreatePrimaryPage(doc.id))
            }
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    class Factory(
        private val noteRepository: NoteRepository,
        private val preferencesRepository: PreferencesRepository,
        private val pdfExportManager: PdfExportManager,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LibraryViewModel(noteRepository, preferencesRepository, pdfExportManager) as T
    }
}
