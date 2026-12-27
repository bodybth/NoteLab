package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.LibraryQueryHelper
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.VirtualPage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

class NoteRepository(
    private val documentDao: DocumentDao,
    private val pageMetaDao: PageMetaDao,
    private val folderDao: FolderDao,
    private val tagDao: TagDao,
    val pageStorage: PageStorageManager,
    val internalPdfsDir: File,
) {
    fun observeDocuments(): Flow<List<Document>> =
        documentDao.observeAllDocuments().map { entities -> entities.map { it.toModel() } }

    fun observeFolders(): Flow<List<Folder>> =
        folderDao.observeAllFolders().map { entities -> entities.map { it.toModel() } }

    fun observeTags(): Flow<List<Tag>> =
        tagDao.observeAllTags().map { entities -> entities.map { it.toModel() } }

    fun observeDocumentTagRefs(): Flow<List<DocumentTagRef>> =
        tagDao.observeAllRefs().map { entities -> entities.map { it.toModel() } }

    suspend fun getDocument(documentId: String): Document? =
        documentDao.getById(documentId)?.toModel()

    suspend fun searchDocumentsRoom(query: String): List<Document> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return documentDao.getAllOnce().map { it.toModel() }
        return documentDao.searchDocuments(cleaned).map { it.toModel() }
    }

    suspend fun createInfiniteCanvasDocument(
        title: String,
        folderId: String? = null,
    ): Pair<Document, VirtualPage> {
        val now = System.currentTimeMillis()
        val docId = UUID.randomUUID().toString()
        val pageId = UUID.randomUUID().toString()

        val document = Document(
            id = docId,
            title = title.ifBlank { "Untitled Canvas" },
            mode = DocumentMode.INFINITE_CANVAS,
            folderId = folderId,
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

    suspend fun createNotebookDocument(
        title: String,
        paperSize: PaperSize = PaperSize.A4_PORTRAIT,
        templateType: PageTemplateType = PageTemplateType.LINED,
        paperTint: PaperTint = PaperTint.WARM_CREAM,
        spacing: TemplateSpacing = TemplateSpacing.MEDIUM,
        folderId: String? = null,
    ): Pair<Document, VirtualPage> {
        val now = System.currentTimeMillis()
        val docId = UUID.randomUUID().toString()
        val pageId = UUID.randomUUID().toString()

        val document = Document(
            id = docId,
            title = title.ifBlank { "Untitled Notebook" },
            mode = DocumentMode.NOTEBOOK,
            folderId = folderId,
            createdAt = now,
            updatedAt = now,
            lastPageIndex = 0,
            lastViewportX = 0f,
            lastViewportY = 0f,
            lastZoom = 1f,
            pageCount = 1,
            browsingMode = BrowsingMode.VERTICAL_CONTINUOUS,
            smartDarkMode = false,
            defaultTemplateType = templateType,
            defaultPaperTint = paperTint,
            defaultTemplateSpacing = spacing,
            defaultPageWidth = paperSize.widthPt,
            defaultPageHeight = paperSize.heightPt,
        )
        val firstPage = VirtualPage(
            id = pageId,
            documentId = docId,
            orderIndex = 0,
            width = paperSize.widthPt,
            height = paperSize.heightPt,
            isInfinite = false,
            originX = 0f,
            originY = 0f,
            templateType = templateType,
            paperTint = paperTint,
            templateSpacing = spacing,
        )

        documentDao.upsert(DocumentEntity.fromModel(document))
        pageMetaDao.upsert(PageMetaEntity.fromModel(firstPage))
        pageStorage.compactNow(
            PageSnapshot(
                pageId = pageId,
                layers = listOf(Layer.createDefault(pageId)),
                elements = emptyList(),
            ),
        )
        return document to firstPage
    }

    suspend fun createPdfDocument(
        docId: String,
        title: String,
        pdfSourceUri: String,
        importMode: PdfImportMode,
        pages: List<VirtualPage>,
        folderId: String? = null,
    ): Document {
        val now = System.currentTimeMillis()
        val firstPage = pages.firstOrNull()
        val document = Document(
            id = docId,
            title = title.ifBlank { "Untitled PDF" },
            mode = DocumentMode.PDF,
            folderId = folderId,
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
            defaultTemplateType = PageTemplateType.BLANK,
            defaultPaperTint = PaperTint.PURE_WHITE,
            defaultTemplateSpacing = TemplateSpacing.MEDIUM,
            defaultPageWidth = firstPage?.width?.takeIf { it > 0f } ?: PaperSize.A4_PORTRAIT.widthPt,
            defaultPageHeight = firstPage?.height?.takeIf { it > 0f } ?: PaperSize.A4_PORTRAIT.heightPt,
        )
        documentDao.upsert(DocumentEntity.fromModel(document))
        pageMetaDao.upsertAll(pages.map { PageMetaEntity.fromModel(it) })
        return document
    }

    suspend fun duplicateDocument(documentId: String): Document? {
        val source = documentDao.getById(documentId)?.toModel() ?: return null
        val sourcePages = pageMetaDao.getActivePagesForDocument(documentId).map { it.toModel() }
        val sourceTagIds = tagDao.getTagIdsForDocument(documentId)

        val now = System.currentTimeMillis()
        val newDocId = UUID.randomUUID().toString()

        // If internal copy PDF exists, copy it inside filesDir/pdfs so deleting one copy never breaks the other.
        // External LINKED_URI stays safely referenced without ever touching the external file.
        var newPdfSourceUri = source.pdfSourceUri
        if (source.pdfImportMode == PdfImportMode.INTERNAL_COPY && source.pdfSourceUri != null) {
            val srcFile = File(source.pdfSourceUri)
            if (srcFile.exists()) {
                internalPdfsDir.mkdirs()
                val dstFile = File(internalPdfsDir, "$newDocId.pdf")
                srcFile.copyTo(dstFile, overwrite = true)
                newPdfSourceUri = dstFile.absolutePath
            }
        }

        val newDoc = source.copy(
            id = newDocId,
            title = "${source.title} (Copy)",
            createdAt = now,
            updatedAt = now,
            pdfSourceUri = newPdfSourceUri,
            pageCount = sourcePages.size,
        )

        val newPages = sourcePages.mapIndexed { idx, oldPage ->
            val newPageId = UUID.randomUUID().toString()
            var newExtraPdfPath = oldPage.pdfSourcePath
            if (newExtraPdfPath != null && !newExtraPdfPath.startsWith("content://")) {
                val srcExtra = File(newExtraPdfPath)
                if (srcExtra.exists() && isInsideInternalPdfsDir(srcExtra)) {
                    val dstExtra = File(internalPdfsDir, "${newDocId}_extra_${idx}.pdf")
                    srcExtra.copyTo(dstExtra, overwrite = true)
                    newExtraPdfPath = dstExtra.absolutePath
                }
            }
            oldPage.copy(
                id = newPageId,
                documentId = newDocId,
                orderIndex = idx,
                pdfSourcePath = newExtraPdfPath,
                isDeleted = false,
                deletedAt = null,
            )
        }

        documentDao.upsert(DocumentEntity.fromModel(newDoc))
        pageMetaDao.upsertAll(newPages.map { PageMetaEntity.fromModel(it) })
        if (sourceTagIds.isNotEmpty()) {
            tagDao.insertRefs(sourceTagIds.map { DocumentTagCrossRef(newDocId, it) })
        }

        sourcePages.forEachIndexed { idx, oldPage ->
            copyPageInk(oldPage.id, newPages[idx].id)
        }
        return newDoc
    }

    suspend fun getActivePages(documentId: String): List<VirtualPage> =
        pageMetaDao.getActivePagesForDocument(documentId).map { it.toModel() }

    suspend fun getDeletedPages(documentId: String): List<VirtualPage> =
        pageMetaDao.getDeletedPagesForDocument(documentId).map { it.toModel() }

    suspend fun getAllPages(documentId: String): List<VirtualPage> =
        pageMetaDao.getAllPagesForDocument(documentId).map { it.toModel() }

    suspend fun getOrCreatePrimaryPage(documentId: String): VirtualPage {
        val existing = pageMetaDao.getActivePagesForDocument(documentId)
        if (existing.isNotEmpty()) {
            return existing.first().toModel()
        }
        val doc = documentDao.getById(documentId)?.toModel()
        val isNotebook = doc?.mode == DocumentMode.NOTEBOOK
        val page = VirtualPage(
            id = UUID.randomUUID().toString(),
            documentId = documentId,
            orderIndex = 0,
            width = if (isNotebook) doc.defaultPageWidth else 0f,
            height = if (isNotebook) doc.defaultPageHeight else 0f,
            isInfinite = !isNotebook,
            templateType = doc?.defaultTemplateType ?: PageTemplateType.BLANK,
            paperTint = doc?.defaultPaperTint ?: PaperTint.PURE_WHITE,
            templateSpacing = doc?.defaultTemplateSpacing ?: TemplateSpacing.MEDIUM,
        )
        pageMetaDao.upsert(PageMetaEntity.fromModel(page))
        return page
    }

    suspend fun savePagesState(documentId: String, pages: List<VirtualPage>) {
        pageMetaDao.upsertAll(pages.map { PageMetaEntity.fromModel(it) })
        val activeCount = pages.count { !it.isDeleted }
        documentDao.updatePageCount(documentId, activeCount, System.currentTimeMillis())
    }

    /**
     * Permanently deletes a soft-deleted page from Room and removes its `.nl`/`.wal` files on disk.
     * Never touches any external PDF file.
     */
    suspend fun permanentlyDeletePage(documentId: String, pageId: String) {
        pageMetaDao.deleteById(pageId)
        pageStorage.deletePageFiles(pageId)
        documentDao.touch(documentId, System.currentTimeMillis())
    }

    /**
     * Permanently purges all soft-deleted pages for [documentId] from Room and disk.
     */
    suspend fun emptyDeletedPagesTrash(documentId: String): Int {
        val deleted = pageMetaDao.getDeletedPagesForDocument(documentId)
        if (deleted.isEmpty()) return 0
        pageMetaDao.deleteSoftDeletedForDocument(documentId)
        for (page in deleted) {
            pageStorage.deletePageFiles(page.id)
        }
        documentDao.touch(documentId, System.currentTimeMillis())
        return deleted.size
    }

    suspend fun copyPageInk(sourcePageId: String, targetPageId: String) {
        val loaded = pageStorage.loadPage(sourcePageId)
        val srcLayers = loaded.layers.ifEmpty { listOf(Layer.createDefault(sourcePageId)) }
        val layerIdMap = HashMap<String, String>(srcLayers.size)
        val clonedLayers = srcLayers.mapIndexed { idx, layer ->
            val newId = if (idx == 0) Layer.createDefault(targetPageId).id else "${targetPageId}_layer_${UUID.randomUUID().toString().take(8)}"
            layerIdMap[layer.id] = newId
            layer.copy(id = newId, pageId = targetPageId, orderIndex = idx)
        }
        val fallbackLayerId = clonedLayers.first().id
        val remappedElements = loaded.elements.map { el ->
            val targetLayerId = layerIdMap[el.layerId] ?: fallbackLayerId
            el.cloneWithNewId(UUID.randomUUID().toString(), targetLayerId)
        }
        pageStorage.compactNow(
            PageSnapshot(
                pageId = targetPageId,
                layers = clonedLayers,
                elements = remappedElements,
            ),
        )
    }

    suspend fun renameDocument(documentId: String, newTitle: String) {
        val cleaned = newTitle.trim().ifBlank { return }
        documentDao.rename(documentId, cleaned, System.currentTimeMillis())
    }

    suspend fun toggleFavorite(documentId: String, isFavorite: Boolean) {
        documentDao.updateFavorite(documentId, isFavorite, System.currentTimeMillis())
    }

    suspend fun setDocumentLocked(documentId: String, isLocked: Boolean) {
        documentDao.updateLocked(documentId, isLocked, System.currentTimeMillis())
    }

    suspend fun moveDocumentToFolder(documentId: String, folderId: String?) {
        documentDao.moveToFolder(documentId, folderId, System.currentTimeMillis())
    }

    suspend fun updateDocumentDefaultTemplate(
        documentId: String,
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
    ) {
        documentDao.updateDefaultTemplate(
            documentId = documentId,
            templateType = templateType.code,
            paperTint = paperTint.code,
            templateSpacing = spacing.code,
            updatedAt = System.currentTimeMillis(),
        )
    }

    // ---- Folders ----

    suspend fun createFolder(
        name: String,
        parentFolderId: String? = null,
        colorArgb: Int = 0xFF3B82F6.toInt(),
    ): Folder {
        val now = System.currentTimeMillis()
        val folder = Folder(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "New Folder" },
            parentFolderId = parentFolderId,
            colorArgb = colorArgb,
            createdAt = now,
            updatedAt = now,
        )
        folderDao.upsert(FolderEntity.fromModel(folder))
        return folder
    }

    suspend fun renameFolder(folderId: String, newName: String) {
        val cleaned = newName.trim().ifBlank { return }
        folderDao.rename(folderId, cleaned, System.currentTimeMillis())
    }

    suspend fun moveFolder(folderId: String, targetParentId: String?): Boolean {
        val all = folderDao.getAllOnce().map { it.toModel() }
        if (!LibraryQueryHelper.canMoveFolder(all, folderId, targetParentId)) return false
        folderDao.move(folderId, targetParentId, System.currentTimeMillis())
        return true
    }

    /**
     * Deletes a folder safely: moves all child subfolders and documents up to the deleted
     * folder's parent (or root) so NO notes or external PDFs are ever lost.
     */
    suspend fun deleteFolder(folderId: String) {
        val existing = folderDao.getById(folderId) ?: return
        val now = System.currentTimeMillis()
        folderDao.reparentChildren(folderId, existing.parentFolderId, now)
        documentDao.moveAllFromFolder(folderId, existing.parentFolderId, now)
        folderDao.deleteById(folderId)
    }

    // ---- Tags ----

    suspend fun createTag(name: String, colorArgb: Int = 0xFF10B981.toInt()): Tag {
        val cleaned = name.trim().ifBlank { "Tag" }
        val existing = tagDao.getAllTagsOnce().firstOrNull { it.name.equals(cleaned, ignoreCase = true) }
        if (existing != null) return existing.toModel()
        val tag = Tag(
            id = UUID.randomUUID().toString(),
            name = cleaned,
            colorArgb = colorArgb,
        )
        tagDao.upsertTag(TagEntity.fromModel(tag))
        return tag
    }

    suspend fun deleteTag(tagId: String) {
        tagDao.deleteTagById(tagId)
    }

    suspend fun toggleDocumentTag(documentId: String, tagId: String) {
        val current = tagDao.getTagIdsForDocument(documentId)
        if (current.contains(tagId)) {
            tagDao.deleteRef(documentId, tagId)
        } else {
            tagDao.insertRef(DocumentTagCrossRef(documentId, tagId))
        }
        documentDao.touch(documentId, System.currentTimeMillis())
    }

    suspend fun setDocumentTags(documentId: String, tagIds: Set<String>) {
        tagDao.clearTagsForDocument(documentId)
        if (tagIds.isNotEmpty()) {
            tagDao.insertRefs(tagIds.map { DocumentTagCrossRef(documentId, it) })
        }
        documentDao.touch(documentId, System.currentTimeMillis())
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

    private fun isInsideInternalPdfsDir(file: File): Boolean {
        val canonicalRoot = runCatching { internalPdfsDir.canonicalPath }.getOrNull() ?: return false
        val canonicalTarget = runCatching { file.canonicalPath }.getOrNull() ?: return false
        return canonicalTarget.startsWith(canonicalRoot + File.separator)
    }

    private fun deleteInternalPdfIfOwned(path: String) {
        if (path.startsWith("content://")) return
        val file = File(path)
        if (isInsideInternalPdfsDir(file) && file.exists()) {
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
