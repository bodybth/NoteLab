package com.bodybth.notelab.core.model

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Single conversion & formatting source of truth between human-readable millimeter stroke widths
 * shown across the entire UI (Main Toolbar popover, Floating Pen Dock badges, Add/Edit Preset dialog)
 * and world-space stroke widths rendered by the engine.
 */
object StrokeThickness {
    const val WORLD_PX_PER_MM = 10f

    const val PEN_MIN_MM = 0.15f
    const val PEN_MAX_MM = 5.0f

    const val HIGHLIGHTER_MIN_MM = 1.0f
    const val HIGHLIGHTER_MAX_MM = 12.0f

    fun pxToMm(widthPx: Float): Float = widthPx / WORLD_PX_PER_MM

    fun mmToPx(widthMm: Float): Float = widthMm * WORLD_PX_PER_MM

    fun rangeMmFor(toolType: ToolType): ClosedFloatingPointRange<Float> =
        if (toolType == ToolType.HIGHLIGHTER) {
            HIGHLIGHTER_MIN_MM..HIGHLIGHTER_MAX_MM
        } else {
            PEN_MIN_MM..PEN_MAX_MM
        }

    fun quickSizesMmFor(toolType: ToolType): List<Float> =
        if (toolType == ToolType.HIGHLIGHTER) {
            listOf(1.5f, 2.2f, 3.5f, 6.0f)
        } else {
            listOf(0.2f, 0.35f, 0.5f, 1.0f)
        }

    fun clampMm(toolType: ToolType, widthMm: Float): Float {
        val range = rangeMmFor(toolType)
        return widthMm.coerceIn(range.start, range.endInclusive)
    }

    /**
     * Compact millimeter number for dock badges & quick chips (e.g. `0.3`, `0.35`, `1.2`, `2.2`).
     * Always uses Locale.US digits and decimal separator.
     */
    fun formatCompactMm(widthMm: Float): String {
        val roundedHundredths = (widthMm * 100f).roundToInt()
        return when {
            roundedHundredths % 10 == 0 -> String.format(Locale.US, "%.1f", roundedHundredths / 100f)
            else -> String.format(Locale.US, "%.2f", roundedHundredths / 100f)
        }
    }

    /**
     * Slider label with unit (e.g. `0.35 mm`, `0.5 mm`, `2.2 mm`).
     */
    fun formatMmWithUnit(widthMm: Float): String = "${formatCompactMm(widthMm)} mm"
}

data class BrushConfig(
    val toolType: ToolType,
    val colorArgb: Int,
    val widthPx: Float,
    val opacity: Float = 1f,
    val softness: Float = 0.55f,
    val adaptiveWidth: Boolean = false,
) {
    val widthMm: Float get() = StrokeThickness.pxToMm(widthPx)
}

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
    val widthMm: Float get() = StrokeThickness.pxToMm(widthPx)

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
                name = "Black 0.3 mm",
                toolType = ToolType.PEN,
                colorArgb = 0xFF1A1C1E.toInt(),
                widthPx = StrokeThickness.mmToPx(0.3f),
                opacity = 1f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 0,
            ),
            PenPreset(
                id = "preset_blue_035",
                name = "Blue 0.35 mm",
                toolType = ToolType.PEN,
                colorArgb = 0xFF1565C0.toInt(),
                widthPx = StrokeThickness.mmToPx(0.35f),
                opacity = 1f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 1,
            ),
            PenPreset(
                id = "preset_red_05",
                name = "Red 0.5 mm",
                toolType = ToolType.PEN,
                colorArgb = 0xFFC62828.toInt(),
                widthPx = StrokeThickness.mmToPx(0.5f),
                opacity = 1f,
                softness = 0f,
                adaptiveWidth = false,
                orderIndex = 2,
            ),
            PenPreset(
                id = "preset_graphite",
                name = "Pencil 0.6 mm",
                toolType = ToolType.PENCIL,
                colorArgb = 0xFF37474F.toInt(),
                widthPx = StrokeThickness.mmToPx(0.6f),
                opacity = 0.85f,
                softness = 0.65f,
                adaptiveWidth = false,
                orderIndex = 3,
            ),
            PenPreset(
                id = "preset_yellow_hl",
                name = "Yellow 2.2 mm",
                toolType = ToolType.HIGHLIGHTER,
                colorArgb = 0xFFFFEE58.toInt(),
                widthPx = StrokeThickness.mmToPx(2.2f),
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

enum class PdfRenderQuality {
    HIGH_ARGB_8888,
    MEMORY_SAVER_RGB_565,
}

enum class TwoFingerTapAction {
    UNDO,
    REDO,
    TOGGLE_HAND_MODE,
    DISABLED,
}

enum class ThreeFingerTapAction {
    REDO,
    TOGGLE_WRIST_GUARD,
    TOGGLE_FULLSCREEN,
    DISABLED,
}

enum class HandDoubleTapAction {
    FIT_PAGE_WIDTH,
    RESET_ZOOM_100,
    DISABLED,
}

enum class ToolbarShortcut {
    SHAPES,
    TEXT,
    PDF_SELECT,
    LASER,
    INSERT_IMAGE,
    ZOOM_LOCK,
    WRIST_GUARD,
    TIMER,
    FULLSCREEN_FOCUS;

    companion object {
        fun defaultVisible(): Set<ToolbarShortcut> = entries.toSet()
    }
}

enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    ARABIC("ar"),
}

data class UserSettings(
    val antiPalmGraceMs: Long = 80L,
    val antiPalmDistanceDp: Float = 12f,
    val wristGuardEnabled: Boolean = false,
    val wristGuardEdge: WristGuardEdge = WristGuardEdge.BOTTOM,
    val wristGuardSizeDp: Float = 140f,
    val wristGuardOpacity: Float = 0.35f,
    val editorImmersiveMode: Boolean = true,
    val zoomLockBlocksPan: Boolean = false,
    val adaptiveStrokeWidthDefault: Boolean = false,
    val toolbarEdge: DockEdge = DockEdge.TOP,
    val showFloatingPenDock: Boolean = true,
    val floatingDockOrientation: DockOrientation = DockOrientation.HORIZONTAL,
    val floatingDockNormX: Float = 0.04f,
    val floatingDockNormY: Float = 0.14f,
    val darkCanvasBackground: Boolean = false,
    val freeMovementOfPaper: Boolean = false,
    val minZoom: Float = 0.25f,
    val maxZoom: Float = 8.0f,
    val showPerformanceOverlay: Boolean = false,
    val pdfRenderQuality: PdfRenderQuality = PdfRenderQuality.HIGH_ARGB_8888,
    val useFrontBufferedRenderer: Boolean = false,
    val quickNotePaperSize: PaperSize = PaperSize.A4_PORTRAIT,
    val quickNoteTemplate: PageTemplateType = PageTemplateType.LINED,
    val quickNotePaperTint: PaperTint = PaperTint.WARM_CREAM,
    val quickNoteSpacing: TemplateSpacing = TemplateSpacing.MEDIUM,
    val slideToAddNewPage: Boolean = true,
    val autoAddPageAtBottom: Boolean = true,
    val recentTemplates: List<PageTemplateType> = listOf(
        PageTemplateType.LINED,
        PageTemplateType.GRID,
        PageTemplateType.BLANK,
    ),
    val librarySortOrder: LibrarySortOrder = LibrarySortOrder.LAST_MODIFIED,
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID,
    // Phase 6: Document Lock, Custom Gestures, Custom Toolbar Shortcuts & Language
    val pinHash: String? = null,
    val failedPinAttempts: Int = 0,
    val pinLockoutUntilEpochMs: Long = 0L,
    val biometricUnlockEnabled: Boolean = true,
    val autoRelockOnBackground: Boolean = true,
    val twoFingerTapAction: TwoFingerTapAction = TwoFingerTapAction.UNDO,
    val threeFingerTapAction: ThreeFingerTapAction = ThreeFingerTapAction.REDO,
    val handDoubleTapAction: HandDoubleTapAction = HandDoubleTapAction.FIT_PAGE_WIDTH,
    val visibleToolbarShortcuts: Set<ToolbarShortcut> = ToolbarShortcut.defaultVisible(),
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val penConfig: BrushConfig = BrushConfig(
        toolType = ToolType.PEN,
        colorArgb = 0xFF1A1C1E.toInt(),
        widthPx = StrokeThickness.mmToPx(0.35f),
        opacity = 1.0f,
        softness = 0f,
        adaptiveWidth = false,
    ),
    val pencilConfig: BrushConfig = BrushConfig(
        toolType = ToolType.PENCIL,
        colorArgb = 0xFF37474F.toInt(),
        widthPx = StrokeThickness.mmToPx(0.6f),
        opacity = 0.85f,
        softness = 0.65f,
        adaptiveWidth = false,
    ),
    val highlighterConfig: BrushConfig = BrushConfig(
        toolType = ToolType.HIGHLIGHTER,
        colorArgb = 0xFFFFEE58.toInt(),
        widthPx = StrokeThickness.mmToPx(2.2f),
        opacity = 0.42f,
        softness = 0f,
        adaptiveWidth = false,
    ),
    val eraserRadiusPx: Float = 18f,
    val eraserMode: EraserMode = EraserMode.STROKE,
    val eraserHighlighterOnly: Boolean = false,
    val autoShapeSnapEnabled: Boolean = true,
    val autoShapeSnapHoldMs: Long = 400L,
    val shapeType: ShapeType = ShapeType.LINE,
    val shapeColorArgb: Int = 0xFF1565C0.toInt(),
    val shapeWidthPx: Float = StrokeThickness.mmToPx(0.4f),
    val shapeOpacity: Float = 1.0f,
    val shapeFillEnabled: Boolean = false,
    val laserMode: LaserMode = LaserMode.TRAIL,
    val laserColorArgb: Int = 0xFFEF4444.toInt(),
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
