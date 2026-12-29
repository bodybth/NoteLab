package com.bodybth.notelab.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.DockOrientation
import com.bodybth.notelab.core.model.EraserMode
import com.bodybth.notelab.core.model.LaserMode
import com.bodybth.notelab.core.model.LibrarySortOrder
import com.bodybth.notelab.core.model.LibraryViewMode
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfRenderQuality
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.WristGuardEdge
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.noteLabDataStore: DataStore<Preferences> by preferencesDataStore(name = "notelab_prefs")

class PreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.noteLabDataStore

    val settingsFlow: Flow<UserSettings> = dataStore.data.map { prefs -> extractSettings(prefs) }

    val penPresetsFlow: Flow<List<PenPreset>> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_PEN_PRESETS]
        if (raw.isNullOrBlank()) {
            PenPreset.defaults()
        } else {
            decodePresets(raw).ifEmpty { PenPreset.defaults() }
        }
    }

    suspend fun getCurrentSettingsOnce(): UserSettings = settingsFlow.first()

    suspend fun getCurrentPresetsOnce(): List<PenPreset> = penPresetsFlow.first()

    val openTabsFlow: Flow<List<com.bodybth.notelab.core.model.OpenTab>> = dataStore.data.map { prefs ->
        com.bodybth.notelab.core.model.TabWorkspaceController.deserializeTabs(prefs[KEY_OPEN_TABS].orEmpty())
    }

    suspend fun saveOpenTabs(tabs: List<com.bodybth.notelab.core.model.OpenTab>) {
        dataStore.edit { prefs ->
            prefs[KEY_OPEN_TABS] = com.bodybth.notelab.core.model.TabWorkspaceController.serializeTabs(tabs)
        }
    }

    suspend fun recordRecentTemplate(template: PageTemplateType) {
        updateSettings { s ->
            val updated = (listOf(template) + s.recentTemplates.filterNot { it == template }).take(5)
            s.copy(recentTemplates = updated)
        }
    }

    suspend fun restoreBackupPreferences(settings: UserSettings?, presets: List<PenPreset>?) {
        if (settings != null) {
            updateSettings { settings }
        }
        if (!presets.isNullOrEmpty()) {
            savePresets(presets)
        }
    }

    suspend fun recordFailedPinAttempt(nowMs: Long = System.currentTimeMillis()) {
        updateSettings { cur ->
            val upd = com.bodybth.notelab.core.security.PinLockoutPolicy.onFailedAttempt(
                currentFailedAttempts = cur.failedPinAttempts,
                nowMs = nowMs,
            )
            cur.copy(
                failedPinAttempts = upd.failedAttempts,
                pinLockoutUntilEpochMs = upd.lockoutUntilEpochMs,
            )
        }
    }

    suspend fun resetPinLockoutAndUpgradeHash(upgradedHash: String? = null) {
        updateSettings { cur ->
            val reset = com.bodybth.notelab.core.security.PinLockoutPolicy.reset()
            cur.copy(
                pinHash = upgradedHash ?: cur.pinHash,
                failedPinAttempts = reset.failedAttempts,
                pinLockoutUntilEpochMs = reset.lockoutUntilEpochMs,
            )
        }
    }

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings) {
        dataStore.edit { prefs ->
            val current = extractSettings(prefs)
            val next = transform(current)
            prefs[KEY_ANTI_PALM_GRACE_MS] = next.antiPalmGraceMs
            prefs[KEY_ANTI_PALM_DIST_DP] = next.antiPalmDistanceDp
            prefs[KEY_WRIST_GUARD_ENABLED] = next.wristGuardEnabled
            prefs[KEY_WRIST_GUARD_EDGE] = next.wristGuardEdge.name
            prefs[KEY_WRIST_GUARD_SIZE_DP] = next.wristGuardSizeDp
            prefs[KEY_WRIST_GUARD_OPACITY] = next.wristGuardOpacity
            prefs[KEY_EDITOR_IMMERSIVE_MODE] = next.editorImmersiveMode
            prefs[KEY_ZOOM_LOCK_BLOCKS_PAN] = next.zoomLockBlocksPan
            prefs[KEY_ADAPTIVE_WIDTH_DEFAULT] = next.adaptiveStrokeWidthDefault
            prefs[KEY_TOOLBAR_EDGE] = next.toolbarEdge.name
            prefs[KEY_SHOW_FLOATING_DOCK] = next.showFloatingPenDock
            prefs[KEY_FLOATING_DOCK_ORIENTATION] = next.floatingDockOrientation.name
            prefs[KEY_FLOATING_DOCK_NORM_X] = next.floatingDockNormX.coerceIn(0f, 1f)
            prefs[KEY_FLOATING_DOCK_NORM_Y] = next.floatingDockNormY.coerceIn(0f, 1f)
            prefs[KEY_DARK_CANVAS_BG] = next.darkCanvasBackground
            prefs[KEY_FREE_MOVEMENT_OF_PAPER] = next.freeMovementOfPaper
            prefs[KEY_MIN_ZOOM] = next.minZoom
            prefs[KEY_MAX_ZOOM] = next.maxZoom
            prefs[KEY_SHOW_PERF_OVERLAY] = next.showPerformanceOverlay
            prefs[KEY_PDF_RENDER_QUALITY] = next.pdfRenderQuality.name
            prefs[KEY_USE_FRONT_BUFFERED] = next.useFrontBufferedRenderer

            prefs[KEY_QUICK_NOTE_SIZE] = next.quickNotePaperSize.code
            prefs[KEY_QUICK_NOTE_TEMPLATE] = next.quickNoteTemplate.code
            prefs[KEY_QUICK_NOTE_TINT] = next.quickNotePaperTint.code
            prefs[KEY_QUICK_NOTE_SPACING] = next.quickNoteSpacing.code
            prefs[KEY_SLIDE_TO_ADD_PAGE] = next.slideToAddNewPage
            prefs[KEY_AUTO_ADD_PAGE] = next.autoAddPageAtBottom
            prefs[KEY_RECENT_TEMPLATES] = next.recentTemplates.joinToString(",") { it.code.toString() }
            prefs[KEY_LIBRARY_SORT_ORDER] = next.librarySortOrder.name
            prefs[KEY_LIBRARY_VIEW_MODE] = next.libraryViewMode.name

            if (next.pinHash == null) {
                prefs.remove(KEY_PIN_HASH)
            } else {
                prefs[KEY_PIN_HASH] = next.pinHash
            }
            prefs[KEY_FAILED_PIN_ATTEMPTS] = next.failedPinAttempts.coerceAtLeast(0)
            prefs[KEY_PIN_LOCKOUT_UNTIL_MS] = next.pinLockoutUntilEpochMs.coerceAtLeast(0L)
            prefs[KEY_BIOMETRIC_UNLOCK] = next.biometricUnlockEnabled
            prefs[KEY_AUTO_RELOCK_BG] = next.autoRelockOnBackground
            prefs[KEY_TWO_FINGER_TAP] = next.twoFingerTapAction.name
            prefs[KEY_THREE_FINGER_TAP] = next.threeFingerTapAction.name
            prefs[KEY_HAND_DOUBLE_TAP] = next.handDoubleTapAction.name
            prefs[KEY_VISIBLE_SHORTCUTS] = next.visibleToolbarShortcuts.joinToString(",") { it.name }
            prefs[KEY_APP_LANGUAGE] = next.appLanguage.name

            prefs[KEY_PEN_COLOR] = next.penConfig.colorArgb
            prefs[KEY_PEN_WIDTH] = next.penConfig.widthPx
            prefs[KEY_PEN_OPACITY] = next.penConfig.opacity
            prefs[KEY_PEN_ADAPTIVE] = next.penConfig.adaptiveWidth

            prefs[KEY_PENCIL_COLOR] = next.pencilConfig.colorArgb
            prefs[KEY_PENCIL_WIDTH] = next.pencilConfig.widthPx
            prefs[KEY_PENCIL_OPACITY] = next.pencilConfig.opacity
            prefs[KEY_PENCIL_SOFTNESS] = next.pencilConfig.softness
            prefs[KEY_PENCIL_ADAPTIVE] = next.pencilConfig.adaptiveWidth

            prefs[KEY_HL_COLOR] = next.highlighterConfig.colorArgb
            prefs[KEY_HL_WIDTH] = next.highlighterConfig.widthPx
            prefs[KEY_HL_OPACITY] = next.highlighterConfig.opacity
            prefs[KEY_HL_ADAPTIVE] = next.highlighterConfig.adaptiveWidth

            prefs[KEY_ERASER_RADIUS] = next.eraserRadiusPx
            prefs[KEY_ERASER_MODE] = next.eraserMode.name
            prefs[KEY_ERASER_HL_ONLY] = next.eraserHighlighterOnly
            prefs[KEY_AUTO_SHAPE_SNAP] = next.autoShapeSnapEnabled
            prefs[KEY_AUTO_SHAPE_HOLD_MS] = next.autoShapeSnapHoldMs
            prefs[KEY_SHAPE_TYPE] = next.shapeType.id.toInt()
            prefs[KEY_SHAPE_COLOR] = next.shapeColorArgb
            prefs[KEY_SHAPE_WIDTH] = next.shapeWidthPx
            prefs[KEY_SHAPE_OPACITY] = next.shapeOpacity
            prefs[KEY_SHAPE_FILL] = next.shapeFillEnabled
            prefs[KEY_LASER_MODE] = next.laserMode.name
            prefs[KEY_LASER_COLOR] = next.laserColorArgb
            prefs[KEY_RECENT_COLORS] = encodeColorList(next.recentColors)
            prefs[KEY_FAVORITE_COLORS] = encodeColorList(next.favoriteColors)
        }
    }

    suspend fun savePresets(presets: List<PenPreset>) {
        dataStore.edit { prefs ->
            prefs[KEY_PEN_PRESETS] = encodePresets(presets)
        }
    }

    private fun extractSettings(prefs: Preferences): UserSettings {
        val defaults = UserSettings()
        return UserSettings(
            antiPalmGraceMs = prefs[KEY_ANTI_PALM_GRACE_MS] ?: defaults.antiPalmGraceMs,
            antiPalmDistanceDp = prefs[KEY_ANTI_PALM_DIST_DP] ?: defaults.antiPalmDistanceDp,
            wristGuardEnabled = prefs[KEY_WRIST_GUARD_ENABLED] ?: defaults.wristGuardEnabled,
            wristGuardEdge = prefs[KEY_WRIST_GUARD_EDGE]?.let { runCatching { WristGuardEdge.valueOf(it) }.getOrNull() }
                ?: defaults.wristGuardEdge,
            wristGuardSizeDp = prefs[KEY_WRIST_GUARD_SIZE_DP] ?: defaults.wristGuardSizeDp,
            wristGuardOpacity = prefs[KEY_WRIST_GUARD_OPACITY] ?: defaults.wristGuardOpacity,
            editorImmersiveMode = prefs[KEY_EDITOR_IMMERSIVE_MODE] ?: defaults.editorImmersiveMode,
            zoomLockBlocksPan = prefs[KEY_ZOOM_LOCK_BLOCKS_PAN] ?: defaults.zoomLockBlocksPan,
            adaptiveStrokeWidthDefault = prefs[KEY_ADAPTIVE_WIDTH_DEFAULT] ?: defaults.adaptiveStrokeWidthDefault,
            toolbarEdge = prefs[KEY_TOOLBAR_EDGE]?.let { runCatching { DockEdge.valueOf(it) }.getOrNull() }
                ?: defaults.toolbarEdge,
            showFloatingPenDock = prefs[KEY_SHOW_FLOATING_DOCK] ?: defaults.showFloatingPenDock,
            floatingDockOrientation = prefs[KEY_FLOATING_DOCK_ORIENTATION]
                ?.let { runCatching { DockOrientation.valueOf(it) }.getOrNull() }
                ?: defaults.floatingDockOrientation,
            floatingDockNormX = (prefs[KEY_FLOATING_DOCK_NORM_X] ?: defaults.floatingDockNormX).coerceIn(0f, 1f),
            floatingDockNormY = (prefs[KEY_FLOATING_DOCK_NORM_Y] ?: defaults.floatingDockNormY).coerceIn(0f, 1f),
            darkCanvasBackground = prefs[KEY_DARK_CANVAS_BG] ?: defaults.darkCanvasBackground,
            freeMovementOfPaper = prefs[KEY_FREE_MOVEMENT_OF_PAPER] ?: defaults.freeMovementOfPaper,
            minZoom = prefs[KEY_MIN_ZOOM] ?: defaults.minZoom,
            maxZoom = prefs[KEY_MAX_ZOOM] ?: defaults.maxZoom,
            showPerformanceOverlay = prefs[KEY_SHOW_PERF_OVERLAY] ?: defaults.showPerformanceOverlay,
            pdfRenderQuality = prefs[KEY_PDF_RENDER_QUALITY]
                ?.let { runCatching { PdfRenderQuality.valueOf(it) }.getOrNull() }
                ?: defaults.pdfRenderQuality,
            useFrontBufferedRenderer = prefs[KEY_USE_FRONT_BUFFERED] ?: defaults.useFrontBufferedRenderer,
            quickNotePaperSize = prefs[KEY_QUICK_NOTE_SIZE]?.let { PaperSize.fromCode(it) }
                ?: defaults.quickNotePaperSize,
            quickNoteTemplate = prefs[KEY_QUICK_NOTE_TEMPLATE]?.let { PageTemplateType.fromCode(it) }
                ?: defaults.quickNoteTemplate,
            quickNotePaperTint = prefs[KEY_QUICK_NOTE_TINT]?.let { PaperTint.fromCode(it) }
                ?: defaults.quickNotePaperTint,
            quickNoteSpacing = prefs[KEY_QUICK_NOTE_SPACING]?.let { TemplateSpacing.fromCode(it) }
                ?: defaults.quickNoteSpacing,
            slideToAddNewPage = prefs[KEY_SLIDE_TO_ADD_PAGE] ?: defaults.slideToAddNewPage,
            autoAddPageAtBottom = prefs[KEY_AUTO_ADD_PAGE] ?: defaults.autoAddPageAtBottom,
            recentTemplates = decodeRecentTemplates(prefs[KEY_RECENT_TEMPLATES]) ?: defaults.recentTemplates,
            librarySortOrder = prefs[KEY_LIBRARY_SORT_ORDER]
                ?.let { runCatching { LibrarySortOrder.valueOf(it) }.getOrNull() }
                ?: defaults.librarySortOrder,
            libraryViewMode = prefs[KEY_LIBRARY_VIEW_MODE]
                ?.let { runCatching { LibraryViewMode.valueOf(it) }.getOrNull() }
                ?: defaults.libraryViewMode,
            pinHash = prefs[KEY_PIN_HASH]?.takeIf { it.isNotBlank() },
            failedPinAttempts = (prefs[KEY_FAILED_PIN_ATTEMPTS] ?: 0).coerceAtLeast(0),
            pinLockoutUntilEpochMs = (prefs[KEY_PIN_LOCKOUT_UNTIL_MS] ?: 0L).coerceAtLeast(0L),
            biometricUnlockEnabled = prefs[KEY_BIOMETRIC_UNLOCK] ?: defaults.biometricUnlockEnabled,
            autoRelockOnBackground = prefs[KEY_AUTO_RELOCK_BG] ?: defaults.autoRelockOnBackground,
            twoFingerTapAction = prefs[KEY_TWO_FINGER_TAP]
                ?.let { runCatching { com.bodybth.notelab.core.model.TwoFingerTapAction.valueOf(it) }.getOrNull() }
                ?: defaults.twoFingerTapAction,
            threeFingerTapAction = prefs[KEY_THREE_FINGER_TAP]
                ?.let { runCatching { com.bodybth.notelab.core.model.ThreeFingerTapAction.valueOf(it) }.getOrNull() }
                ?: defaults.threeFingerTapAction,
            handDoubleTapAction = prefs[KEY_HAND_DOUBLE_TAP]
                ?.let { runCatching { com.bodybth.notelab.core.model.HandDoubleTapAction.valueOf(it) }.getOrNull() }
                ?: defaults.handDoubleTapAction,
            visibleToolbarShortcuts = decodeToolbarShortcuts(prefs[KEY_VISIBLE_SHORTCUTS])
                ?: defaults.visibleToolbarShortcuts,
            appLanguage = prefs[KEY_APP_LANGUAGE]
                ?.let { runCatching { com.bodybth.notelab.core.model.AppLanguage.valueOf(it) }.getOrNull() }
                ?: defaults.appLanguage,
            penConfig = BrushConfig(
                toolType = ToolType.PEN,
                colorArgb = prefs[KEY_PEN_COLOR] ?: defaults.penConfig.colorArgb,
                widthPx = prefs[KEY_PEN_WIDTH] ?: defaults.penConfig.widthPx,
                opacity = prefs[KEY_PEN_OPACITY] ?: defaults.penConfig.opacity,
                softness = 0f,
                adaptiveWidth = prefs[KEY_PEN_ADAPTIVE] ?: defaults.penConfig.adaptiveWidth,
            ),
            pencilConfig = BrushConfig(
                toolType = ToolType.PENCIL,
                colorArgb = prefs[KEY_PENCIL_COLOR] ?: defaults.pencilConfig.colorArgb,
                widthPx = prefs[KEY_PENCIL_WIDTH] ?: defaults.pencilConfig.widthPx,
                opacity = prefs[KEY_PENCIL_OPACITY] ?: defaults.pencilConfig.opacity,
                softness = prefs[KEY_PENCIL_SOFTNESS] ?: defaults.pencilConfig.softness,
                adaptiveWidth = prefs[KEY_PENCIL_ADAPTIVE] ?: defaults.pencilConfig.adaptiveWidth,
            ),
            highlighterConfig = BrushConfig(
                toolType = ToolType.HIGHLIGHTER,
                colorArgb = prefs[KEY_HL_COLOR] ?: defaults.highlighterConfig.colorArgb,
                widthPx = prefs[KEY_HL_WIDTH] ?: defaults.highlighterConfig.widthPx,
                opacity = prefs[KEY_HL_OPACITY] ?: defaults.highlighterConfig.opacity,
                softness = 0f,
                adaptiveWidth = prefs[KEY_HL_ADAPTIVE] ?: defaults.highlighterConfig.adaptiveWidth,
            ),
            eraserRadiusPx = prefs[KEY_ERASER_RADIUS] ?: defaults.eraserRadiusPx,
            eraserMode = prefs[KEY_ERASER_MODE]?.let { runCatching { EraserMode.valueOf(it) }.getOrNull() }
                ?: defaults.eraserMode,
            eraserHighlighterOnly = prefs[KEY_ERASER_HL_ONLY] ?: defaults.eraserHighlighterOnly,
            autoShapeSnapEnabled = prefs[KEY_AUTO_SHAPE_SNAP] ?: defaults.autoShapeSnapEnabled,
            autoShapeSnapHoldMs = prefs[KEY_AUTO_SHAPE_HOLD_MS] ?: defaults.autoShapeSnapHoldMs,
            shapeType = prefs[KEY_SHAPE_TYPE]?.let { ShapeType.fromId(it.toByte()) } ?: defaults.shapeType,
            shapeColorArgb = prefs[KEY_SHAPE_COLOR] ?: defaults.shapeColorArgb,
            shapeWidthPx = prefs[KEY_SHAPE_WIDTH] ?: defaults.shapeWidthPx,
            shapeOpacity = prefs[KEY_SHAPE_OPACITY] ?: defaults.shapeOpacity,
            shapeFillEnabled = prefs[KEY_SHAPE_FILL] ?: defaults.shapeFillEnabled,
            laserMode = prefs[KEY_LASER_MODE]?.let { runCatching { LaserMode.valueOf(it) }.getOrNull() }
                ?: defaults.laserMode,
            laserColorArgb = prefs[KEY_LASER_COLOR] ?: defaults.laserColorArgb,
            recentColors = decodeColorList(prefs[KEY_RECENT_COLORS]) ?: defaults.recentColors,
            favoriteColors = decodeColorList(prefs[KEY_FAVORITE_COLORS]) ?: defaults.favoriteColors,
        )
    }

    private fun decodeToolbarShortcuts(raw: String?): Set<com.bodybth.notelab.core.model.ToolbarShortcut>? {
        if (raw == null) return null
        if (raw.isBlank()) return emptySet()
        return raw.split(",").mapNotNull {
            runCatching { com.bodybth.notelab.core.model.ToolbarShortcut.valueOf(it.trim()) }.getOrNull()
        }.toSet()
    }

    private fun decodeRecentTemplates(raw: String?): List<PageTemplateType>? {
        if (raw == null) return null
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.toIntOrNull()?.let { c -> PageTemplateType.fromCode(c) } }
    }

    private fun encodeColorList(colors: List<Int>): String =
        colors.joinToString(",") { it.toString() }

    private fun decodeColorList(raw: String?): List<Int>? {
        if (raw == null) return null
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.toIntOrNull() }
    }

    private fun encodePresets(presets: List<PenPreset>): String {
        val array = JSONArray()
        presets.forEachIndexed { index, preset ->
            val obj = JSONObject()
            obj.put("id", preset.id)
            obj.put("name", preset.name)
            obj.put("toolType", preset.toolType.id.toInt())
            obj.put("colorArgb", preset.colorArgb)
            obj.put("widthPx", preset.widthPx.toDouble())
            obj.put("opacity", preset.opacity.toDouble())
            obj.put("softness", preset.softness.toDouble())
            obj.put("adaptiveWidth", preset.adaptiveWidth)
            obj.put("orderIndex", index)
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodePresets(raw: String): List<PenPreset> {
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        PenPreset(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            toolType = ToolType.fromId(obj.getInt("toolType").toByte()),
                            colorArgb = obj.getInt("colorArgb"),
                            widthPx = obj.getDouble("widthPx").toFloat(),
                            opacity = obj.getDouble("opacity").toFloat(),
                            softness = obj.optDouble("softness", 0.55).toFloat(),
                            adaptiveWidth = obj.optBoolean("adaptiveWidth", false),
                            orderIndex = obj.optInt("orderIndex", i),
                        ),
                    )
                }
            }.sortedBy { it.orderIndex }
        }.getOrElse { emptyList() }
    }

    companion object {
        private val KEY_ANTI_PALM_GRACE_MS = longPreferencesKey("anti_palm_grace_ms")
        private val KEY_ANTI_PALM_DIST_DP = floatPreferencesKey("anti_palm_dist_dp")
        private val KEY_WRIST_GUARD_ENABLED = booleanPreferencesKey("wrist_guard_enabled")
        private val KEY_WRIST_GUARD_EDGE = stringPreferencesKey("wrist_guard_edge")
        private val KEY_WRIST_GUARD_SIZE_DP = floatPreferencesKey("wrist_guard_size_dp")
        private val KEY_WRIST_GUARD_OPACITY = floatPreferencesKey("wrist_guard_opacity")
        private val KEY_EDITOR_IMMERSIVE_MODE = booleanPreferencesKey("editor_immersive_mode")
        private val KEY_ZOOM_LOCK_BLOCKS_PAN = booleanPreferencesKey("zoom_lock_blocks_pan")
        private val KEY_ADAPTIVE_WIDTH_DEFAULT = booleanPreferencesKey("adaptive_width_default")
        private val KEY_TOOLBAR_EDGE = stringPreferencesKey("toolbar_edge")
        private val KEY_SHOW_FLOATING_DOCK = booleanPreferencesKey("show_floating_dock")
        private val KEY_FLOATING_DOCK_ORIENTATION = stringPreferencesKey("floating_dock_orientation")
        private val KEY_FLOATING_DOCK_NORM_X = floatPreferencesKey("floating_dock_norm_x")
        private val KEY_FLOATING_DOCK_NORM_Y = floatPreferencesKey("floating_dock_norm_y")
        private val KEY_DARK_CANVAS_BG = booleanPreferencesKey("dark_canvas_bg")
        private val KEY_FREE_MOVEMENT_OF_PAPER = booleanPreferencesKey("free_movement_of_paper")
        private val KEY_MIN_ZOOM = floatPreferencesKey("min_zoom")
        private val KEY_MAX_ZOOM = floatPreferencesKey("max_zoom")
        private val KEY_SHOW_PERF_OVERLAY = booleanPreferencesKey("show_perf_overlay")
        private val KEY_PDF_RENDER_QUALITY = stringPreferencesKey("pdf_render_quality")

        private val KEY_QUICK_NOTE_SIZE = intPreferencesKey("quick_note_size")
        private val KEY_QUICK_NOTE_TEMPLATE = intPreferencesKey("quick_note_template")
        private val KEY_QUICK_NOTE_TINT = intPreferencesKey("quick_note_tint")
        private val KEY_QUICK_NOTE_SPACING = intPreferencesKey("quick_note_spacing")
        private val KEY_SLIDE_TO_ADD_PAGE = booleanPreferencesKey("slide_to_add_page")
        private val KEY_AUTO_ADD_PAGE = booleanPreferencesKey("auto_add_page")
        private val KEY_RECENT_TEMPLATES = stringPreferencesKey("recent_templates")
        private val KEY_LIBRARY_SORT_ORDER = stringPreferencesKey("library_sort_order")
        private val KEY_LIBRARY_VIEW_MODE = stringPreferencesKey("library_view_mode")

        private val KEY_PEN_COLOR = intPreferencesKey("pen_color")
        private val KEY_PEN_WIDTH = floatPreferencesKey("pen_width")
        private val KEY_PEN_OPACITY = floatPreferencesKey("pen_opacity")
        private val KEY_PEN_ADAPTIVE = booleanPreferencesKey("pen_adaptive")

        private val KEY_PENCIL_COLOR = intPreferencesKey("pencil_color")
        private val KEY_PENCIL_WIDTH = floatPreferencesKey("pencil_width")
        private val KEY_PENCIL_OPACITY = floatPreferencesKey("pencil_opacity")
        private val KEY_PENCIL_SOFTNESS = floatPreferencesKey("pencil_softness")
        private val KEY_PENCIL_ADAPTIVE = booleanPreferencesKey("pencil_adaptive")

        private val KEY_HL_COLOR = intPreferencesKey("hl_color")
        private val KEY_HL_WIDTH = floatPreferencesKey("hl_width")
        private val KEY_HL_OPACITY = floatPreferencesKey("hl_opacity")
        private val KEY_HL_ADAPTIVE = booleanPreferencesKey("hl_adaptive")

        private val KEY_ERASER_RADIUS = floatPreferencesKey("eraser_radius")
        private val KEY_ERASER_MODE = stringPreferencesKey("eraser_mode")
        private val KEY_ERASER_HL_ONLY = booleanPreferencesKey("eraser_hl_only")
        private val KEY_AUTO_SHAPE_SNAP = booleanPreferencesKey("auto_shape_snap")
        private val KEY_AUTO_SHAPE_HOLD_MS = longPreferencesKey("auto_shape_hold_ms")
        private val KEY_SHAPE_TYPE = intPreferencesKey("shape_type")
        private val KEY_SHAPE_COLOR = intPreferencesKey("shape_color")
        private val KEY_SHAPE_WIDTH = floatPreferencesKey("shape_width")
        private val KEY_SHAPE_OPACITY = floatPreferencesKey("shape_opacity")
        private val KEY_SHAPE_FILL = booleanPreferencesKey("shape_fill")
        private val KEY_LASER_MODE = stringPreferencesKey("laser_mode")
        private val KEY_LASER_COLOR = intPreferencesKey("laser_color")
        private val KEY_RECENT_COLORS = stringPreferencesKey("recent_colors")
        private val KEY_FAVORITE_COLORS = stringPreferencesKey("favorite_colors")
        private val KEY_PEN_PRESETS = stringPreferencesKey("pen_presets")
        private val KEY_OPEN_TABS = stringPreferencesKey("open_tabs")

        // Phase 6 keys
        private val KEY_USE_FRONT_BUFFERED = booleanPreferencesKey("use_front_buffered_renderer")
        private val KEY_PIN_HASH = stringPreferencesKey("security_pin_hash")
        private val KEY_FAILED_PIN_ATTEMPTS = intPreferencesKey("security_failed_pin_attempts")
        private val KEY_PIN_LOCKOUT_UNTIL_MS = longPreferencesKey("security_pin_lockout_until_ms")
        private val KEY_BIOMETRIC_UNLOCK = booleanPreferencesKey("security_biometric_unlock")
        private val KEY_AUTO_RELOCK_BG = booleanPreferencesKey("security_auto_relock_bg")
        private val KEY_TWO_FINGER_TAP = stringPreferencesKey("gesture_two_finger_tap")
        private val KEY_THREE_FINGER_TAP = stringPreferencesKey("gesture_three_finger_tap")
        private val KEY_HAND_DOUBLE_TAP = stringPreferencesKey("gesture_hand_double_tap")
        private val KEY_VISIBLE_SHORTCUTS = stringPreferencesKey("toolbar_visible_shortcuts")
        private val KEY_APP_LANGUAGE = stringPreferencesKey("app_language")
    }
}
