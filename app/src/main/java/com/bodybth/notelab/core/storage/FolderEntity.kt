package com.bodybth.notelab.core.storage

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.bodybth.notelab.core.model.Folder

@Entity(
    tableName = "folders",
    indices = [Index(value = ["parentFolderId"])],
)
data class FolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parentFolderId: String? = null,
    val colorArgb: Int = 0xFF3B82F6.toInt(),
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toModel(): Folder = Folder(
        id = id,
        name = name,
        parentFolderId = parentFolderId,
        colorArgb = colorArgb,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun fromModel(folder: Folder): FolderEntity = FolderEntity(
            id = folder.id,
            name = folder.name,
            parentFolderId = folder.parentFolderId,
            colorArgb = folder.colorArgb,
            createdAt = folder.createdAt,
            updatedAt = folder.updatedAt,
        )
    }
}
