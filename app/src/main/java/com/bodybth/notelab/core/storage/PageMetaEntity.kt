package com.bodybth.notelab.core.storage

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.bodybth.notelab.core.model.PageMargins
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.VirtualPage

/**
 * Room metadata table for pages. Actual stroke/element geometry lives in per-page binary files.
 */
@Entity(
    tableName = "pages_meta",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["documentId", "orderIndex"])],
)
data class PageMetaEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val orderIndex: Int,
    val width: Float,
    val height: Float,
    val isInfinite: Boolean,
    val originX: Float,
    val originY: Float,
    val marginLeft: Float,
    val marginTop: Float,
    val marginRight: Float,
    val marginBottom: Float,
    val rotation: Int,
    val templateType: Int,
    val pdfSourcePageIndex: Int?,
    val isDeleted: Boolean,
    val pdfSourcePath: String? = null,
    val isBookmarked: Boolean = false,
    val paperTint: Int = PaperTint.PURE_WHITE.code,
    val templateSpacing: Int = TemplateSpacing.MEDIUM.code,
    val deletedAt: Long? = null,
) {
    fun toModel(): VirtualPage = VirtualPage(
        id = id,
        documentId = documentId,
        orderIndex = orderIndex,
        width = width,
        height = height,
        isInfinite = isInfinite,
        originX = originX,
        originY = originY,
        margins = PageMargins(marginLeft, marginTop, marginRight, marginBottom),
        rotation = rotation,
        templateType = PageTemplateType.fromCode(templateType),
        paperTint = PaperTint.fromCode(paperTint),
        templateSpacing = TemplateSpacing.fromCode(templateSpacing),
        pdfSourcePageIndex = pdfSourcePageIndex,
        pdfSourcePath = pdfSourcePath,
        isBookmarked = isBookmarked,
        isDeleted = isDeleted,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromModel(page: VirtualPage): PageMetaEntity = PageMetaEntity(
            id = page.id,
            documentId = page.documentId,
            orderIndex = page.orderIndex,
            width = page.width,
            height = page.height,
            isInfinite = page.isInfinite,
            originX = page.originX,
            originY = page.originY,
            marginLeft = page.margins.left,
            marginTop = page.margins.top,
            marginRight = page.margins.right,
            marginBottom = page.margins.bottom,
            rotation = page.rotation,
            templateType = page.templateType.code,
            pdfSourcePageIndex = page.pdfSourcePageIndex,
            isDeleted = page.isDeleted,
            pdfSourcePath = page.pdfSourcePath,
            isBookmarked = page.isBookmarked,
            paperTint = page.paperTint.code,
            templateSpacing = page.templateSpacing.code,
            deletedAt = page.deletedAt,
        )
    }
}
