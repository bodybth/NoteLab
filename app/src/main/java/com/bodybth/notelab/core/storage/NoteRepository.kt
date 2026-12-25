package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.VirtualPage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class NoteRepository(
    private val documentDao: DocumentDao,
    private val pageMetaDao: PageMetaDao,
    val pageStorage: PageStorageManager,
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

    suspend fun renameDocument(documentId: String, newTitle: String) {
        val cleaned = newTitle.trim().ifBlank { return }
        documentDao.rename(documentId, cleaned, System.currentTimeMillis())
    }

    suspend fun deleteDocument(documentId: String) {
        val pageIds = pageMetaDao.getAllPageIdsForDocument(documentId)
        documentDao.deleteById(documentId)
        for (pageId in pageIds) {
            pageStorage.deletePageFiles(pageId)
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

    suspend fun touchDocument(documentId: String) {
        documentDao.touch(documentId, System.currentTimeMillis())
    }
}
