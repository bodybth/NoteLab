package com.bodybth.notelab.feature.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.core.pdf.ImageExportFormat
import com.bodybth.notelab.core.pdf.PageRangeParser
import com.bodybth.notelab.core.pdf.PageRangeResult
import com.bodybth.notelab.core.pdf.PdfExportManager
import com.bodybth.notelab.core.storage.NoteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class HomeExportUiState(
    val exportDialogDoc: Document? = null,
    val exportDialogPages: List<VirtualPage> = emptyList(),
    val isExporting: Boolean = false,
    val exportProgressText: String? = null,
    val lastExportResult: ExportResult? = null,
    val isQuickSharing: Boolean = false,
    val quickShareProgressText: String? = null,
    val pendingShareResult: ExportResult? = null,
    val statusMessage: String? = null,
)

class HomeViewModel(
    private val noteRepository: NoteRepository,
    private val pdfExportManager: PdfExportManager,
) : ViewModel() {

    val documents: StateFlow<List<Document>> = noteRepository.observeDocuments()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    private val _exportState = MutableStateFlow(HomeExportUiState())
    val exportState: StateFlow<HomeExportUiState> = _exportState.asStateFlow()

    fun createNewCanvas(title: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val (doc, _) = noteRepository.createInfiniteCanvasDocument(title)
            onCreated(doc.id)
        }
    }

    fun renameDocument(documentId: String, newTitle: String) {
        viewModelScope.launch {
            noteRepository.renameDocument(documentId, newTitle)
        }
    }

    fun deleteDocument(documentId: String) {
        viewModelScope.launch {
            noteRepository.deleteDocument(documentId)
        }
    }

    fun openExportDialog(document: Document) {
        viewModelScope.launch {
            val pages = noteRepository.getActivePages(document.id).ifEmpty {
                listOf(noteRepository.getOrCreatePrimaryPage(document.id))
            }
            _exportState.update {
                it.copy(
                    exportDialogDoc = document,
                    exportDialogPages = pages,
                    isExporting = false,
                    exportProgressText = null,
                    lastExportResult = null,
                )
            }
        }
    }

    fun dismissExportDialog() {
        _exportState.update {
            it.copy(
                exportDialogDoc = null,
                exportDialogPages = emptyList(),
                isExporting = false,
                exportProgressText = null,
                lastExportResult = null,
            )
        }
    }

    fun clearExportResult() {
        _exportState.update { it.copy(lastExportResult = null) }
    }

    fun exportFullPdf(includeAnnotations: Boolean) {
        val state = _exportState.value
        val doc = state.exportDialogDoc ?: return
        runPdfExport(doc, state.exportDialogPages, includeAnnotations)
    }

    fun exportRangePdf(rangeInput: String, includeAnnotations: Boolean) {
        val state = _exportState.value
        val doc = state.exportDialogDoc ?: return
        when (val parsed = PageRangeParser.parse(rangeInput, state.exportDialogPages.size)) {
            is PageRangeResult.Invalid -> {
                _exportState.update { it.copy(statusMessage = parsed.message) }
            }
            is PageRangeResult.Valid -> {
                val selected = parsed.zeroBasedIndices.mapNotNull { state.exportDialogPages.getOrNull(it) }
                runPdfExport(doc, selected, includeAnnotations)
            }
        }
    }

    fun exportFirstPageImage(format: ImageExportFormat, scaleFactor: Float, includeAnnotations: Boolean) {
        val state = _exportState.value
        val doc = state.exportDialogDoc ?: return
        val targetIdx = doc.lastPageIndex.coerceIn(0, (state.exportDialogPages.size - 1).coerceAtLeast(0))
        val page = state.exportDialogPages.getOrNull(targetIdx) ?: state.exportDialogPages.firstOrNull() ?: return
        viewModelScope.launch {
            _exportState.update {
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
                _exportState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        lastExportResult = exported,
                    )
                }
            }.onFailure { err ->
                _exportState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        statusMessage = err.message ?: "Image export failed",
                    )
                }
            }
        }
    }

    /**
     * Quick Share from HomeScreen: exports the full document with annotations to a cached vector PDF
     * and emits [HomeExportUiState.pendingShareResult] to launch the Android Share Sheet directly.
     */
    fun quickShareDocument(document: Document) {
        viewModelScope.launch {
            val pages = noteRepository.getActivePages(document.id).ifEmpty {
                listOf(noteRepository.getOrCreatePrimaryPage(document.id))
            }
            _exportState.update {
                it.copy(
                    isQuickSharing = true,
                    quickShareProgressText = "Preparing PDF for sharing (0 / ${pages.size})…",
                    pendingShareResult = null,
                )
            }
            val result = pdfExportManager.exportPagesToPdf(
                document = document,
                pages = pages,
                includeAnnotations = true,
                onProgress = { done, total ->
                    _exportState.update {
                        it.copy(quickShareProgressText = "Preparing page $done / $total…")
                    }
                },
            )
            result.onSuccess { exported ->
                _exportState.update {
                    it.copy(
                        isQuickSharing = false,
                        quickShareProgressText = null,
                        pendingShareResult = exported,
                    )
                }
            }.onFailure { err ->
                _exportState.update {
                    it.copy(
                        isQuickSharing = false,
                        quickShareProgressText = null,
                        statusMessage = err.message ?: "Failed to prepare PDF for sharing",
                    )
                }
            }
        }
    }

    fun consumePendingShareResult() {
        _exportState.update { it.copy(pendingShareResult = null) }
    }

    fun saveExportedFileToUri(sourceFile: File, destUri: Uri) {
        viewModelScope.launch {
            val res = pdfExportManager.copyExportToDestinationUri(sourceFile, destUri)
            res.onSuccess {
                _exportState.update { it.copy(statusMessage = "Saved to storage") }
            }.onFailure { err ->
                _exportState.update { it.copy(statusMessage = err.message ?: "Failed to save file") }
            }
        }
    }

    fun clearStatusMessage() {
        _exportState.update { it.copy(statusMessage = null) }
    }

    private fun runPdfExport(document: Document, pages: List<VirtualPage>, includeAnnotations: Boolean) {
        viewModelScope.launch {
            _exportState.update {
                it.copy(
                    isExporting = true,
                    exportProgressText = "Exporting vector PDF (0 / ${pages.size})…",
                    lastExportResult = null,
                )
            }
            val result = pdfExportManager.exportPagesToPdf(
                document = document,
                pages = pages,
                includeAnnotations = includeAnnotations,
                onProgress = { done, total ->
                    _exportState.update { it.copy(exportProgressText = "Exporting page $done / $total…") }
                },
            )
            result.onSuccess { exported ->
                _exportState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        lastExportResult = exported,
                    )
                }
            }.onFailure { err ->
                _exportState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        statusMessage = err.message ?: "PDF export failed",
                    )
                }
            }
        }
    }

    class Factory(
        private val noteRepository: NoteRepository,
        private val pdfExportManager: PdfExportManager,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(noteRepository, pdfExportManager) as T
        }
    }
}
