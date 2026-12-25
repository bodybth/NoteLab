package com.bodybth.notelab.core.model

data class PageMargins(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

/**
 * Unified page representation across Infinite Canvas, Notebook, and PDF modes.
 * Coordinate rule: (0, 0) is permanently anchored to the page origin; world coordinates
 * cleanly support both negative and positive values.
 */
data class VirtualPage(
    val id: String,
    val documentId: String,
    val orderIndex: Int = 0,
    val width: Float = 0f,
    val height: Float = 0f,
    val isInfinite: Boolean = true,
    val originX: Float = 0f,
    val originY: Float = 0f,
    val margins: PageMargins = PageMargins(),
    val rotation: Int = 0,
    val templateType: PageTemplateType = PageTemplateType.BLANK,
    val pdfSourcePageIndex: Int? = null,
    val isDeleted: Boolean = false,
)
