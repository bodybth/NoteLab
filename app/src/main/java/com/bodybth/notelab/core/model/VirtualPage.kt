package com.bodybth.notelab.core.model

data class PageMargins(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    val hasAnyMargin: Boolean
        get() = left > 0.01f || top > 0.01f || right > 0.01f || bottom > 0.01f
}

/**
 * Pure-Kotlin anchored coordinate geometry for a [VirtualPage].
 *
 * Coordinate Rule (CRITICAL):
 * - World `(0, 0)` is permanently anchored to the top-left corner of the original PDF content area.
 * - Expanding Left / Top margins extends the valid page world area into negative coordinates
 *   `[-margins.left, -margins.top]`; expanding Right / Bottom extends past `(contentWidth, contentHeight)`.
 * - Therefore, changing margins NEVER shifts any existing stroke coordinates.
 */
object PageGeometry {
    fun effectiveContentWidth(page: VirtualPage): Float {
        val rot = normalizeRotation(page.rotation)
        val raw = if (rot == 90 || rot == 270) page.height else page.width
        return raw.coerceAtLeast(1f)
    }

    fun effectiveContentHeight(page: VirtualPage): Float {
        val rot = normalizeRotation(page.rotation)
        val raw = if (rot == 90 || rot == 270) page.width else page.height
        return raw.coerceAtLeast(1f)
    }

    fun totalWidth(page: VirtualPage): Float =
        page.margins.left + effectiveContentWidth(page) + page.margins.right

    fun totalHeight(page: VirtualPage): Float =
        page.margins.top + effectiveContentHeight(page) + page.margins.bottom

    /**
     * Full page bounds (including expanded margins) in page-local world coordinates.
     * Original PDF content always occupies `[0, 0, contentWidth, contentHeight]`.
     */
    fun totalLocalBounds(page: VirtualPage): WorldBounds = WorldBounds(
        left = -page.margins.left,
        top = -page.margins.top,
        right = effectiveContentWidth(page) + page.margins.right,
        bottom = effectiveContentHeight(page) + page.margins.bottom,
    )

    fun contentLocalBounds(page: VirtualPage): WorldBounds = WorldBounds(
        left = 0f,
        top = 0f,
        right = effectiveContentWidth(page),
        bottom = effectiveContentHeight(page),
    )

    /**
     * Maps page-local world X (anchored at original PDF top-left) to PDF export X (bottom-left origin).
     */
    fun worldToPdfX(page: VirtualPage, worldX: Float): Float =
        worldX + page.margins.left

    /**
     * Maps page-local world Y (top-down, anchored at original PDF top-left) to PDF export Y (bottom-up).
     */
    fun worldToPdfY(page: VirtualPage, worldY: Float): Float =
        totalHeight(page) - (worldY + page.margins.top)

    fun normalizeRotation(degrees: Int): Int {
        val mod = ((degrees % 360) + 360) % 360
        return (mod / 90) * 90
    }
}

/**
 * Unified page representation across Infinite Canvas, Notebook, and PDF modes.
 *
 * Non-destructive rule: page reordering, rotation, soft-deletion, margin expansion,
 * bookmarking, and multi-source imported pages are tracked strictly in metadata.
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
    val pdfSourcePath: String? = null,
    val isBookmarked: Boolean = false,
    val isDeleted: Boolean = false,
) {
    val isPdfPage: Boolean get() = pdfSourcePageIndex != null
}
