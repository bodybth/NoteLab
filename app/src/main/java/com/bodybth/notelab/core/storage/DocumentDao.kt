package com.bodybth.notelab.core.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<DocumentEntity>

    @Query(
        """
        SELECT DISTINCT d.* FROM documents d
        LEFT JOIN folders f ON d.folderId = f.id
        LEFT JOIN document_tag_cross_ref ref ON d.id = ref.documentId
        LEFT JOIN tags t ON ref.tagId = t.id
        WHERE d.title LIKE '%' || :query || '%'
           OR f.name LIKE '%' || :query || '%'
           OR t.name LIKE '%' || :query || '%'
        ORDER BY d.updatedAt DESC
        """,
    )
    suspend fun searchDocuments(query: String): List<DocumentEntity>

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    suspend fun getById(documentId: String): DocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: DocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(documents: List<DocumentEntity>)

    @Query("UPDATE documents SET title = :title, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun rename(documentId: String, title: String, updatedAt: Long)

    @Query("UPDATE documents SET isFavorite = :isFavorite, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updateFavorite(documentId: String, isFavorite: Boolean, updatedAt: Long)

    @Query("UPDATE documents SET isLocked = :isLocked, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updateLocked(documentId: String, isLocked: Boolean, updatedAt: Long)

    @Query("UPDATE documents SET folderId = :folderId, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun moveToFolder(documentId: String, folderId: String?, updatedAt: Long)

    @Query("UPDATE documents SET folderId = :targetFolderId, updatedAt = :updatedAt WHERE folderId = :sourceFolderId")
    suspend fun moveAllFromFolder(sourceFolderId: String, targetFolderId: String?, updatedAt: Long)

    @Query(
        "UPDATE documents SET defaultTemplateType = :templateType, defaultPaperTint = :paperTint, " +
            "defaultTemplateSpacing = :templateSpacing, updatedAt = :updatedAt WHERE id = :documentId",
    )
    suspend fun updateDefaultTemplate(
        documentId: String,
        templateType: Int,
        paperTint: Int,
        templateSpacing: Int,
        updatedAt: Long,
    )

    @Query(
        "UPDATE documents SET lastPageIndex = :pageIndex, lastViewportX = :viewportX, " +
            "lastViewportY = :viewportY, lastZoom = :zoom, updatedAt = :updatedAt WHERE id = :documentId",
    )
    suspend fun updateViewport(
        documentId: String,
        pageIndex: Int,
        viewportX: Float,
        viewportY: Float,
        zoom: Float,
        updatedAt: Long,
    )

    @Query("UPDATE documents SET pageCount = :pageCount, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updatePageCount(documentId: String, pageCount: Int, updatedAt: Long)

    @Query("UPDATE documents SET browsingMode = :browsingMode, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updateBrowsingMode(documentId: String, browsingMode: Int, updatedAt: Long)

    @Query("UPDATE documents SET smartDarkMode = :enabled, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun updateSmartDarkMode(documentId: String, enabled: Boolean, updatedAt: Long)

    @Query(
        "UPDATE documents SET pdfSourceUri = :sourceUri, pdfImportMode = :importMode, " +
            "updatedAt = :updatedAt WHERE id = :documentId",
    )
    suspend fun updatePdfSource(
        documentId: String,
        sourceUri: String,
        importMode: Int,
        updatedAt: Long,
    )

    @Query("UPDATE documents SET updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun touch(documentId: String, updatedAt: Long)

    @Query("DELETE FROM documents WHERE id = :documentId")
    suspend fun deleteById(documentId: String)

    @Query("DELETE FROM documents")
    suspend fun deleteAll()
}
