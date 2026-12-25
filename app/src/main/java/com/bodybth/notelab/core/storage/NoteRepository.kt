package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.VirtualPage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

class NoteRepository(
    private val documentDao: DocumentDao,
    private val pageMetaDao: PageMetaDao,
    val pageStorage: PageStorageManager,
    private val internalPdfsDir: File,
) {
    fun observeDocuments(): Flow<List<Document>> =
        documentDao.observeAllDocuments().map { entities -> entities.map { it.toModel() } }

    suspend fun getDocument(documentId: String): Document? =
        documentDao.getById(documentId)?.toModel()

    suspend fun createInfiniteCanvasDocument(title: String): Pair<Document, VirtualPage> {
        val now = System.currentTimeMillis()
        val docId = UUID.randomUUID().toString()
        val pageId = UUID.randomUUID().toString()

        val document = Document(
            id = docId,
            title = title.ifBlank { "Untitled Canvas" },
            mode = DocumentMode.INFINITE_CANVAS,
            folderId = null,
            createdAt = now,
            updatedAt = now,
            lastPageIndex = 0,
            lastViewportX = 0f,
            lastViewportY = 0f,
            lastZoom = 1f,
            pageCount = 1,
        )
        val page = VirtualPage(
            id = pageId,
            documentId = docId,
            orderIndex = 0,
            width = 0f,
            height = 0f,
            isInfinite = true,
            originX = 0f,
            originY = 0f,
        )

        documentDao.upsert(DocumentEntity.fromModel(document))
        pageMetaDao.upsert(PageMetaEntity.fromModel(page))
        pageStorage.compactNow(
            PageSnapshot(
                pageId = pageId,
                layers = listOf(Layer.createDefault(pageId)),
                elements = emptyList(),
            ),
        )
        return document to page
    }

    suspend fun createPdfDocument(
        docId: String,
        title: String,
        pdfSourceUri: String,
        importMode: PdfImportMode,
        pages: List<VirtualPage>,
    ): Document {
        val now = System.currentTimeMillis()
        val document = Document(
            id = docId,
            title = title.ifBlank { "Untitled PDF" },
            mode = DocumentMode.PDF,
            folderId = null,
            createdAt = now,
            updatedAt = now,
            lastPageIndex = 0,
            lastViewportX = 0f,
            lastViewportY = 0f,
            lastZoom = 1f,
            pdfSourceUri = pdfSourceUri,
            pdfImportMode = importMode,
            pageCount = pages.size,
            browsingMode = BrowsingMode.VERTICAL_CONTINUOUS,
            smartDarkMode = false,
        )
        documentDao.upsert(DocumentEntity.fromModel(document))
        pageMetaDao.upsertAll(pages.map { PageMetaEntity.fromModel(it) })
        return document
    }

    suspend fun getActivePages(documentId: String): List<VirtualPage> =
        pageMetaDao.getActivePagesForDocument(documentId).map { it.toModel() }

    suspend fun getAllPages(documentId: String): List<VirtualPage> =
        pageMetaDao.getAllPagesForDocument(documentId).map { it.toModel() }

    suspend fun getOrCreatePrimaryPage(documentId: String): VirtualPage {
        val existing = pageMetaDao.getActivePagesForDocument(documentId)
        if (existing.isNotEmpty()) {
            return existing.first().toModel()
        }
        val page = VirtualPage(
            id = UUID.randomUUID().toString(),
            documentId = documentId,
            orderIndex = 0,
            isInfinite = true,
        )
        pageMetaDao.upsert(PageMetaEntity.fromModel(page))
        return page
    }

    suspend fun savePagesState(documentId: String, pages: List<VirtualPage>) {
        pageMetaDao.upsertAll(pages.map { PageMetaEntity.fromModel(it) })
        val activeCount = pages.count { !it.isDeleted }
        documentDao.updatePageCount(documentId, activeCount, System.currentTimeMillis())
    }

    suspend fun copyPageInk(sourcePageId: String, targetPageId: String) {
        val loaded = pageStorage.loadPage(sourcePageId)
        val newLayerId = Layer.createDefault(targetPageId).id
        val remappedElements = loaded.elements.map { el ->
            when (el) {
                is com.bodybth.notelab.core.model.StrokeElement -> com.bodybth.notelab.core.model.StrokeElement(
                    id = UUID.randomUUID().toString(),
                    layerId = newLayerId,
                    toolType = el.toolType,
                    colorArgb = el.colorArgb,
                    widthWorld = el.widthWorld,
                    opacity = el.opacity,
                    softness = el.softness,
                    adaptiveWidth = el.adaptiveWidth,
                    points = el.points.copyOf(),
                    boundingBox = el.boundingBox,
                )
            }
        }
        pageStorage.compactNow(
            PageSnapshot(
                pageId = targetPageId,
                layers = listOf(Layer.createDefault(targetPageId)),
                elements = remappedElements,
            ),
        )
    }

    suspend fun renameDocument(documentId: String, newTitle: String) {
        val cleaned = newTitle.trim().ifBlank { return }
        documentDao.rename(documentId, cleaned, System.currentTimeMillis())
    }

    /**
     * Deletes the document metadata, per-page ink files, and ONLY app-internal copied PDF files.
     * STRICT SAFETY RULE: NEVER deletes or modifies any external user PDF file (SAF/LINKED_URI).
     */
    suspend fun deleteDocument(documentId: String) {
        val doc = documentDao.getById(documentId)?.toModel()
        val pageIds = pageMetaDao.getAllPageIdsForDocument(documentId)
        val extraPdfPaths = pageMetaDao.getExtraPdfPathsForDocument(documentId)
        documentDao.deleteById(documentId)

        for (pageId in pageIds) {
            pageStorage.deletePageFiles(pageId)
        }
        // Only delete PDFs that live strictly inside our own app-internal `filesDir/pdfs/` directory
        if (doc != null && doc.pdfImportMode == PdfImportMode.INTERNAL_COPY) {
            doc.pdfSourceUri?.let { deleteInternalPdfIfOwned(it) }
        }
        for (path in extraPdfPaths) {
            deleteInternalPdfIfOwned(path)
        }
    }

    private fun deleteInternalPdfIfOwned(path: String) {
        if (path.startsWith("content://")) return
        val file = File(path)
        val canonicalRoot = runCatching { internalPdfsDir.canonicalPath }.getOrNull() ?: return
        val canonicalTarget = runCatching { file.canonicalPath }.getOrNull() ?: return
        if (canonicalTarget.startsWith(canonicalRoot + File.separator) && file.exists()) {
            file.delete()
        }
    }

    suspend fun updateViewport(
        documentId: String,
        pageIndex: Int,
        viewportX: Float,
        viewportY: Float,
        zoom: Float,
    ) {
        documentDao.updateViewport(
            documentId = documentId,
            pageIndex = pageIndex,
            viewportX = viewportX,
            viewportY = viewportY,
            zoom = zoom,
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun updateBrowsingMode(documentId: String, mode: BrowsingMode) {
        documentDao.updateBrowsingMode(documentId, mode.code, System.currentTimeMillis())
    }

    suspend fun updateSmartDarkMode(documentId: String, enabled: Boolean) {
        documentDao.updateSmartDarkMode(documentId, enabled, System.currentTimeMillis())
    }

    suspend fun relinkPdfSource(documentId: String, sourceUri: String, importMode: PdfImportMode) {
        documentDao.updatePdfSource(
            documentId = documentId,
            sourceUri = sourceUri,
            importMode = importMode.code,
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun touchDocument(documentId: String) {
        documentDao.touch(documentId, System.currentTimeMillis())
    }
}
