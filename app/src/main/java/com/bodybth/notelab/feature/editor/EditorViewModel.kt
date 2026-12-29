package com.bodybth.notelab.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bodybth.notelab.core.engine.ImageBitmapCache
import com.bodybth.notelab.core.engine.MemoryGovernor
import com.bodybth.notelab.core.engine.PerformanceMonitor
import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.DockOrientation
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.EraserMode
import com.bodybth.notelab.core.model.ImageElement
import com.bodybth.notelab.core.model.LaserMode
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageInsertPosition
import com.bodybth.notelab.core.model.PageMargins
import com.bodybth.notelab.core.model.PageOperations
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.StrokeThickness
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.core.pdf.ImageExportFormat
import com.bodybth.notelab.core.pdf.PageRangeParser
import com.bodybth.notelab.core.pdf.PageRangeResult
import com.bodybth.notelab.core.pdf.PdfDocumentController
import com.bodybth.notelab.core.pdf.PdfExportManager
import com.bodybth.notelab.core.pdf.PdfImportManager
import com.bodybth.notelab.core.pdf.search.PdfSearchEngine
import com.bodybth.notelab.core.storage.ImageAssetStore
import com.bodybth.notelab.core.storage.ImportedImageAsset
import com.bodybth.notelab.core.storage.NoteRepository
import com.bodybth.notelab.core.storage.PreferencesRepository
import com.bodybth.notelab.core.storage.WalRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class EditorViewModel(
    private val documentId: String,
    val noteRepository: NoteRepository,
    private val preferencesRepository: PreferencesRepository,
    val memoryGovernor: MemoryGovernor,
    val performanceMonitor: PerformanceMonitor,
    val pdfController: PdfDocumentController,
    val pdfImportManager: PdfImportManager,
    val pdfExportManager: PdfExportManager,
    val imageAssetStore: ImageAssetStore? = null,
    val imageBitmapCache: ImageBitmapCache? = null,
    private val pdfSearchEngine: PdfSearchEngine? = null,
    val pdfTextLayoutExtractor: com.bodybth.notelab.core.pdf.PdfTextLayoutExtractor? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var initialSettingsHydrated = false
    private var snapshotByPageProvider: ((String) -> PageSnapshot?)? = null
    private var allSnapshotsProvider: (() -> List<PageSnapshot>)? = null
    private val pendingCompactionDebounceJobs = HashMap<String, Job>()
    private var jumpCounter = 0
    private var pdfSearchJob: Job? = null

    init {
        observePreferences()
        loadDocument()
    }

    fun registerSnapshotProviders(
        byPage: (String) -> PageSnapshot?,
        allLoaded: () -> List<PageSnapshot>,
    ) {
        snapshotByPageProvider = byPage
        allSnapshotsProvider = allLoaded
    }

    private fun observePreferences() {
        viewModelScope.launch {
            preferencesRepository.settingsFlow.collect { settings ->
                _uiState.update { state ->
                    val nextToolState = if (!initialSettingsHydrated) {
                        initialSettingsHydrated = true
                        state.toolState.copy(
                            penConfig = settings.penConfig,
                            pencilConfig = settings.pencilConfig,
                            highlighterConfig = settings.highlighterConfig,
                            eraserRadiusPx = settings.eraserRadiusPx,
                            eraserMode = settings.eraserMode,
                            eraserHighlighterOnly = settings.eraserHighlighterOnly,
                            shapeType = settings.shapeType,
                            shapeColorArgb = settings.shapeColorArgb,
                            shapeWidthPx = settings.shapeWidthPx,
                            shapeOpacity = settings.shapeOpacity,
                            shapeFillEnabled = settings.shapeFillEnabled,
                            laserMode = settings.laserMode,
                            laserColorArgb = settings.laserColorArgb,
                        )
                    } else {
                        state.toolState
                    }
                    state.copy(
                        settings = settings,
                        toolState = nextToolState,
                    )
                }
            }
        }
        viewModelScope.launch {
            preferencesRepository.penPresetsFlow.collect { presets ->
                _uiState.update { it.copy(presets = presets) }
            }
        }
    }

    private fun loadDocument() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val doc = noteRepository.getDocument(documentId)
            if (doc == null) {
                _uiState.update { it.copy(isLoading = false) }
                return@launch
            }

            if (doc.mode == DocumentMode.INFINITE_CANVAS) {
                val page = noteRepository.getOrCreatePrimaryPage(doc.id)
                when (val result = noteRepository.pageStorage.loadPageResult(page.id)) {
                    is com.bodybth.notelab.core.storage.PageLoadResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                document = doc,
                                pages = listOf(page),
                                currentPageIndex = 0,
                                loadedInfiniteSnapshot = result.snapshot,
                                loadVersion = it.loadVersion + 1,
                                layoutVersion = it.layoutVersion + 1,
                                isPdfSourceMissing = false,
                                corruptedPageAlert = null,
                            )
                        }
                    }
                    com.bodybth.notelab.core.storage.PageLoadResult.NotFound -> {
                        val emptySnapshot = PageSnapshot(
                            pageId = page.id,
                            layers = listOf(Layer.createDefault(page.id)),
                            elements = emptyList(),
                        )
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                document = doc,
                                pages = listOf(page),
                                currentPageIndex = 0,
                                loadedInfiniteSnapshot = emptySnapshot,
                                loadVersion = it.loadVersion + 1,
                                layoutVersion = it.layoutVersion + 1,
                                isPdfSourceMissing = false,
                                corruptedPageAlert = null,
                            )
                        }
                    }
                    is com.bodybth.notelab.core.storage.PageLoadResult.Corrupted -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                document = doc,
                                pages = listOf(page),
                                currentPageIndex = 0,
                                loadedInfiniteSnapshot = null,
                                loadVersion = it.loadVersion + 1,
                                layoutVersion = it.layoutVersion + 1,
                                isPdfSourceMissing = false,
                                corruptedPageAlert = CorruptedPageAlert(
                                    pageId = result.pageId,
                                    backupPath = result.backupPath,
                                    cause = result.cause,
                                ),
                            )
                        }
                    }
                }
            } else {
                val pages = noteRepository.getActivePages(doc.id).ifEmpty {
                    listOf(noteRepository.getOrCreatePrimaryPage(doc.id))
                }
                val deletedPages = noteRepository.getDeletedPages(doc.id)
                val sourceMissing = if (doc.mode == DocumentMode.PDF) {
                    doc.pdfSourceUri?.let { !pdfController.verifySourceAccessible(it) } ?: false
                } else {
                    false
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        document = doc,
                        pages = pages,
                        deletedPages = deletedPages,
                        currentPageIndex = doc.lastPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
                        loadedInfiniteSnapshot = null,
                        loadVersion = it.loadVersion + 1,
                        layoutVersion = it.layoutVersion + 1,
                        isPdfSourceMissing = sourceMissing,
                    )
                }
            }
        }
    }

    // ---- Tool, Brush & Preset Management ----

    fun onToolTapped(tool: ToolType) {
        if (tool == ToolType.PDF_SELECT) {
            val st = _uiState.value
            val isPdfAvailable = st.document?.mode == DocumentMode.PDF || st.currentPage?.isPdfPage == true
            if (!isPdfAvailable) {
                setStatusMessage("PDF Select works on PDF pages — use Lasso or Slide Snip here")
                return
            }
        }
        _uiState.update { state ->
            val currentTool = state.toolState.toolType
            if (currentTool == tool) {
                val togglePopover = when (tool) {
                    ToolType.HAND -> ActivePopover.NONE
                    else -> if (state.activePopover == ActivePopover.TOOL_OPTIONS) {
                        ActivePopover.NONE
                    } else {
                        ActivePopover.TOOL_OPTIONS
                    }
                }
                state.copy(activePopover = togglePopover)
            } else {
                state.copy(
                    toolState = state.toolState.copy(
                        toolType = tool,
                        activePresetId = null,
                    ),
                    activePopover = ActivePopover.NONE,
                    pdfSelectedPageId = if (tool != ToolType.PDF_SELECT) null else state.pdfSelectedPageId,
                    pdfTextSelection = if (tool != ToolType.PDF_SELECT) null else state.pdfTextSelection,
                )
            }
        }
    }

    fun setPdfSelectSubMode(subMode: PdfSelectSubMode) {
        _uiState.update { state ->
            state.copy(
                toolState = state.toolState.copy(
                    toolType = ToolType.PDF_SELECT,
                    pdfSelectSubMode = subMode,
                ),
                pdfSelectedPageId = if (subMode == PdfSelectSubMode.SELECT_REGION) null else state.pdfSelectedPageId,
                pdfTextSelection = if (subMode == PdfSelectSubMode.SELECT_REGION) null else state.pdfTextSelection,
            )
        }
    }

    fun onPdfTextSelectionChanged(
        pageId: String?,
        selection: com.bodybth.notelab.core.pdf.PdfTextSelectionRange?,
    ) {
        _uiState.update {
            it.copy(
                pdfSelectedPageId = pageId,
                pdfTextSelection = selection,
            )
        }
    }

    fun setCurrentDocumentLocked(locked: Boolean) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            noteRepository.setDocumentLocked(doc.id, locked)
            _uiState.update {
                it.copy(
                    document = it.document?.copy(isLocked = locked),
                    statusMessage = if (locked) "Document locked with PIN" else "Document unlocked",
                )
            }
        }
    }

    fun savePinHash(pinHash: String) {
        viewModelScope.launch {
            preferencesRepository.resetPinLockoutAndUpgradeHash(pinHash)
        }
    }

    fun recordFailedPinAttempt() {
        viewModelScope.launch {
            preferencesRepository.recordFailedPinAttempt()
        }
    }

    fun onPinVerifiedWithUpgrade(upgradedHash: String?) {
        viewModelScope.launch {
            preferencesRepository.resetPinLockoutAndUpgradeHash(upgradedHash)
        }
    }

    fun toggleToolbarShortcut(shortcut: com.bodybth.notelab.core.model.ToolbarShortcut) {
        viewModelScope.launch {
            preferencesRepository.updateSettings { cur ->
                val next = if (shortcut in cur.visibleToolbarShortcuts) {
                    cur.visibleToolbarShortcuts - shortcut
                } else {
                    cur.visibleToolbarShortcuts + shortcut
                }
                cur.copy(visibleToolbarShortcuts = next)
            }
        }
    }

    fun resetToolbarShortcuts() {
        viewModelScope.launch {
            preferencesRepository.updateSettings {
                it.copy(visibleToolbarShortcuts = com.bodybth.notelab.core.model.ToolbarShortcut.defaultVisible())
            }
        }
    }

    fun selectPreset(preset: PenPreset) {
        _uiState.update { state ->
            val brush = preset.toBrushConfig()
            val updatedToolState = when (preset.toolType) {
                ToolType.PEN -> state.toolState.copy(
                    toolType = ToolType.PEN,
                    activePresetId = preset.id,
                    penConfig = brush,
                )
                ToolType.PENCIL -> state.toolState.copy(
                    toolType = ToolType.PENCIL,
                    activePresetId = preset.id,
                    pencilConfig = brush,
                )
                ToolType.HIGHLIGHTER -> state.toolState.copy(
                    toolType = ToolType.HIGHLIGHTER,
                    activePresetId = preset.id,
                    highlighterConfig = brush,
                )
                else -> state.toolState.copy(
                    toolType = preset.toolType,
                    activePresetId = preset.id,
                )
            }
            state.copy(
                toolState = updatedToolState,
                activePopover = ActivePopover.NONE,
            )
        }
        persistActiveToolBrush()
    }

    fun updateActiveBrush(transform: (BrushConfig) -> BrushConfig) {
        var updatedPresetList: List<PenPreset>? = null
        _uiState.update { state ->
            val tool = state.toolState.toolType
            val nextBrush = transform(state.toolState.activeBrush)
            val nextToolState = when (tool) {
                ToolType.PEN -> state.toolState.copy(penConfig = nextBrush)
                ToolType.PENCIL -> state.toolState.copy(pencilConfig = nextBrush)
                ToolType.HIGHLIGHTER -> state.toolState.copy(highlighterConfig = nextBrush)
                else -> state.toolState
            }
            val activePresetId = state.toolState.activePresetId
            val nextPresets = if (activePresetId != null) {
                state.presets.map { preset ->
                    if (preset.id == activePresetId && preset.toolType == tool) {
                        preset.copy(
                            colorArgb = nextBrush.colorArgb,
                            widthPx = nextBrush.widthPx,
                            opacity = nextBrush.opacity,
                            softness = nextBrush.softness,
                            adaptiveWidth = nextBrush.adaptiveWidth,
                        )
                    } else {
                        preset
                    }
                }.also { updatedPresetList = it }
            } else {
                state.presets
            }
            state.copy(toolState = nextToolState, presets = nextPresets)
        }
        persistActiveToolBrush()
        updatedPresetList?.let { presets ->
            viewModelScope.launch { preferencesRepository.savePresets(presets) }
        }
    }

    fun applyColorToActiveTool(colorArgb: Int) {
        val opaqueRgb = colorArgb or (0xFF shl 24)
        if (_uiState.value.toolState.toolType == ToolType.SHAPES) {
            _uiState.update { state ->
                state.copy(toolState = state.toolState.copy(shapeColorArgb = opaqueRgb))
            }
            viewModelScope.launch {
                preferencesRepository.updateSettings { it.copy(shapeColorArgb = opaqueRgb) }
            }
        } else {
            updateActiveBrush { it.copy(colorArgb = opaqueRgb) }
        }
        recordRecentColor(opaqueRgb)
    }

    fun updateActiveToolOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(0.10f, 1.0f)
        if (_uiState.value.toolState.toolType == ToolType.SHAPES) {
            updateShapeOpacity(clamped)
        } else {
            updateActiveBrush { it.copy(opacity = clamped) }
        }
    }

    fun recordRecentColor(colorArgb: Int) {
        viewModelScope.launch {
            preferencesRepository.updateSettings { current ->
                val updated = listOf(colorArgb) + current.recentColors.filter { it != colorArgb }
                current.copy(recentColors = updated.take(10))
            }
        }
    }

    fun toggleFavoriteColor(colorArgb: Int) {
        val opaque = colorArgb or (0xFF shl 24)
        viewModelScope.launch {
            preferencesRepository.updateSettings { current ->
                val exists = current.favoriteColors.contains(opaque)
                val next = if (exists) {
                    current.favoriteColors.filter { it != opaque }
                } else {
                    (listOf(opaque) + current.favoriteColors).take(12)
                }
                current.copy(favoriteColors = next)
            }
        }
    }

    fun updateEraserRadius(radiusPx: Float) {
        val clamped = radiusPx.coerceIn(6f, 64f)
        _uiState.update { state ->
            state.copy(toolState = state.toolState.copy(eraserRadiusPx = clamped))
        }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(eraserRadiusPx = clamped) }
        }
    }

    fun setEraserMode(mode: EraserMode) {
        _uiState.update { it.copy(toolState = it.toolState.copy(eraserMode = mode)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(eraserMode = mode) }
        }
    }

    fun setEraserHighlighterOnly(enabled: Boolean) {
        _uiState.update { it.copy(toolState = it.toolState.copy(eraserHighlighterOnly = enabled)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(eraserHighlighterOnly = enabled) }
        }
    }

    fun setAutoShapeSnapEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(autoShapeSnapEnabled = enabled) }
        }
    }

    fun setShapeType(shapeType: ShapeType) {
        _uiState.update { it.copy(toolState = it.toolState.copy(shapeType = shapeType)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(shapeType = shapeType) }
        }
    }

    fun updateShapeWidth(widthPx: Float) {
        val clamped = widthPx.coerceIn(1f, 60f)
        _uiState.update { it.copy(toolState = it.toolState.copy(shapeWidthPx = clamped)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(shapeWidthPx = clamped) }
        }
    }

    fun updateShapeOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(0.10f, 1.0f)
        _uiState.update { it.copy(toolState = it.toolState.copy(shapeOpacity = clamped)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(shapeOpacity = clamped) }
        }
    }

    fun setShapeFillEnabled(enabled: Boolean) {
        _uiState.update { it.copy(toolState = it.toolState.copy(shapeFillEnabled = enabled)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(shapeFillEnabled = enabled) }
        }
    }

    fun setLaserMode(mode: LaserMode) {
        _uiState.update { it.copy(toolState = it.toolState.copy(laserMode = mode)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(laserMode = mode) }
        }
    }

    fun setLaserColor(colorArgb: Int) {
        val opaque = colorArgb or (0xFF shl 24)
        _uiState.update { it.copy(toolState = it.toolState.copy(laserColorArgb = opaque)) }
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(laserColorArgb = opaque) }
        }
    }

    fun toggleLayersPanel() {
        _uiState.update { state ->
            val next = !state.layersPanelOpen
            state.copy(
                layersPanelOpen = next,
                layersRefreshTick = if (next) state.layersRefreshTick + 1 else state.layersRefreshTick,
                activePopover = if (next) ActivePopover.NONE else state.activePopover,
            )
        }
    }

    fun closeLayersPanel() {
        _uiState.update { it.copy(layersPanelOpen = false) }
    }

    fun onLayersChanged(layers: List<Layer>, activeLayerId: String) {
        _uiState.update {
            it.copy(
                activePageLayers = layers,
                activeLayerId = activeLayerId,
                layersRefreshTick = it.layersRefreshTick + 1,
            )
        }
    }

    fun selectTool(tool: ToolType) {
        _uiState.update { state ->
            if (state.toolState.toolType == tool) {
                state.copy(activePopover = ActivePopover.NONE)
            } else {
                state.copy(
                    toolState = state.toolState.copy(
                        toolType = tool,
                        activePresetId = null,
                    ),
                    activePopover = ActivePopover.NONE,
                )
            }
        }
    }

    fun syncSharedToolState(shared: ActiveToolState) {
        _uiState.update { state ->
            if (state.toolState == shared) state else state.copy(toolState = shared)
        }
    }

    fun onLassoSelectionChanged(
        selectedCount: Int,
        screenBounds: ScreenRect?,
        isGrouped: Boolean,
        editableText: TextElement?,
        editableImage: ImageElement? = null,
        editableStickyNote: StickyNoteElement? = null,
    ) {
        _uiState.update { state ->
            if (
                state.lassoSelectedCount == selectedCount &&
                state.lassoScreenBounds == screenBounds &&
                state.lassoIsGrouped == isGrouped &&
                state.lassoEditableText == editableText &&
                state.lassoEditableImage == editableImage &&
                state.lassoEditableStickyNote == editableStickyNote
            ) {
                state
            } else {
                state.copy(
                    lassoSelectedCount = selectedCount,
                    lassoScreenBounds = screenBounds,
                    lassoIsGrouped = isGrouped,
                    lassoEditableText = editableText,
                    lassoEditableImage = editableImage,
                    lassoEditableStickyNote = editableStickyNote,
                    activePopover = if (selectedCount == 0 && state.activePopover == ActivePopover.LASSO_STYLE) {
                        ActivePopover.NONE
                    } else {
                        state.activePopover
                    },
                )
            }
        }
    }

    fun toggleZoomLock() {
        _uiState.update { state ->
            state.copy(toolState = state.toolState.copy(zoomLocked = !state.toolState.zoomLocked))
        }
    }

    fun toggleWristGuard() {
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(wristGuardEnabled = !it.wristGuardEnabled) }
        }
    }

    fun updateWristGuardSizeDp(sizeDp: Float) {
        val clamped = sizeDp.coerceIn(64f, 420f)
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(wristGuardSizeDp = clamped) }
        }
    }

    fun toggleFloatingPenDock() {
        viewModelScope.launch {
            preferencesRepository.updateSettings { it.copy(showFloatingPenDock = !it.showFloatingPenDock) }
        }
    }

    fun commitFloatingDockState(normX: Float, normY: Float, orientation: DockOrientation) {
        viewModelScope.launch {
            preferencesRepository.updateSettings {
                it.copy(
                    floatingDockNormX = normX.coerceIn(0f, 1f),
                    floatingDockNormY = normY.coerceIn(0f, 1f),
                    floatingDockOrientation = orientation,
                )
            }
        }
    }

    fun openPopover(popover: ActivePopover) {
        _uiState.update {
            it.copy(
                activePopover = popover,
                exportInitialPageRange = if (popover == ActivePopover.EXPORT) null else it.exportInitialPageRange,
                lastExportResult = if (popover == ActivePopover.EXPORT) null else it.lastExportResult,
                exportProgressText = null,
            )
        }
    }

    fun openExportWithPageRange(pageRange: String) {
        _uiState.update {
            it.copy(
                activePopover = ActivePopover.EXPORT,
                exportInitialPageRange = pageRange.ifBlank { null },
                lastExportResult = null,
                exportProgressText = null,
            )
        }
    }

    fun dismissPopovers() {
        _uiState.update {
            it.copy(
                activePopover = ActivePopover.NONE,
                exportInitialPageRange = null,
                editingPreset = null,
                isCreatingPreset = false,
            )
        }
    }

    fun startCreatePreset() {
        val currentBrush = _uiState.value.toolState.activeBrush
        val tool = if (_uiState.value.toolState.toolType.isDrawingTool) {
            _uiState.value.toolState.toolType
        } else {
            ToolType.PEN
        }
        val mmLabel = StrokeThickness.formatMmWithUnit(currentBrush.widthMm)
        val draft = PenPreset(
            id = UUID.randomUUID().toString(),
            name = "${tool.name.lowercase().replaceFirstChar(Char::uppercase)} $mmLabel",
            toolType = tool,
            colorArgb = currentBrush.colorArgb,
            widthPx = currentBrush.widthPx,
            opacity = currentBrush.opacity,
            softness = if (tool == ToolType.PENCIL && currentBrush.softness <= 0.01f) 0.65f else currentBrush.softness,
            adaptiveWidth = currentBrush.adaptiveWidth,
            orderIndex = _uiState.value.presets.size,
        )
        _uiState.update { it.copy(editingPreset = draft, isCreatingPreset = true) }
    }

    fun startEditPreset(preset: PenPreset) {
        _uiState.update { it.copy(editingPreset = preset, isCreatingPreset = false) }
    }

    fun cancelPresetEditor() {
        _uiState.update { it.copy(editingPreset = null, isCreatingPreset = false) }
    }

    fun savePreset(preset: PenPreset) {
        val current = _uiState.value.presets.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == preset.id }
        if (existingIdx >= 0) {
            current[existingIdx] = preset
        } else {
            current.add(preset.copy(orderIndex = current.size))
        }
        val normalized = current.mapIndexed { idx, item -> item.copy(orderIndex = idx) }
        _uiState.update { it.copy(presets = normalized, editingPreset = null, isCreatingPreset = false) }
        viewModelScope.launch { preferencesRepository.savePresets(normalized) }
        selectPreset(preset)
    }

    fun deletePreset(presetId: String) {
        val current = _uiState.value.presets.filterNot { it.id == presetId }
        if (current.isEmpty()) return
        val normalized = current.mapIndexed { idx, item -> item.copy(orderIndex = idx) }
        _uiState.update { state ->
            state.copy(
                presets = normalized,
                editingPreset = null,
                isCreatingPreset = false,
                toolState = if (state.toolState.activePresetId == presetId) {
                    state.toolState.copy(activePresetId = null)
                } else {
                    state.toolState
                },
            )
        }
        viewModelScope.launch { preferencesRepository.savePresets(normalized) }
    }

    fun movePreset(presetId: String, direction: Int) {
        val current = _uiState.value.presets.toMutableList()
        val idx = current.indexOfFirst { it.id == presetId }
        val target = idx + direction
        if (idx < 0 || target !in current.indices) return
        val item = current.removeAt(idx)
        current.add(target, item)
        val normalized = current.mapIndexed { i, p -> p.copy(orderIndex = i) }
        _uiState.update { it.copy(presets = normalized) }
        viewModelScope.launch { preferencesRepository.savePresets(normalized) }
    }

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch {
            preferencesRepository.updateSettings(transform)
        }
    }

    fun renameCurrentDocument(newTitle: String) {
        val doc = _uiState.value.document ?: return
        val cleaned = newTitle.trim().ifBlank { return }
        _uiState.update { it.copy(document = doc.copy(title = cleaned)) }
        viewModelScope.launch { noteRepository.renameDocument(doc.id, cleaned) }
    }

    // ---- Phase 2 PDF Study & Non-Destructive Page Operations ----

    fun setBrowsingMode(mode: BrowsingMode) {
        val doc = _uiState.value.document ?: return
        if (doc.browsingMode == mode) return
        _uiState.update {
            it.copy(
                document = doc.copy(browsingMode = mode),
                layoutVersion = it.layoutVersion + 1,
            )
        }
        viewModelScope.launch { noteRepository.updateBrowsingMode(doc.id, mode) }
    }

    fun toggleSmartDarkMode() {
        val doc = _uiState.value.document ?: return
        val next = !doc.smartDarkMode
        _uiState.update { it.copy(document = doc.copy(smartDarkMode = next)) }
        viewModelScope.launch { noteRepository.updateSmartDarkMode(doc.id, next) }
    }

    fun updatePageMargins(margins: PageMargins, applyToAll: Boolean) {
        val state = _uiState.value
        val doc = state.document ?: return
        val page = state.currentPage ?: return
        val updated = PageOperations.updateMargins(
            activePages = state.pages,
            pageId = page.id,
            margins = margins,
            applyToAll = applyToAll,
        )
        _uiState.update {
            it.copy(
                pages = updated,
                layoutVersion = it.layoutVersion + 1,
                activePopover = ActivePopover.NONE,
                statusMessage = if (applyToAll) "Margins applied to all pages" else "Page margins updated",
            )
        }
        viewModelScope.launch { noteRepository.savePagesState(doc.id, updated) }
    }

    fun addTemplatePage(
        position: PageInsertPosition,
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
    ) {
        val state = _uiState.value
        val doc = state.document ?: return
        val refPage = state.currentPage
        val w = refPage?.width?.takeIf { it > 50f } ?: doc.defaultPageWidth
        val h = refPage?.height?.takeIf { it > 50f } ?: doc.defaultPageHeight

        val newPage = VirtualPage(
            id = UUID.randomUUID().toString(),
            documentId = doc.id,
            orderIndex = 0,
            width = w,
            height = h,
            isInfinite = false,
            rotation = 0,
            templateType = templateType,
            paperTint = paperTint,
            templateSpacing = spacing,
            pdfSourcePageIndex = null,
            pdfSourcePath = null,
        )
        val updated = PageOperations.insertPages(
            activePages = state.pages,
            newPages = listOf(newPage),
            position = position,
            anchorPageId = refPage?.id,
        )
        val newIndex = updated.indexOfFirst { it.id == newPage.id }.coerceAtLeast(0)
        _uiState.update {
            it.copy(
                pages = updated,
                document = doc.copy(pageCount = updated.size),
                currentPageIndex = newIndex,
                layoutVersion = it.layoutVersion + 1,
                jumpToPageEvent = (++jumpCounter) to newIndex,
                activePopover = ActivePopover.NONE,
                statusMessage = "${templateType.displayName} page added",
            )
        }
        viewModelScope.launch {
            noteRepository.savePagesState(doc.id, updated)
            preferencesRepository.recordRecentTemplate(templateType)
        }
    }

    /**
     * Triggered by Notebook "Slide to add a new page" or "Auto Add Page" near the bottom of the last page.
     */
    fun autoAppendNewPage() {
        val state = _uiState.value
        val doc = state.document ?: return
        if (doc.mode != DocumentMode.NOTEBOOK) return
        val lastPage = state.pages.lastOrNull()
        val w = lastPage?.width?.takeIf { it > 50f } ?: doc.defaultPageWidth
        val h = lastPage?.height?.takeIf { it > 50f } ?: doc.defaultPageHeight

        val newPage = VirtualPage(
            id = UUID.randomUUID().toString(),
            documentId = doc.id,
            orderIndex = state.pages.size,
            width = w,
            height = h,
            isInfinite = false,
            rotation = 0,
            templateType = doc.defaultTemplateType,
            paperTint = doc.defaultPaperTint,
            templateSpacing = doc.defaultTemplateSpacing,
        )
        val updated = PageOperations.insertPages(
            activePages = state.pages,
            newPages = listOf(newPage),
            position = PageInsertPosition.LAST,
            anchorPageId = lastPage?.id,
        )
        _uiState.update {
            it.copy(
                pages = updated,
                document = doc.copy(pageCount = updated.size),
                layoutVersion = it.layoutVersion + 1,
                statusMessage = "Added page ${updated.size}",
            )
        }
        viewModelScope.launch { noteRepository.savePagesState(doc.id, updated) }
    }

    fun changeCurrentPageTemplate(
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
    ) {
        val state = _uiState.value
        val doc = state.document ?: return
        val page = state.currentPage ?: return
        if (page.isPdfPage) {
            _uiState.update {
                it.copy(
                    activePopover = ActivePopover.NONE,
                    statusMessage = "Template can only be changed on non-PDF pages",
                )
            }
            return
        }
        val updated = PageOperations.updatePageTemplate(
            activePages = state.pages,
            pageId = page.id,
            templateType = templateType,
            paperTint = paperTint,
            spacing = spacing,
        )
        _uiState.update {
            it.copy(
                pages = updated,
                layoutVersion = it.layoutVersion + 1,
                activePopover = ActivePopover.NONE,
                statusMessage = "Page template changed to ${templateType.displayName}",
            )
        }
        viewModelScope.launch {
            noteRepository.savePagesState(doc.id, updated)
            preferencesRepository.recordRecentTemplate(templateType)
        }
    }

    fun changeDefaultNewPageTemplate(
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
    ) {
        val doc = _uiState.value.document ?: return
        _uiState.update {
            it.copy(
                document = doc.copy(
                    defaultTemplateType = templateType,
                    defaultPaperTint = paperTint,
                    defaultTemplateSpacing = spacing,
                ),
                activePopover = ActivePopover.NONE,
                statusMessage = "New page template set to ${templateType.displayName}",
            )
        }
        viewModelScope.launch {
            noteRepository.updateDocumentDefaultTemplate(doc.id, templateType, paperTint, spacing)
            preferencesRepository.recordRecentTemplate(templateType)
        }
    }

    fun importPagesFromAnotherPdf(uri: Uri, position: PageInsertPosition, pageRangeInput: String?) {
        val state = _uiState.value
        val doc = state.document ?: return
        val anchorId = state.currentPage?.id
        viewModelScope.launch {
            val result = pdfImportManager.prepareImportedPagesFromAnotherPdf(
                documentId = doc.id,
                uri = uri,
                pageRangeInput = pageRangeInput,
            )
            result.onSuccess { newPages ->
                val latest = _uiState.value
                val updated = PageOperations.insertPages(
                    activePages = latest.pages,
                    newPages = newPages,
                    position = position,
                    anchorPageId = anchorId,
                )
                val firstInsertedIdx = updated.indexOfFirst { it.id == newPages.first().id }.coerceAtLeast(0)
                noteRepository.savePagesState(doc.id, updated)
                _uiState.update {
                    it.copy(
                        pages = updated,
                        document = it.document?.copy(pageCount = updated.size),
                        currentPageIndex = firstInsertedIdx,
                        layoutVersion = it.layoutVersion + 1,
                        jumpToPageEvent = (++jumpCounter) to firstInsertedIdx,
                        activePopover = ActivePopover.NONE,
                        statusMessage = "Inserted ${newPages.size} PDF page(s)",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Failed to import pages") }
            }
        }
    }

    fun reorderPage(fromIndex: Int, toIndex: Int) {
        val state = _uiState.value
        val doc = state.document ?: return
        val updated = PageOperations.reorderPage(state.pages, fromIndex, toIndex)
        _uiState.update {
            it.copy(
                pages = updated,
                layoutVersion = it.layoutVersion + 1,
            )
        }
        viewModelScope.launch { noteRepository.savePagesState(doc.id, updated) }
    }

    fun rotatePage(pageId: String, onTilesInvalidate: (String) -> Unit) {
        rotatePagesBatch(setOf(pageId), onTilesInvalidate)
    }

    fun rotatePagesBatch(pageIds: Set<String>, onTilesInvalidate: (String) -> Unit) {
        if (pageIds.isEmpty()) return
        val state = _uiState.value
        val doc = state.document ?: return
        val updated = PageOperations.rotatePages(state.pages, pageIds, deltaDegrees = 90)
        _uiState.update {
            it.copy(
                pages = updated,
                layoutVersion = it.layoutVersion + 1,
                statusMessage = if (pageIds.size > 1) "Rotated ${pageIds.size} pages" else null,
            )
        }
        for (pid in pageIds) {
            onTilesInvalidate(pid)
        }
        viewModelScope.launch { noteRepository.savePagesState(doc.id, updated) }
    }

    fun duplicatePage(pageId: String) {
        duplicatePagesBatch(setOf(pageId))
    }

    fun duplicatePagesBatch(pageIds: Set<String>) {
        if (pageIds.isEmpty()) return
        val state = _uiState.value
        val doc = state.document ?: return
        val (updated, clonePairs) = PageOperations.duplicatePages(state.pages, pageIds) {
            UUID.randomUUID().toString()
        }
        if (clonePairs.isEmpty()) return

        flushAllSnapshotsNow()
        viewModelScope.launch {
            for ((srcId, cloneId) in clonePairs) {
                noteRepository.copyPageInk(srcId, cloneId)
            }
            noteRepository.savePagesState(doc.id, updated)
            _uiState.update {
                it.copy(
                    pages = updated,
                    document = it.document?.copy(pageCount = updated.size),
                    layoutVersion = it.layoutVersion + 1,
                    statusMessage = if (clonePairs.size == 1) "Page duplicated" else "Duplicated ${clonePairs.size} pages",
                )
            }
        }
    }

    fun softDeletePage(pageId: String) {
        softDeletePagesBatch(setOf(pageId), keepFirstIfAllSelected = false)
    }

    fun softDeletePagesBatch(pageIds: Set<String>, keepFirstIfAllSelected: Boolean = false) {
        if (pageIds.isEmpty()) return
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            val allPages = noteRepository.getAllPages(doc.id)
            val result = PageOperations.softDeletePages(
                allPages = allPages,
                pageIds = pageIds,
                keepFirstIfAllSelected = keepFirstIfAllSelected,
            )
            if (result.blockedAllPages || result.deletedPageIds.isEmpty()) {
                _uiState.update {
                    it.copy(statusMessage = "Cannot delete all pages — at least 1 page must remain")
                }
                return@launch
            }
            noteRepository.savePagesState(doc.id, result.updatedPages)
            val active = PageOperations.activeSorted(result.updatedPages)
            val trashed = PageOperations.deletedSorted(result.updatedPages)
            val count = result.deletedPageIds.size
            _uiState.update {
                it.copy(
                    pages = active,
                    deletedPages = trashed,
                    document = it.document?.copy(pageCount = active.size),
                    currentPageIndex = it.currentPageIndex.coerceIn(0, (active.size - 1).coerceAtLeast(0)),
                    layoutVersion = it.layoutVersion + 1,
                    lastSoftDeletedPageIds = result.deletedPageIds,
                    statusMessage = if (count == 1) {
                        "Page moved to Deleted Pages"
                    } else {
                        "$count pages moved to Deleted Pages"
                    },
                )
            }
        }
    }

    fun undoSoftDeletePage() {
        val deletedIds = _uiState.value.lastSoftDeletedPageIds
        if (deletedIds.isEmpty()) return
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            val allPages = noteRepository.getAllPages(doc.id)
            val restoredAll = PageOperations.restoreSoftDeletedPages(allPages, deletedIds)
            noteRepository.savePagesState(doc.id, restoredAll)
            val active = PageOperations.activeSorted(restoredAll)
            val trashed = PageOperations.deletedSorted(restoredAll)
            _uiState.update {
                it.copy(
                    pages = active,
                    deletedPages = trashed,
                    document = it.document?.copy(pageCount = active.size),
                    layoutVersion = it.layoutVersion + 1,
                    lastSoftDeletedPageIds = emptyList(),
                    statusMessage = if (deletedIds.size == 1) "Page restored" else "${deletedIds.size} pages restored",
                )
            }
        }
    }

    fun restoreDeletedPage(pageId: String) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            val allPages = noteRepository.getAllPages(doc.id)
            val restoredAll = PageOperations.restoreSoftDeletedPage(allPages, pageId)
            noteRepository.savePagesState(doc.id, restoredAll)
            val active = PageOperations.activeSorted(restoredAll)
            val trashed = PageOperations.deletedSorted(restoredAll)
            _uiState.update {
                it.copy(
                    pages = active,
                    deletedPages = trashed,
                    document = it.document?.copy(pageCount = active.size),
                    layoutVersion = it.layoutVersion + 1,
                    lastSoftDeletedPageIds = it.lastSoftDeletedPageIds - pageId,
                    statusMessage = "Page restored",
                )
            }
        }
    }

    fun permanentlyDeleteTrashedPage(pageId: String) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            noteRepository.permanentlyDeletePage(doc.id, pageId)
            val trashed = noteRepository.getDeletedPages(doc.id)
            _uiState.update {
                it.copy(
                    deletedPages = trashed,
                    lastSoftDeletedPageIds = it.lastSoftDeletedPageIds - pageId,
                    statusMessage = "Page deleted permanently",
                )
            }
        }
    }

    fun emptyDeletedPagesTrash() {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            val count = noteRepository.emptyDeletedPagesTrash(doc.id)
            _uiState.update {
                it.copy(
                    deletedPages = emptyList(),
                    lastSoftDeletedPageIds = emptyList(),
                    statusMessage = if (count > 0) "Deleted $count trashed page(s) permanently" else null,
                )
            }
        }
    }

    fun toggleBookmark(pageId: String) {
        val state = _uiState.value
        val doc = state.document ?: return
        val updated = PageOperations.toggleBookmark(state.pages, pageId)
        _uiState.update { it.copy(pages = updated) }
        viewModelScope.launch { noteRepository.savePagesState(doc.id, updated) }
    }

    fun jumpToPage(zeroBasedIndex: Int) {
        val maxIdx = (_uiState.value.pages.size - 1).coerceAtLeast(0)
        val target = zeroBasedIndex.coerceIn(0, maxIdx)
        _uiState.update {
            it.copy(
                currentPageIndex = target,
                jumpToPageEvent = (++jumpCounter) to target,
                activePopover = ActivePopover.NONE,
            )
        }
    }

    fun relinkPdf(uri: Uri, mode: PdfImportMode = PdfImportMode.INTERNAL_COPY) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            val res = pdfImportManager.relinkDocumentPdf(doc.id, uri, mode)
            res.onSuccess { newSource ->
                pdfController.clearSourceMissing(newSource)
                _uiState.update {
                    it.copy(
                        document = it.document?.copy(pdfSourceUri = newSource, pdfImportMode = mode),
                        isPdfSourceMissing = false,
                        layoutVersion = it.layoutVersion + 1,
                        statusMessage = "PDF relinked successfully",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Failed to relink PDF") }
            }
        }
    }

    fun onPdfSourceMissing() {
        _uiState.update { it.copy(isPdfSourceMissing = true) }
    }

    // ---- Export (Vector PDF & Current Page Image) ----

    fun clearExportResult() {
        _uiState.update { it.copy(lastExportResult = null) }
    }

    fun exportFullPdf(includeAnnotations: Boolean) {
        val state = _uiState.value
        val doc = state.document ?: return
        runPdfExport(doc, state.pages, includeAnnotations)
    }

    fun exportRangePdf(rangeInput: String, includeAnnotations: Boolean) {
        val state = _uiState.value
        val doc = state.document ?: return
        when (val parsed = PageRangeParser.parse(rangeInput, state.pages.size)) {
            is PageRangeResult.Invalid -> {
                _uiState.update { it.copy(statusMessage = parsed.message) }
            }
            is PageRangeResult.Valid -> {
                val selected = parsed.zeroBasedIndices.mapNotNull { state.pages.getOrNull(it) }
                runPdfExport(doc, selected, includeAnnotations)
            }
        }
    }

    private fun runPdfExport(doc: com.bodybth.notelab.core.model.Document, pages: List<VirtualPage>, includeAnnotations: Boolean) {
        flushAllSnapshotsNow()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    exportProgressText = "Preparing vector PDF (0 / ${pages.size})…",
                    lastExportResult = null,
                )
            }
            val result = pdfExportManager.exportPagesToPdf(
                document = doc,
                pages = pages,
                includeAnnotations = includeAnnotations,
                onProgress = { done, total ->
                    _uiState.update { it.copy(exportProgressText = "Exporting page $done / $total…") }
                },
            )
            result.onSuccess { exported ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        lastExportResult = exported,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        statusMessage = err.message ?: "PDF export failed",
                    )
                }
            }
        }
    }

    fun exportCurrentPageImage(format: ImageExportFormat, scaleFactor: Float, includeAnnotations: Boolean) {
        val state = _uiState.value
        val doc = state.document ?: return
        val page = state.currentPage ?: return
        flushAllSnapshotsNow()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    exportProgressText = "Rendering ${format.name} image…",
                    lastExportResult = null,
                )
            }
            val result = pdfExportManager.exportPageToImage(
                document = doc,
                page = page,
                format = format,
                scaleFactor = scaleFactor,
                includeAnnotations = includeAnnotations,
            )
            result.onSuccess { exported ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        lastExportResult = exported,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportProgressText = null,
                        statusMessage = err.message ?: "Image export failed",
                    )
                }
            }
        }
    }

    fun saveExportedFileToUri(sourceFile: File, destUri: Uri) {
        viewModelScope.launch {
            val res = pdfExportManager.copyExportToDestinationUri(sourceFile, destUri)
            res.onSuccess {
                _uiState.update { it.copy(statusMessage = "Saved to storage") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Failed to save file") }
            }
        }
    }

    // ---- Engine Persistence Callbacks ----

    fun onWalEvent(pageId: String, record: WalRecord) {
        if (noteRepository.pageStorage.isPageQuarantined(pageId)) {
            return
        }
        noteRepository.pageStorage.appendWalAsync(pageId, record)
        // Schedule debounced compaction strictly on viewModelScope (Main Thread) so the immutable
        // PageSnapshot is always captured on the single-writer Main Thread—NEVER from an IO thread.
        pendingCompactionDebounceJobs.remove(pageId)?.cancel()
        pendingCompactionDebounceJobs[pageId] = viewModelScope.launch {
            kotlinx.coroutines.delay(com.bodybth.notelab.core.storage.PageStorageManager.DEFAULT_COMPACTION_DEBOUNCE_MS)
            try {
                if (noteRepository.pageStorage.isPageQuarantined(pageId)) return@launch
                val snapshot = snapshotByPageProvider?.invoke(pageId)
                if (snapshot == null) {
                    // Page is no longer loaded in memory — abort compaction and preserve .nl + .wal!
                    runCatching {
                        android.util.Log.w(
                            "EditorViewModel",
                            "Aborted debounced compaction for unloaded page $pageId; preserving .nl and .wal",
                        )
                    }
                    return@launch
                }
                noteRepository.pageStorage.compactNow(snapshot)
            } finally {
                pendingCompactionDebounceJobs.remove(pageId)
            }
        }
        viewModelScope.launch { noteRepository.touchDocument(documentId) }
    }

    fun onPageCorrupted(pageId: String, backupPath: String, cause: String) {
        pendingCompactionDebounceJobs.remove(pageId)?.cancel()
        _uiState.update {
            it.copy(
                corruptedPageAlert = CorruptedPageAlert(
                    pageId = pageId,
                    backupPath = backupPath,
                    cause = cause,
                ),
            )
        }
    }

    fun acknowledgeCorruptPageStartFresh(
        pageId: String,
        onFreshSnapshotReady: (PageSnapshot) -> Unit,
    ) {
        viewModelScope.launch {
            val fresh = noteRepository.pageStorage.acknowledgeCorruptPageStartFresh(pageId)
            _uiState.update { state ->
                val isInfinite = state.document?.mode == DocumentMode.INFINITE_CANVAS
                state.copy(
                    corruptedPageAlert = null,
                    loadedInfiniteSnapshot = if (isInfinite) fresh else state.loadedInfiniteSnapshot,
                    loadVersion = if (isInfinite) state.loadVersion + 1 else state.loadVersion,
                )
            }
            onFreshSnapshotReady(fresh)
        }
    }

    fun onHistoryStateChanged(canUndo: Boolean, canRedo: Boolean) {
        _uiState.update {
            if (it.canUndo == canUndo && it.canRedo == canRedo) it
            else it.copy(canUndo = canUndo, canRedo = canRedo)
        }
    }

    fun onActivePageChanged(pageIndex: Int) {
        _uiState.update {
            if (it.currentPageIndex == pageIndex) it else it.copy(currentPageIndex = pageIndex)
        }
    }

    fun onViewportCommitted(pageIndex: Int, viewportX: Float, viewportY: Float, zoom: Float) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            noteRepository.updateViewport(
                documentId = doc.id,
                pageIndex = pageIndex,
                viewportX = viewportX,
                viewportY = viewportY,
                zoom = zoom,
            )
        }
    }

    fun flushAllSnapshotsNow() {
        val jobs = pendingCompactionDebounceJobs.values.toList()
        pendingCompactionDebounceJobs.clear()
        for (job in jobs) {
            job.cancel()
        }
        val snapshots = allSnapshotsProvider?.invoke() ?: return
        for (snap in snapshots) {
            if (snap.pageId.isNotEmpty() && !noteRepository.pageStorage.isPageQuarantined(snap.pageId)) {
                noteRepository.pageStorage.compactNowAsync(snap)
            }
        }
    }

    fun setStatusMessage(message: String?) {
        _uiState.update {
            it.copy(
                statusMessage = message,
                lastSoftDeletedPageIds = if (message == null) emptyList() else it.lastSoftDeletedPageIds,
            )
        }
    }

    private fun persistActiveToolBrush() {
        val toolState = _uiState.value.toolState
        viewModelScope.launch {
            preferencesRepository.updateSettings { current ->
                current.copy(
                    penConfig = toolState.penConfig,
                    pencilConfig = toolState.pencilConfig,
                    highlighterConfig = toolState.highlighterConfig,
                    eraserRadiusPx = toolState.eraserRadiusPx,
                )
            }
        }
    }

    // ---- Phase 5: On-Demand PDF Text Search (Zero Overhead Until Used) ----

    fun togglePdfSearch() {
        val state = _uiState.value
        if (state.document?.mode != DocumentMode.PDF) return
        if (state.searchOpen) {
            closePdfSearch()
        } else {
            _uiState.update {
                it.copy(
                    searchOpen = true,
                    activePopover = ActivePopover.NONE,
                    searchError = null,
                )
            }
        }
    }

    fun closePdfSearch() {
        pdfSearchJob?.cancel()
        pdfSearchJob = null
        _uiState.update {
            it.copy(
                searchOpen = false,
                isSearching = false,
                searchIndexProgress = null,
                searchError = null,
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, searchError = null) }
    }

    fun submitPdfSearch() {
        val state = _uiState.value
        val doc = state.document ?: return
        val sourceUri = doc.pdfSourceUri ?: run {
            _uiState.update { it.copy(searchError = "No linked PDF file to search.") }
            return
        }
        val engine = pdfSearchEngine ?: run {
            _uiState.update { it.copy(searchError = "PDF search unavailable.") }
            return
        }
        val query = state.searchQuery.trim()
        if (query.isEmpty()) {
            _uiState.update { it.copy(searchMatches = emptyList(), activeSearchMatchIndex = 0, searchError = null) }
            return
        }

        pdfSearchJob?.cancel()
        pdfSearchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSearching = true,
                    searchIndexProgress = null,
                    searchError = null,
                )
            }
            try {
                val matches = engine.search(
                    documentId = doc.id,
                    pdfSourceUri = sourceUri,
                    rawQuery = query,
                    activePages = _uiState.value.pages,
                    onIndexProgress = { progress ->
                        _uiState.update { it.copy(searchIndexProgress = progress) }
                    },
                )
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        searchIndexProgress = null,
                        searchMatches = matches,
                        activeSearchMatchIndex = 0,
                        searchError = null,
                    )
                }
                if (matches.isNotEmpty()) {
                    jumpToPage(matches[0].virtualPageIndex)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        searchIndexProgress = null,
                        searchError = t.message ?: "Search failed",
                    )
                }
            }
        }
    }

    fun nextSearchMatch() {
        val matches = _uiState.value.searchMatches
        if (matches.isEmpty()) return
        val next = (_uiState.value.activeSearchMatchIndex + 1) % matches.size
        selectSearchMatch(next)
    }

    fun previousSearchMatch() {
        val matches = _uiState.value.searchMatches
        if (matches.isEmpty()) return
        val prev = (_uiState.value.activeSearchMatchIndex - 1 + matches.size) % matches.size
        selectSearchMatch(prev)
    }

    fun selectSearchMatch(matchIndex: Int) {
        val matches = _uiState.value.searchMatches
        val match = matches.getOrNull(matchIndex) ?: return
        _uiState.update { it.copy(activeSearchMatchIndex = matchIndex) }
        jumpToPage(match.virtualPageIndex)
    }

    // ---- Phase 5: Image Import & Slide Crop Asset Helpers ----

    fun importImageFromUri(
        context: Context,
        uri: Uri,
        onImported: (ImportedImageAsset) -> Unit,
    ) {
        val store = imageAssetStore ?: return
        viewModelScope.launch {
            runCatching {
                store.importFromUri(context, uri)
            }.onSuccess { asset ->
                onImported(asset)
            }.onFailure { err ->
                setStatusMessage(err.message ?: "Failed to import image")
            }
        }
    }

    fun saveCroppedBitmapAsset(
        bitmap: Bitmap,
        onSaved: (ImportedImageAsset) -> Unit,
    ) {
        val store = imageAssetStore
        if (store == null) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        viewModelScope.launch {
            try {
                val asset = store.saveBitmapAsAsset(bitmap)
                onSaved(asset)
            } catch (t: Throwable) {
                setStatusMessage(t.message ?: "Failed to save cropped snip")
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    fun saveCroppedSnipForShare(
        context: Context,
        bitmap: Bitmap,
        onReady: (File) -> Unit,
    ) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
                val outFile = File(exportsDir, "NoteLab_Snip_${System.currentTimeMillis()}.png")
                java.io.FileOutputStream(outFile, false).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    fos.flush()
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onReady(outFile)
                }
            } catch (t: Throwable) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    setStatusMessage(t.message ?: "Failed to prepare snip for sharing")
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    override fun onCleared() {
        pdfSearchJob?.cancel()
        flushAllSnapshotsNow()
        super.onCleared()
    }

    class Factory(
        private val documentId: String,
        private val noteRepository: NoteRepository,
        private val preferencesRepository: PreferencesRepository,
        private val memoryGovernor: MemoryGovernor,
        private val performanceMonitor: PerformanceMonitor,
        private val pdfController: PdfDocumentController,
        private val pdfImportManager: PdfImportManager,
        private val pdfExportManager: PdfExportManager,
        private val imageAssetStore: ImageAssetStore? = null,
        private val imageBitmapCache: ImageBitmapCache? = null,
        private val pdfSearchEngine: PdfSearchEngine? = null,
        private val pdfTextLayoutExtractor: com.bodybth.notelab.core.pdf.PdfTextLayoutExtractor? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(
                documentId = documentId,
                noteRepository = noteRepository,
                preferencesRepository = preferencesRepository,
                memoryGovernor = memoryGovernor,
                performanceMonitor = performanceMonitor,
                pdfController = pdfController,
                pdfImportManager = pdfImportManager,
                pdfExportManager = pdfExportManager,
                imageAssetStore = imageAssetStore,
                imageBitmapCache = imageBitmapCache,
                pdfSearchEngine = pdfSearchEngine,
                pdfTextLayoutExtractor = pdfTextLayoutExtractor,
            ) as T
        }
    }
}
