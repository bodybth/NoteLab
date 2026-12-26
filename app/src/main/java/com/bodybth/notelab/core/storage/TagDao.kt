package com.bodybth.notelab.core.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    fun observeAllTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllTagsOnce(): List<TagEntity>

    @Query("SELECT * FROM document_tag_cross_ref")
    fun observeAllRefs(): Flow<List<DocumentTagCrossRef>>

    @Query("SELECT * FROM document_tag_cross_ref")
    suspend fun getAllRefsOnce(): List<DocumentTagCrossRef>

    @Query("SELECT tagId FROM document_tag_cross_ref WHERE documentId = :documentId")
    suspend fun getTagIdsForDocument(documentId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTag(tag: TagEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTags(tags: List<TagEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRef(ref: DocumentTagCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRefs(refs: List<DocumentTagCrossRef>)

    @Query("DELETE FROM document_tag_cross_ref WHERE documentId = :documentId AND tagId = :tagId")
    suspend fun deleteRef(documentId: String, tagId: String)

    @Query("DELETE FROM document_tag_cross_ref WHERE documentId = :documentId")
    suspend fun clearTagsForDocument(documentId: String)

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteTagById(tagId: String)

    @Query("DELETE FROM document_tag_cross_ref")
    suspend fun deleteAllRefs()

    @Query("DELETE FROM tags")
    suspend fun deleteAllTags()
}
