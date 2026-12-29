package com.bodybth.notelab.feature.editor

import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.EraserMode
import com.bodybth.notelab.core.model.LaserMode
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.ExportResult

enum class PdfSelectSubMode {
    SELECT_TEXT,
    SELECT_REGION,
}

/**
 * Single source of truth for the active drawing/navigation tool shared between the
 * Main Toolbar, Floating Pen Dock, Tool Options Popover, Color Palette Popover, and NoteCanvasView.
 */
data class ActiveToolState(
    val toolType: ToolType = ToolType.PEN,
    val activePresetId: String? = null,
    val penConfig: BrushConfig = UserSettings().penConfig,
    val pencilConfig: BrushConfig = UserSettings().pencilConfig,
    val highlighterConfig: BrushConfig = UserSettings().highlighterConfig,
    val eraserRadiusPx: Float = 18f,
    val eraserMode: EraserMode = EraserMode.STROKE,
    val eraserHighlighterOnly: Boolean = false,
    val shapeType: ShapeType = ShapeType.LINE,
    val shapeColorArgb: Int = 0xFF1A1C1E.toInt(),
    val shapeWidthPx: Float = 3.5f,
    val shapeOpacity: Float = 1.0f,
    val shapeFillEnabled: Boolean = false,
    val laserMode: LaserMode = LaserMode.TRAIL,
    val laserColorArgb: Int = 0xFFE53935.toInt(),
    val pdfSelectSubMode: PdfSelectSubMode = PdfSelectSubMode.SELECT_TEXT,
    val zoomLocked: Boolean = false,
) {
    val activeBrush: BrushConfig
        get() = when (toolType) {
            ToolType.PEN -> penConfig
            ToolType.PENCIL -> pencilConfig
            ToolType.HIGHLIGHTER -> highlighterConfig
            ToolType.SHAPES -> BrushConfig(
                toolType = ToolType.SHAPES,
                colorArgb = shapeColorArgb,
                widthPx = shapeWidthPx,
                opacity = shapeOpacity,
            )
            ToolType.ERASER,
            ToolType.HAND,
            ToolType.LASSO,
            ToolType.LASER,
            ToolType.TEXT,
            ToolType.PDF_SELECT,
            -> penConfig
        }
}

enum class ActivePopover {
    NONE,
    TOOL_OPTIONS,
    COLOR_PALETTE,
    LASSO_STYLE,
    SETTINGS,
    PAGE_MARGINS,
    ADD_PAGE,
    DOCUMENT_OVERVIEW,
    JUMP_TO_PAGE,
    CHANGE_TEMPLATE,
    CHANGE_DEFAULT_TEMPLATE,
    DELETED_PAGES,
    EXPORT,
}

data class EditorUiState(
    val isLoading: Boolean = true,
    val document: Document? = null,
    val pages: List<VirtualPage> = emptyList(),
    val deletedPages: List<VirtualPage> = emptyList(),
    val currentPageIndex: Int = 0,
    val loadedInfiniteSnapshot: PageSnapshot? = null,
    val loadVersion: Int = 0,
    val layoutVersion: Int = 0,
    val jumpToPageEvent: Pair<Int, Int>? = null, // (eventId, targetPageIndex)
    val toolState: ActiveToolState = ActiveToolState(),
    val settings: UserSettings = UserSettings(),
    val presets: List<PenPreset> = PenPreset.defaults(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val activePopover: ActivePopover = ActivePopover.NONE,
    val layersPanelOpen: Boolean = false,
    val activePageLayers: List<Layer> = emptyList(),
    val activeLayerId: String = "",
    val layersRefreshTick: Int = 0,
    val lassoSelectedCount: Int = 0,
    val lassoScreenBounds: ScreenRect? = null,
    val lassoIsGrouped: Boolean = false,
    val lassoEditableText: TextElement? = null,
    val lassoEditableImage: com.bodybth.notelab.core.model.ImageElement? = null,
    val lassoEditableStickyNote: com.bodybth.notelab.core.model.StickyNoteElement? = null,
    // Phase 5.2: Active PDF text selection state
    val pdfSelectedPageId: String? = null,
    val pdfTextSelection: com.bodybth.notelab.core.pdf.PdfTextSelectionRange? = null,
    // On-demand PDF text search state (zero cost until user taps Search)
    val searchOpen: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchIndexProgress: com.bodybth.notelab.core.pdf.search.PdfSearchProgress? = null,
    val searchMatches: List<com.bodybth.notelab.core.pdf.search.PdfSearchMatch> = emptyList(),
    val activeSearchMatchIndex: Int = 0,
    val searchError: String? = null,
    val editingPreset: PenPreset? = null,
    val isCreatingPreset: Boolean = false,
    val isPdfSourceMissing: Boolean = false,
    val lastSoftDeletedPageIds: List<String> = emptyList(),
    val exportInitialPageRange: String? = null,
    val isExporting: Boolean = false,
    val exportProgressText: String? = null,
    val lastExportResult: ExportResult? = null,
    val corruptedPageAlert: CorruptedPageAlert? = null,
    val statusMessage: String? = null,
) {
    val currentPage: VirtualPage?
        get() = pages.getOrNull(currentPageIndex) ?: pages.firstOrNull()

    val hasUndoableDeletedPages: Boolean
        get() = lastSoftDeletedPageIds.isNotEmpty()
}

data class CorruptedPageAlert(
    val pageId: String,
    val backupPath: String,
    val cause: String,
)
