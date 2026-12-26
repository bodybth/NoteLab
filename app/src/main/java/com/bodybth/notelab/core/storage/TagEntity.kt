package com.bodybth.notelab.core.storage

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Tag

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorArgb: Int = 0xFF10B981.toInt(),
) {
    fun toModel(): Tag = Tag(
        id = id,
        name = name,
        colorArgb = colorArgb,
    )

    companion object {
        fun fromModel(tag: Tag): TagEntity = TagEntity(
            id = tag.id,
            name = tag.name,
            colorArgb = tag.colorArgb,
        )
    }
}

@Entity(
    tableName = "document_tag_cross_ref",
    primaryKeys = ["documentId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["tagId"])],
)
data class DocumentTagCrossRef(
    val documentId: String,
    val tagId: String,
) {
    fun toModel(): DocumentTagRef = DocumentTagRef(
        documentId = documentId,
        tagId = tagId,
    )

    companion object {
        fun fromModel(ref: DocumentTagRef): DocumentTagCrossRef = DocumentTagCrossRef(
            documentId = ref.documentId,
            tagId = ref.tagId,
        )
    }
}
