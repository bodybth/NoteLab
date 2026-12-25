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

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    suspend fun getById(documentId: String): DocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: DocumentEntity)

    @Query("UPDATE documents SET title = :title, updatedAt = :updatedAt WHERE id = :documentId")
    suspend fun rename(documentId: String, title: String, updatedAt: Long)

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
}
