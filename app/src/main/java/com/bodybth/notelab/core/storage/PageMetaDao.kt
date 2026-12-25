package com.bodybth.notelab.core.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface PageMetaDao {
    @Query("SELECT * FROM pages_meta WHERE documentId = :documentId AND isDeleted = 0 ORDER BY orderIndex ASC")
    suspend fun getActivePagesForDocument(documentId: String): List<PageMetaEntity>

    @Query("SELECT id FROM pages_meta WHERE documentId = :documentId")
    suspend fun getAllPageIdsForDocument(documentId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(page: PageMetaEntity)
}
