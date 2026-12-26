package com.bodybth.notelab.core.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE ASC")
    fun observeAllFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllOnce(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE id = :folderId LIMIT 1")
    suspend fun getById(folderId: String): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: FolderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(folders: List<FolderEntity>)

    @Query("UPDATE folders SET name = :name, updatedAt = :updatedAt WHERE id = :folderId")
    suspend fun rename(folderId: String, name: String, updatedAt: Long)

    @Query("UPDATE folders SET parentFolderId = :newParentId, updatedAt = :updatedAt WHERE id = :folderId")
    suspend fun move(folderId: String, newParentId: String?, updatedAt: Long)

    @Query("UPDATE folders SET parentFolderId = :newParentId, updatedAt = :updatedAt WHERE parentFolderId = :oldParentId")
    suspend fun reparentChildren(oldParentId: String, newParentId: String?, updatedAt: Long)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deleteById(folderId: String)

    @Query("DELETE FROM folders")
    suspend fun deleteAll()
}
