package com.bodybth.notelab.core.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface PageMetaDao {
    @Query("SELECT * FROM pages_meta WHERE documentId = :documentId AND isDeleted = 0 ORDER BY orderIndex ASC")
    suspend fun getActivePagesForDocument(documentId: String): List<PageMetaEntity>

    @Query("SELECT * FROM pages_meta WHERE documentId = :documentId AND isDeleted = 1 ORDER BY deletedAt DESC, orderIndex ASC")
    suspend fun getDeletedPagesForDocument(documentId: String): List<PageMetaEntity>

    @Query("SELECT * FROM pages_meta WHERE documentId = :documentId ORDER BY orderIndex ASC")
    suspend fun getAllPagesForDocument(documentId: String): List<PageMetaEntity>

    @Query("SELECT * FROM pages_meta ORDER BY documentId ASC, orderIndex ASC")
    suspend fun getAllOnce(): List<PageMetaEntity>

    @Query("SELECT id FROM pages_meta WHERE documentId = :documentId")
    suspend fun getAllPageIdsForDocument(documentId: String): List<String>

    @Query("SELECT DISTINCT pdfSourcePath FROM pages_meta WHERE documentId = :documentId AND pdfSourcePath IS NOT NULL")
    suspend fun getExtraPdfPathsForDocument(documentId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(page: PageMetaEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(pages: List<PageMetaEntity>)

    @Query("DELETE FROM pages_meta WHERE id = :pageId")
    suspend fun deleteById(pageId: String)

    @Query("DELETE FROM pages_meta WHERE documentId = :documentId AND isDeleted = 1")
    suspend fun deleteSoftDeletedForDocument(documentId: String)

    @Query("DELETE FROM pages_meta")
    suspend fun deleteAll()
}
