package com.bodybth.notelab.feature.editor

import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.ExportResult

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
    val zoomLocked: Boolean = false,
) {
    val activeBrush: BrushConfig
        get() = when (toolType) {
            ToolType.PEN -> penConfig
            ToolType.PENCIL -> pencilConfig
            ToolType.HIGHLIGHTER -> highlighterConfig
            ToolType.ERASER, ToolType.HAND -> penConfig
        }
}

enum class ActivePopover {
    NONE,
    TOOL_OPTIONS,
    COLOR_PALETTE,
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
    val editingPreset: PenPreset? = null,
    val isCreatingPreset: Boolean = false,
    val isPdfSourceMissing: Boolean = false,
    val lastSoftDeletedPageIds: List<String> = emptyList(),
    val exportInitialPageRange: String? = null,
    val isExporting: Boolean = false,
    val exportProgressText: String? = null,
    val lastExportResult: ExportResult? = null,
    val statusMessage: String? = null,
) {
    val currentPage: VirtualPage?
        get() = pages.getOrNull(currentPageIndex) ?: pages.firstOrNull()

    val hasUndoableDeletedPages: Boolean
        get() = lastSoftDeletedPageIds.isNotEmpty()
}
