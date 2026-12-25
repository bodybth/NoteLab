package com.bodybth.notelab.feature.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bodybth.notelab.core.engine.MemoryGovernor
import com.bodybth.notelab.core.engine.PerformanceMonitor
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.DockOrientation
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.WristGuardEdge
import com.bodybth.notelab.core.storage.NoteRepository
import com.bodybth.notelab.core.storage.PreferencesRepository
import com.bodybth.notelab.core.storage.WalRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class EditorViewModel(
    private val documentId: String,
    private val noteRepository: NoteRepository,
    private val preferencesRepository: PreferencesRepository,
    val memoryGovernor: MemoryGovernor,
    val performanceMonitor: PerformanceMonitor,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var initialSettingsHydrated = false
    private var snapshotProvider: (() -> PageSnapshot)? = null

    init {
        observePreferences()
        loadDocument()
    }

    fun registerSnapshotProvider(provider: () -> PageSnapshot) {
        snapshotProvider = provider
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
            val page = noteRepository.getOrCreatePrimaryPage(doc.id)
            val snapshot = noteRepository.pageStorage.loadPage(page.id)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    document = doc,
                    page = page,
                    loadedSnapshot = snapshot,
                    loadVersion = it.loadVersion + 1,
                )
            }
        }
    }

    fun onToolTapped(tool: ToolType) {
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
                )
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
        updateActiveBrush { it.copy(colorArgb = opaqueRgb) }
        recordRecentColor(opaqueRgb)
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

    fun toggleFloatingDockOrientation() {
        viewModelScope.launch {
            preferencesRepository.updateSettings {
                val next = if (it.floatingDockOrientation == DockOrientation.HORIZONTAL) {
                    DockOrientation.VERTICAL
                } else {
                    DockOrientation.HORIZONTAL
                }
                it.copy(floatingDockOrientation = next)
            }
        }
    }

    fun updateFloatingDockPosition(offsetX: Float, offsetY: Float) {
        viewModelScope.launch {
            preferencesRepository.updateSettings {
                it.copy(floatingDockOffsetX = offsetX, floatingDockOffsetY = offsetY)
            }
        }
    }

    fun openPopover(popover: ActivePopover) {
        _uiState.update { it.copy(activePopover = popover) }
    }

    fun dismissPopovers() {
        _uiState.update {
            it.copy(
                activePopover = ActivePopover.NONE,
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
        val mmLabel = com.bodybth.notelab.core.model.StrokeThickness.formatMmWithUnit(currentBrush.widthMm)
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

    fun updateToolbarEdge(edge: DockEdge) = updateSettings { it.copy(toolbarEdge = edge) }
    fun updateWristGuardEdge(edge: WristGuardEdge) = updateSettings { it.copy(wristGuardEdge = edge) }

    fun renameCurrentDocument(newTitle: String) {
        val doc = _uiState.value.document ?: return
        val cleaned = newTitle.trim().ifBlank { return }
        _uiState.update { it.copy(document = doc.copy(title = cleaned)) }
        viewModelScope.launch {
            noteRepository.renameDocument(doc.id, cleaned)
        }
    }

    fun onWalEvent(pageId: String, record: WalRecord) {
        noteRepository.pageStorage.appendWalAsync(pageId, record)
        val provider = snapshotProvider
        if (provider != null) {
            noteRepository.pageStorage.scheduleCompaction(pageId, provider)
        }
        viewModelScope.launch {
            noteRepository.touchDocument(documentId)
        }
    }

    fun onHistoryStateChanged(canUndo: Boolean, canRedo: Boolean) {
        _uiState.update {
            if (it.canUndo == canUndo && it.canRedo == canRedo) it
            else it.copy(canUndo = canUndo, canRedo = canRedo)
        }
    }

    fun onViewportCommitted(viewportX: Float, viewportY: Float, zoom: Float) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            noteRepository.updateViewport(
                documentId = doc.id,
                pageIndex = doc.lastPageIndex,
                viewportX = viewportX,
                viewportY = viewportY,
                zoom = zoom,
            )
        }
    }

    fun flushSnapshotNow() {
        val provider = snapshotProvider ?: return
        val snapshot = provider()
        if (snapshot.pageId.isNotEmpty()) {
            noteRepository.pageStorage.compactNowAsync(snapshot)
        }
    }

    fun setStatusMessage(message: String?) {
        _uiState.update { it.copy(statusMessage = message) }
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

    override fun onCleared() {
        flushSnapshotNow()
        super.onCleared()
    }

    class Factory(
        private val documentId: String,
        private val noteRepository: NoteRepository,
        private val preferencesRepository: PreferencesRepository,
        private val memoryGovernor: MemoryGovernor,
        private val performanceMonitor: PerformanceMonitor,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(
                documentId = documentId,
                noteRepository = noteRepository,
                preferencesRepository = preferencesRepository,
                memoryGovernor = memoryGovernor,
                performanceMonitor = performanceMonitor,
            ) as T
        }
    }
}
