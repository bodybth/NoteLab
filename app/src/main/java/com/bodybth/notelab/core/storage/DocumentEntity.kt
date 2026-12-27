package com.bodybth.notelab.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.TemplateSpacing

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
    val pdfSourceUri: String? = null,
    val pdfImportMode: Int = PdfImportMode.INTERNAL_COPY.code,
    val pageCount: Int = 1,
    val browsingMode: Int = BrowsingMode.VERTICAL_CONTINUOUS.code,
    val smartDarkMode: Boolean = false,
    val isFavorite: Boolean = false,
    val isLocked: Boolean = false,
    val defaultTemplateType: Int = PageTemplateType.BLANK.code,
    val defaultPaperTint: Int = PaperTint.PURE_WHITE.code,
    val defaultTemplateSpacing: Int = TemplateSpacing.MEDIUM.code,
    val defaultPageWidth: Float = PaperSize.A4_PORTRAIT.widthPt,
    val defaultPageHeight: Float = PaperSize.A4_PORTRAIT.heightPt,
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
        pdfSourceUri = pdfSourceUri,
        pdfImportMode = PdfImportMode.fromCode(pdfImportMode),
        pageCount = pageCount,
        browsingMode = BrowsingMode.fromCode(browsingMode),
        smartDarkMode = smartDarkMode,
        isFavorite = isFavorite,
        isLocked = isLocked,
        defaultTemplateType = PageTemplateType.fromCode(defaultTemplateType),
        defaultPaperTint = PaperTint.fromCode(defaultPaperTint),
        defaultTemplateSpacing = TemplateSpacing.fromCode(defaultTemplateSpacing),
        defaultPageWidth = defaultPageWidth,
        defaultPageHeight = defaultPageHeight,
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
            pdfSourceUri = doc.pdfSourceUri,
            pdfImportMode = doc.pdfImportMode.code,
            pageCount = doc.pageCount,
            browsingMode = doc.browsingMode.code,
            smartDarkMode = doc.smartDarkMode,
            isFavorite = doc.isFavorite,
            isLocked = doc.isLocked,
            defaultTemplateType = doc.defaultTemplateType.code,
            defaultPaperTint = doc.defaultPaperTint.code,
            defaultTemplateSpacing = doc.defaultTemplateSpacing.code,
            defaultPageWidth = doc.defaultPageWidth,
            defaultPageHeight = doc.defaultPageHeight,
        )
    }
}
