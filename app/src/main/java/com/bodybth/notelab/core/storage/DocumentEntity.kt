package com.bodybth.notelab.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode

/**
 * Room metadata table for documents. Stroke arrays are NEVER stored in SQLite.
 */
@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val mode: Int,
    val folderId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val lastPageIndex: Int,
    val lastViewportX: Float,
    val lastViewportY: Float,
    val lastZoom: Float,
) {
    fun toModel(): Document = Document(
        id = id,
        title = title,
        mode = DocumentMode.fromCode(mode),
        folderId = folderId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastPageIndex = lastPageIndex,
        lastViewportX = lastViewportX,
        lastViewportY = lastViewportY,
        lastZoom = lastZoom,
    )

    companion object {
        fun fromModel(doc: Document): DocumentEntity = DocumentEntity(
            id = doc.id,
            title = doc.title,
            mode = doc.mode.code,
            folderId = doc.folderId,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            lastPageIndex = doc.lastPageIndex,
            lastViewportX = doc.lastViewportX,
            lastViewportY = doc.lastViewportY,
            lastZoom = doc.lastZoom,
        )
    }
}
