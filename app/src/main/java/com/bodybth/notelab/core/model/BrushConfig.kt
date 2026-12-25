package com.bodybth.notelab.core.model

data class BrushConfig(
    val toolType: ToolType,
    val colorArgb: Int,
    val widthPx: Float,
    val opacity: Float = 1f,
    val softness: Float = 0.55f,
    val adaptiveWidth: Boolean = false,
)

data class PenPreset(
    val id: String,
    val name: String,
    val toolType: ToolType,
    val colorArgb: Int,
    val widthPx: Float,
    val opacity: Float = 1f,
    val softness: Float = 0.55f,
    val adaptiveWidth: Boolean = false,
    val orderIndex: Int = 0,
) {
    fun toBrushConfig(): BrushConfig = BrushConfig(
        toolType = toolType,
        colorArgb = colorArgb,
        widthPx = widthPx,
        opacity = opacity,
        softness = softness,
        adaptiveWidth = adaptiveWidth,
    )

    companion object {
        fun defaults(): List<PenPreset> = listOf(
            PenPreset(
                id = "preset_black_03",
                name = "Black 0.3",
                toolType = ToolType.PEN,
                colorArgb = 0xFF1A1C1E.toInt(),
                widthPx = 3.0f,
                opacity = 1f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 0,
            ),
            PenPreset(
                id = "preset_blue_035",
                name = "Blue 0.35",
                toolType = ToolType.PEN,
                colorArgb = 0xFF1565C0.toInt(),
                widthPx = 3.5f,
                opacity = 1f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 1,
            ),
            PenPreset(
                id = "preset_red_05",
                name = "Red 0.5",
                toolType = ToolType.PEN,
                colorArgb = 0xFFC62828.toInt(),
                widthPx = 5.0f,
                opacity = 1f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 2,
            ),
            PenPreset(
                id = "preset_graphite",
                name = "Pencil 0.6",
                toolType = ToolType.PENCIL,
                colorArgb = 0xFF37474F.toInt(),
                widthPx = 6.0f,
                opacity = 0.85f,
                softness = 0.65f,
                adaptiveWidth = false,
                orderIndex = 3,
            ),
            PenPreset(
                id = "preset_yellow_hl",
                name = "Yellow HL",
                toolType = ToolType.HIGHLIGHTER,
                colorArgb = 0xFFFFEE58.toInt(),
                widthPx = 22.0f,
                opacity = 0.42f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 4,
            ),
        )
    }
}

enum class DockEdge {
    TOP,
    BOTTOM,
    LEFT,
    RIGHT,
}

enum class WristGuardEdge {
    BOTTOM,
    LEFT,
    RIGHT,
}

enum class DockOrientation {
    HORIZONTAL,
    VERTICAL,
}

data class UserSettings(
    val antiPalmGraceMs: Long = 80L,
    val antiPalmDistanceDp: Float = 12f,
    val wristGuardEnabled: Boolean = false,
    val wristGuardEdge: WristGuardEdge = WristGuardEdge.BOTTOM,
    val wristGuardSizeDp: Float = 140f,
    val wristGuardOpacity: Float = 0.35f,
    val zoomLockBlocksPan: Boolean = false,
    val adaptiveStrokeWidthDefault: Boolean = false,
    val toolbarEdge: DockEdge = DockEdge.TOP,
    val showFloatingPenDock: Boolean = true,
    val floatingDockOrientation: DockOrientation = DockOrientation.HORIZONTAL,
    val floatingDockOffsetX: Float = 24f,
    val floatingDockOffsetY: Float = 96f,
    val darkCanvasBackground: Boolean = false,
    val minZoom: Float = 0.25f,
    val maxZoom: Float = 8.0f,
    val showPerformanceOverlay: Boolean = false,
    val penConfig: BrushConfig = BrushConfig(
        toolType = ToolType.PEN,
        colorArgb = 0xFF1A1C1E.toInt(),
        widthPx = 3.5f,
        opacity = 1.0f,
        softness = 0f,
        adaptiveWidth = false,
    ),
    val pencilConfig: BrushConfig = BrushConfig(
        toolType = ToolType.PENCIL,
        colorArgb = 0xFF37474F.toInt(),
        widthPx = 6.0f,
        opacity = 0.85f,
        softness = 0.65f,
        adaptiveWidth = false,
    ),
    val highlighterConfig: BrushConfig = BrushConfig(
        toolType = ToolType.HIGHLIGHTER,
        colorArgb = 0xFFFFEE58.toInt(),
        widthPx = 22.0f,
        opacity = 0.42f,
        softness = 0f,
        adaptiveWidth = false,
    ),
    val eraserRadiusPx: Float = 18f,
    val recentColors: List<Int> = listOf(
        0xFF1A1C1E.toInt(),
        0xFF1565C0.toInt(),
        0xFFC62828.toInt(),
        0xFF2E7D32.toInt(),
        0xFFFFEE58.toInt(),
        0xFF6A1B9A.toInt(),
    ),
    val favoriteColors: List<Int> = listOf(
        0xFF1A1C1E.toInt(),
        0xFF1565C0.toInt(),
        0xFFC62828.toInt(),
        0xFF2E7D32.toInt(),
    ),
)
