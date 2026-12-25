package com.bodybth.notelab.core.model

enum class DocumentMode(val code: Int) {
    INFINITE_CANVAS(0),
    NOTEBOOK(1),
    PDF(2);

    companion object {
        fun fromCode(code: Int): DocumentMode =
            entries.firstOrNull { it.code == code } ?: INFINITE_CANVAS
    }
}

enum class PageTemplateType(val code: Int) {
    BLANK(0),
    RULED(1),
    GRID(2),
    DOT_GRID(3);

    companion object {
        fun fromCode(code: Int): PageTemplateType =
            entries.firstOrNull { it.code == code } ?: BLANK
    }
}

enum class PdfImportMode(val code: Int) {
    INTERNAL_COPY(0),
    LINKED_URI(1);

    companion object {
        fun fromCode(code: Int): PdfImportMode =
            entries.firstOrNull { it.code == code } ?: INTERNAL_COPY
    }
}

enum class BrowsingMode(val code: Int) {
    VERTICAL_CONTINUOUS(0),
    HORIZONTAL_SINGLE(1),
    TWO_PAGE_SPREAD(2);

    companion object {
        fun fromCode(code: Int): BrowsingMode =
            entries.firstOrNull { it.code == code } ?: VERTICAL_CONTINUOUS
    }
}

data class Document(
    val id: String,
    val title: String,
    val mode: DocumentMode = DocumentMode.INFINITE_CANVAS,
    val folderId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val lastPageIndex: Int = 0,
    val lastViewportX: Float = 0f,
    val lastViewportY: Float = 0f,
    val lastZoom: Float = 1f,
    val pdfSourceUri: String? = null,
    val pdfImportMode: PdfImportMode = PdfImportMode.INTERNAL_COPY,
    val pageCount: Int = 1,
    val browsingMode: BrowsingMode = BrowsingMode.VERTICAL_CONTINUOUS,
    val smartDarkMode: Boolean = false,
)
