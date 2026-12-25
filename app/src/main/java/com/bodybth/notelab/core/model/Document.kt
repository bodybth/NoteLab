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
)
