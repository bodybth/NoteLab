package com.bodybth.notelab.feature.editor

import android.view.Window
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bodybth.notelab.core.engine.NoteCanvasView
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.storage.WalRecord
import com.bodybth.notelab.feature.settings.SettingsScreen
import kotlinx.coroutines.delay

/**
 * Main Phase 1 Infinite Canvas Editor Screen.
 * Hosts [NoteCanvasView] inside [AndroidView] and pushes tool/settings changes imperatively
 * without causing Compose recomposition during `ACTION_MOVE`.
 */
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    window: Window?,
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val perfSnapshot by viewModel.performanceMonitor.snapshot.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var canvasViewRef by remember { mutableStateOf<NoteCanvasView?>(null) }
    var lastAppliedLoadVersion by remember { mutableIntStateOf(0) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }

    // Flush atomic page snapshot on Activity.onPause() for zero data loss
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.flushSnapshotNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushSnapshotNow()
        }
    }

    // Bind PerformanceMonitor to Activity Window only when HUD is enabled
    LaunchedEffect(uiState.settings.showPerformanceOverlay, window) {
        viewModel.performanceMonitor.setEnabled(uiState.settings.showPerformanceOverlay, window)
    }
    DisposableEffect(Unit) {
        onDispose {
            viewModel.performanceMonitor.setEnabled(false, null)
        }
    }

    // Push tool changes imperatively to NoteCanvasView
    LaunchedEffect(uiState.toolState, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        val ts = uiState.toolState
        view.updateActiveTool(
            toolType = ts.toolType,
            brushConfig = ts.activeBrush,
            eraserRadiusPx = ts.eraserRadiusPx,
            zoomLocked = ts.zoomLocked,
        )
    }

    // Push user settings imperatively to NoteCanvasView
    LaunchedEffect(uiState.settings, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        view.updateUserSettings(uiState.settings)
    }

    // Load page snapshot into NoteCanvasView when ready
    LaunchedEffect(uiState.loadVersion, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        val snapshot = uiState.loadedSnapshot ?: return@LaunchedEffect
        val doc = uiState.document ?: return@LaunchedEffect
        if (uiState.loadVersion != lastAppliedLoadVersion) {
            lastAppliedLoadVersion = uiState.loadVersion
            view.loadPageSnapshot(
                snapshot = snapshot,
                initialViewportX = doc.lastViewportX,
                initialViewportY = doc.lastViewportY,
                initialZoom = doc.lastZoom,
            )
            viewModel.registerSnapshotProvider { view.buildCurrentSnapshot() }
        }
    }

    // Auto-dismiss transient status banner (e.g. Stress Test complete)
    LaunchedEffect(uiState.statusMessage) {
        if (uiState.statusMessage != null) {
            delay(2_500L)
            viewModel.setStatusMessage(null)
        }
    }

    val toolbarContent: @Composable () -> Unit = {
        MainToolbar(
            title = uiState.document?.title ?: "Untitled Canvas",
            toolState = uiState.toolState,
            canUndo = uiState.canUndo,
            canRedo = uiState.canRedo,
            wristGuardEnabled = uiState.settings.wristGuardEnabled,
            floatingDockVisible = uiState.settings.showFloatingPenDock,
            dockEdge = uiState.settings.toolbarEdge,
            onBack = {
                viewModel.flushSnapshotNow()
                onBack()
            },
            onTitleClick = {
                renameDraft = uiState.document?.title ?: ""
                showRenameDialog = true
            },
            onUndo = { canvasViewRef?.undo() },
            onRedo = { canvasViewRef?.redo() },
            onToolTap = viewModel::onToolTapped,
            onToggleZoomLock = viewModel::toggleZoomLock,
            onToggleWristGuard = viewModel::toggleWristGuard,
            onToggleFloatingDock = viewModel::toggleFloatingPenDock,
            onOpenSettings = { viewModel.openPopover(ActivePopover.SETTINGS) },
        )
    }

    val canvasArea: @Composable (Modifier) -> Unit = { areaModifier ->
        BoxWithConstraints(
            modifier = areaModifier
                .clipToBounds()
                .zIndex(0f),
        ) {
            val density = LocalDensity.current
            val containerWidthPx = with(density) { maxWidth.toPx() }
            val containerHeightPx = with(density) { maxHeight.toPx() }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    NoteCanvasView(ctx).apply {
                        attachDependencies(
                            memoryGovernor = viewModel.memoryGovernor,
                            performanceMonitor = viewModel.performanceMonitor,
                            listener = object : NoteCanvasView.EngineListener {
                                override fun onWalEvent(pageId: String, record: WalRecord) {
                                    viewModel.onWalEvent(pageId, record)
                                }

                                override fun onHistoryStateChanged(canUndo: Boolean, canRedo: Boolean) {
                                    viewModel.onHistoryStateChanged(canUndo, canRedo)
                                }

                                override fun onViewportCommitted(
                                    viewportX: Float,
                                    viewportY: Float,
                                    zoom: Float,
                                ) {
                                    viewModel.onViewportCommitted(viewportX, viewportY, zoom)
                                }
                            },
                        )
                        canvasViewRef = this
                    }
                },
            )

            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }

            // Capacitive Wrist Guard Shield
            if (uiState.settings.wristGuardEnabled) {
                WristGuardOverlay(
                    edge = uiState.settings.wristGuardEdge,
                    sizeDp = uiState.settings.wristGuardSizeDp,
                    opacity = uiState.settings.wristGuardOpacity,
                    onSizeCommitted = viewModel::updateWristGuardSizeDp,
                )
            }

            // Independent Floating Pen Dock
            if (uiState.settings.showFloatingPenDock) {
                FloatingPenDock(
                    presets = uiState.presets,
                    activePresetId = uiState.toolState.activePresetId,
                    orientation = uiState.settings.floatingDockOrientation,
                    initialOffsetX = uiState.settings.floatingDockOffsetX,
                    initialOffsetY = uiState.settings.floatingDockOffsetY,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    onSelectPreset = viewModel::selectPreset,
                    onEditPreset = viewModel::startEditPreset,
                    onAddPreset = viewModel::startCreatePreset,
                    onToggleOrientation = viewModel::toggleFloatingDockOrientation,
                    onPositionCommitted = viewModel::updateFloatingDockPosition,
                )
            }

            // Tool Options Popover
            if (uiState.activePopover == ActivePopover.TOOL_OPTIONS) {
                ToolOptionsPopover(
                    toolState = uiState.toolState,
                    recentColors = uiState.settings.recentColors,
                    onUpdateBrush = viewModel::updateActiveBrush,
                    onSelectQuickColor = viewModel::applyColorToActiveTool,
                    onOpenColorPalette = { viewModel.openPopover(ActivePopover.COLOR_PALETTE) },
                    onUpdateEraserRadius = viewModel::updateEraserRadius,
                    onClearPage = { canvasViewRef?.clearPage() },
                    onDismiss = viewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(8f),
                )
            }

            // Rich Color Palette Popover
            if (uiState.activePopover == ActivePopover.COLOR_PALETTE) {
                ColorPalettePopover(
                    currentColorArgb = uiState.toolState.activeBrush.colorArgb,
                    currentOpacity = uiState.toolState.activeBrush.opacity,
                    recentColors = uiState.settings.recentColors,
                    favoriteColors = uiState.settings.favoriteColors,
                    onSelectColor = viewModel::applyColorToActiveTool,
                    onOpacityChange = { op -> viewModel.updateActiveBrush { it.copy(opacity = op) } },
                    onToggleFavorite = viewModel::toggleFavoriteColor,
                    onDismiss = viewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(8f),
                )
            }

            // Toggleable Performance Measurement HUD
            if (uiState.settings.showPerformanceOverlay) {
                PerformanceOverlayHud(
                    snapshot = perfSnapshot,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .zIndex(6f),
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (uiState.settings.toolbarEdge) {
            DockEdge.TOP -> Column(modifier = Modifier.fillMaxSize()) {
                toolbarContent()
                canvasArea(Modifier.weight(1f).fillMaxWidth())
            }
            DockEdge.BOTTOM -> Column(modifier = Modifier.fillMaxSize()) {
                canvasArea(Modifier.weight(1f).fillMaxWidth())
                toolbarContent()
            }
            DockEdge.LEFT -> Row(modifier = Modifier.fillMaxSize()) {
                toolbarContent()
                canvasArea(Modifier.weight(1f).fillMaxSize())
            }
            DockEdge.RIGHT -> Row(modifier = Modifier.fillMaxSize()) {
                canvasArea(Modifier.weight(1f).fillMaxSize())
                toolbarContent()
            }
        }

        // Split-Pane Settings Overlay
        if (uiState.activePopover == ActivePopover.SETTINGS) {
            var memoryRefreshTick by remember { mutableIntStateOf(0) }
            val memorySnapshot = remember(memoryRefreshTick) { viewModel.memoryGovernor.snapshot() }
            SettingsScreen(
                settings = uiState.settings,
                memorySnapshot = memorySnapshot,
                onUpdateSettings = viewModel::updateSettings,
                onRunStressTest = {
                    val total = canvasViewRef?.generateStressTestStrokes(5_000) ?: 0
                    viewModel.flushSnapshotNow()
                    viewModel.dismissPopovers()
                    viewModel.setStatusMessage("Stress test added 5,000 strokes (total: $total)")
                },
                onClearTileCache = {
                    canvasViewRef?.clearTileCache()
                    memoryRefreshTick++
                    viewModel.setStatusMessage("Tile cache cleared")
                },
                onClose = viewModel::dismissPopovers,
            )
        }

        // Status snackbar visible over both canvas and Settings overlay
        uiState.statusMessage?.let { msg ->
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .zIndex(25f),
            ) {
                Text(msg)
            }
        }
    }

    // Preset Editor Dialog (Add / Edit / Reorder / Delete + Full Color Palette)
    uiState.editingPreset?.let { preset ->
        val idx = uiState.presets.indexOfFirst { it.id == preset.id }
        PresetEditorDialog(
            preset = preset,
            isCreating = uiState.isCreatingPreset,
            canDelete = uiState.presets.size > 1,
            canMoveBackward = idx > 0,
            canMoveForward = idx >= 0 && idx < uiState.presets.lastIndex,
            recentColors = uiState.settings.recentColors,
            favoriteColors = uiState.settings.favoriteColors,
            onToggleFavoriteColor = viewModel::toggleFavoriteColor,
            onRecordRecentColor = viewModel::recordRecentColor,
            onSave = viewModel::savePreset,
            onDelete = viewModel::deletePreset,
            onMove = viewModel::movePreset,
            onDismiss = viewModel::cancelPresetEditor,
        )
    }

    // Document Rename Dialog
    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Canvas") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameCurrentDocument(renameDraft)
                        showRenameDialog = false
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
