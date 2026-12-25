package com.bodybth.notelab.feature.editor

import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage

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
}

data class EditorUiState(
    val isLoading: Boolean = true,
    val document: Document? = null,
    val page: VirtualPage? = null,
    val loadedSnapshot: PageSnapshot? = null,
    val loadVersion: Int = 0,
    val toolState: ActiveToolState = ActiveToolState(),
    val settings: UserSettings = UserSettings(),
    val presets: List<PenPreset> = PenPreset.defaults(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val activePopover: ActivePopover = ActivePopover.NONE,
    val editingPreset: PenPreset? = null,
    val isCreatingPreset: Boolean = false,
    val statusMessage: String? = null,
)
