package com.bodybth.notelab.feature.editor

import android.content.Intent
import android.net.Uri
import android.view.Window
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bodybth.notelab.core.engine.NoteCanvasView
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.core.storage.WalRecord
import com.bodybth.notelab.feature.settings.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Unified Phase 1 + Phase 2 Editor Screen supporting both Infinite Canvas and Multi-Page PDFs.
 * Hosts [NoteCanvasView] inside [AndroidView] with zero Compose recomposition during `ACTION_MOVE`.
 */
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    window: Window?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val perfSnapshot by viewModel.performanceMonitor.snapshot.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var canvasViewRef by remember { mutableStateOf<NoteCanvasView?>(null) }
    var lastAppliedLoadVersion by remember { mutableIntStateOf(0) }
    var lastAppliedLayoutVersion by remember { mutableIntStateOf(0) }
    var lastAppliedJumpEventId by remember { mutableIntStateOf(0) }

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }

    // External PDF import state inside AddPageDialog
    var externalAddPdfUri by remember { mutableStateOf<Uri?>(null) }
    var externalAddPdfName by remember { mutableStateOf<String?>(null) }
    var externalAddPdfCount by remember { mutableIntStateOf(0) }

    // Pending SAF Save target for exported file
    var pendingSaveExport by remember { mutableStateOf<ExportResult?>(null) }

    val relinkPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.relinkPdf(uri, PdfImportMode.INTERNAL_COPY)
        }
    }

    val pickExternalPdfForInsertLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            externalAddPdfUri = uri
            externalAddPdfName = viewModel.pdfImportManager.inspectIncomingUri(uri, fromExternalIntent = false).displayName
            scope.launch {
                externalAddPdfCount = viewModel.pdfImportManager.inspectPageCount(uri)
            }
        }
    }

    val savePdfExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) {
            viewModel.saveExportedFileToUri(src.file, destUri)
        }
    }

    val savePngExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) {
            viewModel.saveExportedFileToUri(src.file, destUri)
        }
    }

    val saveJpgExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) {
            viewModel.saveExportedFileToUri(src.file, destUri)
        }
    }

    // Flush atomic page snapshots on Activity.onPause() for zero data loss
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.flushAllSnapshotsNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushAllSnapshotsNow()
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

    // Automatic Immersive Sticky Mode: hide Android system navigation bar whenever Wrist Guard
    // OR general Editor Immersive Mode is enabled, and cleanly restore on disable or exit.
    val hideSystemNavBars = uiState.settings.wristGuardEnabled || uiState.settings.editorImmersiveMode
    DisposableEffect(window, hideSystemNavBars) {
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (controller != null) {
            if (hideSystemNavBars) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.navigationBars())
            } else {
                controller.show(WindowInsetsCompat.Type.navigationBars())
            }
        }
        onDispose {
            if (controller != null && hideSystemNavBars) {
                controller.show(WindowInsetsCompat.Type.navigationBars())
            }
        }
    }

    var liveWristGuardRect by remember { mutableStateOf<com.bodybth.notelab.core.engine.ScreenRect?>(null) }

    // Sync live Wrist Guard bounds into NoteCanvasView whenever enabled, resized, or view attaches
    LaunchedEffect(uiState.settings.wristGuardEnabled, liveWristGuardRect, canvasViewRef) {
        canvasViewRef?.setWristGuardRect(
            if (uiState.settings.wristGuardEnabled) liveWristGuardRect else null,
        )
    }

    val clipboardHasContent by com.bodybth.notelab.core.engine.NoteLabClipboard.hasContent.collectAsStateWithLifecycle()

    // Push tool changes imperatively to NoteCanvasView
    LaunchedEffect(uiState.toolState, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        val ts = uiState.toolState
        view.updateActiveTool(
            toolType = ts.toolType,
            brushConfig = ts.activeBrush,
            eraserRadiusPx = ts.eraserRadiusPx,
            eraserMode = ts.eraserMode,
            eraserHighlighterOnly = ts.eraserHighlighterOnly,
            shapeType = ts.shapeType,
            shapeColorArgb = ts.shapeColorArgb,
            shapeWidthPx = ts.shapeWidthPx,
            shapeOpacity = ts.shapeOpacity,
            shapeFillEnabled = ts.shapeFillEnabled,
            laserMode = ts.laserMode,
            laserColorArgb = ts.laserColorArgb,
            zoomLocked = ts.zoomLocked,
        )
    }

    // Push Zoom Box state imperatively to NoteCanvasView
    LaunchedEffect(uiState.zoomBoxState, canvasViewRef) {
        canvasViewRef?.setZoomBoxState(uiState.zoomBoxState)
    }

    // Push user settings imperatively to NoteCanvasView
    LaunchedEffect(uiState.settings, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        view.updateUserSettings(uiState.settings)
    }

    // Push Smart Dark Mode imperatively
    LaunchedEffect(uiState.document?.smartDarkMode, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        val dark = uiState.document?.smartDarkMode ?: false
        view.updateSmartDarkMode(dark)
    }

    // Load document or update multi-page layout into NoteCanvasView
    LaunchedEffect(uiState.loadVersion, uiState.layoutVersion, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        val doc = uiState.document ?: return@LaunchedEffect
        val isFreshLoad = uiState.loadVersion != lastAppliedLoadVersion
        val isLayoutChange = uiState.layoutVersion != lastAppliedLayoutVersion
        if (!isFreshLoad && !isLayoutChange) return@LaunchedEffect

        lastAppliedLoadVersion = uiState.loadVersion
        lastAppliedLayoutVersion = uiState.layoutVersion

        if (doc.mode == DocumentMode.INFINITE_CANVAS) {
            val snapshot = uiState.loadedInfiniteSnapshot ?: return@LaunchedEffect
            if (isFreshLoad) {
                view.loadInfinitePageSnapshot(
                    snapshot = snapshot,
                    initialViewportX = doc.lastViewportX,
                    initialViewportY = doc.lastViewportY,
                    initialZoom = doc.lastZoom,
                )
            }
        } else {
            view.loadMultiPageDocument(
                pages = uiState.pages,
                browsingMode = doc.browsingMode,
                pdfSourceUri = doc.pdfSourceUri,
                smartDarkMode = doc.smartDarkMode,
                restoreViewport = isFreshLoad,
                initialPageIndex = doc.lastPageIndex,
                initialViewportX = doc.lastViewportX,
                initialViewportY = doc.lastViewportY,
                initialZoom = doc.lastZoom,
                isNotebookMode = doc.mode == DocumentMode.NOTEBOOK,
            )
        }
        viewModel.registerSnapshotProviders(
            byPage = { pid -> view.buildSnapshotForPage(pid) },
            allLoaded = { view.buildAllDirtySnapshots() },
        )
    }

    // Handle Jump to Page events
    LaunchedEffect(uiState.jumpToPageEvent, canvasViewRef) {
        val view = canvasViewRef ?: return@LaunchedEffect
        val evt = uiState.jumpToPageEvent ?: return@LaunchedEffect
        if (evt.first != lastAppliedJumpEventId) {
            lastAppliedJumpEventId = evt.first
            view.jumpToPage(evt.second, preserveZoom = false)
        }
    }

    // Auto-dismiss transient status banner
    LaunchedEffect(uiState.statusMessage, uiState.lastSoftDeletedPageIds) {
        if (uiState.statusMessage != null) {
            delay(if (uiState.hasUndoableDeletedPages) 4_500L else 2_500L)
            viewModel.setStatusMessage(null)
        }
    }

    val isPdfDoc = uiState.document?.mode == DocumentMode.PDF
    val isMultiPageDoc = uiState.document?.mode != DocumentMode.INFINITE_CANVAS
    val toolbarEdge = uiState.settings.toolbarEdge

    val toolbarContent: @Composable () -> Unit = {
        MainToolbar(
            title = uiState.document?.title ?: "Untitled Canvas",
            isMultiPageDocument = isMultiPageDoc,
            isPdfDocument = isPdfDoc,
            isCurrentPagePdfBacked = uiState.currentPage?.isPdfPage == true,
            currentPageNumber = (uiState.currentPageIndex + 1).coerceIn(1, uiState.pages.size.coerceAtLeast(1)),
            totalPageCount = uiState.pages.size.coerceAtLeast(1),
            deletedPagesCount = uiState.deletedPages.size,
            isCurrentPageBookmarked = uiState.currentPage?.isBookmarked == true,
            browsingMode = uiState.document?.browsingMode ?: BrowsingMode.VERTICAL_CONTINUOUS,
            smartDarkMode = uiState.document?.smartDarkMode == true,
            toolState = uiState.toolState,
            canUndo = uiState.canUndo,
            canRedo = uiState.canRedo,
            wristGuardEnabled = uiState.settings.wristGuardEnabled,
            floatingDockVisible = uiState.settings.showFloatingPenDock,
            zoomBoxEnabled = uiState.zoomBoxState.isEnabled,
            layersPanelOpen = uiState.layersPanelOpen,
            dockEdge = toolbarEdge,
            onBack = {
                viewModel.flushAllSnapshotsNow()
                onBack()
            },
            onTitleClick = {
                renameDraft = uiState.document?.title ?: ""
                showRenameDialog = true
            },
            onUndo = { canvasViewRef?.undo() },
            onRedo = { canvasViewRef?.redo() },
            onToolTap = viewModel::onToolTapped,
            onToggleZoomBox = viewModel::toggleZoomBox,
            onToggleLayersPanel = {
                canvasViewRef?.getCurrentPageLayers()?.let { (layers, activeId) ->
                    viewModel.onLayersChanged(layers, activeId)
                }
                viewModel.toggleLayersPanel()
            },
            onToggleZoomLock = viewModel::toggleZoomLock,
            onToggleWristGuard = viewModel::toggleWristGuard,
            onToggleFloatingDock = viewModel::toggleFloatingPenDock,
            onOpenSettings = { viewModel.openPopover(ActivePopover.SETTINGS) },
            onOpenJumpToPage = { viewModel.openPopover(ActivePopover.JUMP_TO_PAGE) },
            onOpenOverview = { viewModel.openPopover(ActivePopover.DOCUMENT_OVERVIEW) },
            onOpenPageMargins = { viewModel.openPopover(ActivePopover.PAGE_MARGINS) },
            onOpenAddPage = {
                externalAddPdfUri = null
                externalAddPdfName = null
                externalAddPdfCount = 0
                viewModel.openPopover(ActivePopover.ADD_PAGE)
            },
            onOpenChangeTemplate = { viewModel.openPopover(ActivePopover.CHANGE_TEMPLATE) },
            onOpenChangeDefaultTemplate = { viewModel.openPopover(ActivePopover.CHANGE_DEFAULT_TEMPLATE) },
            onOpenDeletedPages = { viewModel.openPopover(ActivePopover.DELETED_PAGES) },
            onToggleBookmark = {
                uiState.currentPage?.let { viewModel.toggleBookmark(it.id) }
            },
            onSelectBrowsingMode = viewModel::setBrowsingMode,
            onToggleSmartDarkMode = viewModel::toggleSmartDarkMode,
            onOpenExport = { viewModel.openPopover(ActivePopover.EXPORT) },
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

            // Compute safe insets inside canvasArea depending on toolbar edge and immersive mode
            val statusTopPx = if (toolbarEdge == DockEdge.TOP) 0f else WindowInsets.statusBars.getTop(density).toFloat()
            val navBottomPx = if (hideSystemNavBars || toolbarEdge == DockEdge.BOTTOM || uiState.zoomBoxState.isEnabled) {
                0f
            } else {
                WindowInsets.navigationBars.getBottom(density).toFloat()
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    NoteCanvasView(ctx).apply {
                        attachDependencies(
                            memoryGovernor = viewModel.memoryGovernor,
                            performanceMonitor = viewModel.performanceMonitor,
                            pdfController = viewModel.pdfController,
                            pageStorage = viewModel.noteRepository.pageStorage,
                            listener = object : NoteCanvasView.EngineListener {
                                override fun onWalEvent(pageId: String, record: WalRecord) {
                                    viewModel.onWalEvent(pageId, record)
                                }

                                override fun onHistoryStateChanged(canUndo: Boolean, canRedo: Boolean) {
                                    viewModel.onHistoryStateChanged(canUndo, canRedo)
                                }

                                override fun onViewportCommitted(
                                    pageIndex: Int,
                                    viewportX: Float,
                                    viewportY: Float,
                                    zoom: Float,
                                ) {
                                    viewModel.onViewportCommitted(pageIndex, viewportX, viewportY, zoom)
                                }

                                override fun onActivePageChanged(pageIndex: Int, pageId: String) {
                                    viewModel.onActivePageChanged(pageIndex)
                                }

                                override fun onPdfSourceMissing(sourceUriOrPath: String) {
                                    viewModel.onPdfSourceMissing()
                                }

                                override fun onAutoAppendNewPage() {
                                    viewModel.autoAppendNewPage()
                                }

                                override fun onLayersChanged(
                                    pageId: String,
                                    layers: List<com.bodybth.notelab.core.model.Layer>,
                                    activeLayerId: String,
                                ) {
                                    viewModel.onLayersChanged(layers, activeLayerId)
                                }

                                override fun onLassoSelectionChanged(
                                    selectedCount: Int,
                                    screenBounds: com.bodybth.notelab.core.engine.ScreenRect?,
                                ) {
                                    viewModel.onLassoSelectionChanged(selectedCount, screenBounds)
                                }

                                override fun onZoomBoxStateChanged(state: com.bodybth.notelab.core.engine.ZoomBoxState) {
                                    viewModel.updateZoomBoxState(state)
                                }

                                override fun onBlockedByLayerState(message: String) {
                                    viewModel.setStatusMessage(message)
                                }
                            },
                        )
                        canvasViewRef = this
                    }
                },
            )

            // Non-destructive "PDF Source Missing" Banner with Relink PDF button
            if (uiState.isPdfSourceMissing) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(12.dp)
                        .zIndex(7f),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Original linked PDF unavailable",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = "All your annotations are safe. Relink the PDF to restore pages.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Button(onClick = { relinkPdfLauncher.launch(arrayOf("application/pdf")) }) {
                            Text("Relink PDF")
                        }
                    }
                }
            }

            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }

            // Two-Layer Bulletproof Capacitive Wrist Guard Shield (docked flush against physical edge)
            if (uiState.settings.wristGuardEnabled && !uiState.zoomBoxState.isEnabled) {
                WristGuardOverlay(
                    edge = uiState.settings.wristGuardEdge,
                    sizeDp = uiState.settings.wristGuardSizeDp,
                    opacity = uiState.settings.wristGuardOpacity,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    onBoundsChanged = { rect -> liveWristGuardRect = rect },
                    onSizeCommitted = viewModel::updateWristGuardSizeDp,
                )
            }

            // Smooth 1:1 Draggable & Auto-Orienting Floating Pen Dock
            if (uiState.settings.showFloatingPenDock) {
                FloatingPenDock(
                    presets = uiState.presets,
                    activePresetId = uiState.toolState.activePresetId,
                    persistedOrientation = uiState.settings.floatingDockOrientation,
                    initialNormX = uiState.settings.floatingDockNormX,
                    initialNormY = uiState.settings.floatingDockNormY,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    safeInsetTopPx = statusTopPx,
                    safeInsetBottomPx = navBottomPx,
                    safeInsetLeftPx = 0f,
                    safeInsetRightPx = 0f,
                    onSelectPreset = viewModel::selectPreset,
                    onEditPreset = viewModel::startEditPreset,
                    onAddPreset = viewModel::startCreatePreset,
                    onDockStateCommitted = viewModel::commitFloatingDockState,
                )
            }

            // Floating Lasso Selection Bar
            val lassoBounds = uiState.lassoScreenBounds
            if (uiState.lassoSelectedCount > 0 && lassoBounds != null) {
                LassoSelectionBar(
                    selectedCount = uiState.lassoSelectedCount,
                    screenBounds = lassoBounds,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    layers = uiState.activePageLayers,
                    onOpenStyle = { viewModel.openPopover(ActivePopover.LASSO_STYLE) },
                    onCopy = {
                        canvasViewRef?.lassoCopy()
                        viewModel.setStatusMessage("Copied ${uiState.lassoSelectedCount} item(s)")
                    },
                    onCut = {
                        canvasViewRef?.lassoCut()
                        viewModel.setStatusMessage("Cut selection to clipboard")
                    },
                    onDuplicate = { canvasViewRef?.lassoDuplicate() },
                    onMoveToLayer = { targetId -> canvasViewRef?.lassoMoveToLayer(targetId) },
                    onDelete = { canvasViewRef?.lassoDelete() },
                    onClearSelection = { canvasViewRef?.clearLassoSelection() },
                    modifier = Modifier.zIndex(7f),
                )
            } else if (
                uiState.toolState.toolType == com.bodybth.notelab.core.model.ToolType.LASSO &&
                clipboardHasContent
            ) {
                LassoPastePill(
                    itemCount = com.bodybth.notelab.core.engine.NoteLabClipboard.itemCount,
                    onPaste = { canvasViewRef?.lassoPaste() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .zIndex(7f),
                )
            }

            // StarNote-Style Floating Layers Panel (top-right corner)
            if (uiState.layersPanelOpen) {
                LayersPanel(
                    layers = uiState.activePageLayers,
                    activeLayerId = uiState.activeLayerId,
                    refreshTick = uiState.layersRefreshTick,
                    renderThumbnails = {
                        canvasViewRef?.renderCurrentPageLayerThumbnails(sizePx = 96) ?: emptyMap()
                    },
                    onSelectLayer = { id -> canvasViewRef?.selectActiveLayer(id) },
                    onAddLayer = { canvasViewRef?.addLayer() },
                    onRenameLayer = { id, name -> canvasViewRef?.renameLayer(id, name) },
                    onToggleVisibility = { id -> canvasViewRef?.toggleLayerVisibility(id) },
                    onToggleLock = { id -> canvasViewRef?.toggleLayerLock(id) },
                    onSetOpacity = { id, op -> canvasViewRef?.setLayerOpacity(id, op) },
                    onMoveLayer = { id, delta -> canvasViewRef?.moveLayer(id, delta) },
                    onClearLayer = { id -> canvasViewRef?.clearLayer(id) },
                    onMergeDown = { id -> canvasViewRef?.mergeLayerDown(id) },
                    onDeleteLayer = { id -> canvasViewRef?.deleteLayer(id) },
                    onDismiss = viewModel::closeLayersPanel,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 12.dp)
                        .zIndex(9f),
                )
            }

            // Tool Options Popover
            if (uiState.activePopover == ActivePopover.TOOL_OPTIONS) {
                ToolOptionsPopover(
                    toolState = uiState.toolState,
                    recentColors = uiState.settings.recentColors,
                    autoShapeSnapEnabled = uiState.settings.autoShapeSnapEnabled,
                    clipboardHasContent = clipboardHasContent,
                    clipboardItemCount = com.bodybth.notelab.core.engine.NoteLabClipboard.itemCount,
                    onUpdateBrush = viewModel::updateActiveBrush,
                    onSelectQuickColor = viewModel::applyColorToActiveTool,
                    onOpenColorPalette = { viewModel.openPopover(ActivePopover.COLOR_PALETTE) },
                    onToggleAutoShapeSnap = viewModel::setAutoShapeSnapEnabled,
                    onUpdateEraserRadius = viewModel::updateEraserRadius,
                    onSelectEraserMode = viewModel::setEraserMode,
                    onToggleEraserHighlighterOnly = viewModel::setEraserHighlighterOnly,
                    onSelectShapeType = viewModel::setShapeType,
                    onUpdateShapeWidth = viewModel::updateShapeWidth,
                    onUpdateShapeOpacity = viewModel::updateShapeOpacity,
                    onToggleShapeFill = viewModel::setShapeFillEnabled,
                    onSelectLaserMode = viewModel::setLaserMode,
                    onSelectLaserColor = viewModel::setLaserColor,
                    onLassoPaste = { canvasViewRef?.lassoPaste() },
                    onClearPage = { canvasViewRef?.clearCurrentPage() },
                    onDismiss = viewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(8f),
                )
            }

            // Lasso Style Popover (recolor / resize selection in place)
            if (uiState.activePopover == ActivePopover.LASSO_STYLE && uiState.lassoSelectedCount > 0) {
                LassoStylePopover(
                    recentColors = uiState.settings.recentColors,
                    onApplyColor = { color ->
                        canvasViewRef?.lassoUpdateStyle(newColorArgb = color)
                        viewModel.recordRecentColor(color)
                    },
                    onApplyWidthPx = { w ->
                        canvasViewRef?.lassoUpdateStyle(newWidthWorld = w)
                    },
                    onDismiss = viewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(9f),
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
                    onOpacityChange = viewModel::updateActiveToolOpacity,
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

    val canvasWithOptionalZoomBox: @Composable (Modifier) -> Unit = { containerMod ->
        Column(modifier = containerMod) {
            canvasArea(Modifier.weight(1f).fillMaxWidth())
            if (uiState.zoomBoxState.isEnabled) {
                ZoomBoxPanel(
                    hostCanvasView = canvasViewRef,
                    zoomBoxState = uiState.zoomBoxState,
                    toolState = uiState.toolState,
                    settings = uiState.settings,
                    hideNavBarPadding = hideSystemNavBars || toolbarEdge == DockEdge.BOTTOM,
                    onZoomChange = { z -> viewModel.zoomBoxChangeZoom(z, canvasViewRef?.getDocumentClampBounds()) },
                    onStepLeft = { viewModel.zoomBoxStepLeft(canvasViewRef?.getDocumentClampBounds()) },
                    onStepRight = { viewModel.zoomBoxStepRight(canvasViewRef?.getDocumentClampBounds()) },
                    onCarriageReturn = { viewModel.zoomBoxCarriageReturn(canvasViewRef?.getDocumentClampBounds()) },
                    onToggleAutoAdvance = viewModel::zoomBoxToggleAutoAdvance,
                    onClose = viewModel::toggleZoomBox,
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (toolbarEdge) {
            DockEdge.TOP -> Column(modifier = Modifier.fillMaxSize()) {
                toolbarContent()
                canvasWithOptionalZoomBox(Modifier.weight(1f).fillMaxWidth())
            }
            DockEdge.BOTTOM -> Column(modifier = Modifier.fillMaxSize()) {
                canvasWithOptionalZoomBox(Modifier.weight(1f).fillMaxWidth())
                toolbarContent()
            }
            DockEdge.LEFT -> Row(modifier = Modifier.fillMaxSize()) {
                toolbarContent()
                canvasWithOptionalZoomBox(Modifier.weight(1f).fillMaxSize())
            }
            DockEdge.RIGHT -> Row(modifier = Modifier.fillMaxSize()) {
                canvasWithOptionalZoomBox(Modifier.weight(1f).fillMaxSize())
                toolbarContent()
            }
        }

        // Document Overview Grid Overlay (PDF & Traditional Notebook)
        if (uiState.activePopover == ActivePopover.DOCUMENT_OVERVIEW && isMultiPageDoc) {
            DocumentOverviewScreen(
                pages = uiState.pages,
                currentPageIndex = uiState.currentPageIndex,
                primaryPdfSource = uiState.document?.pdfSourceUri,
                pdfController = viewModel.pdfController,
                onJumpToPage = viewModel::jumpToPage,
                onReorderPage = viewModel::reorderPage,
                onRotatePage = { pid ->
                    viewModel.rotatePage(pid) { canvasViewRef?.invalidatePdfPageTiles(it) }
                },
                onDuplicatePage = viewModel::duplicatePage,
                onDeletePage = viewModel::softDeletePage,
                onBatchRotatePages = { ids ->
                    viewModel.rotatePagesBatch(ids) { canvasViewRef?.invalidatePdfPageTiles(it) }
                },
                onBatchDuplicatePages = viewModel::duplicatePagesBatch,
                onBatchDeletePages = viewModel::softDeletePagesBatch,
                onBatchExportPages = viewModel::openExportWithPageRange,
                onToggleBookmark = viewModel::toggleBookmark,
                onAddPage = {
                    externalAddPdfUri = null
                    externalAddPdfName = null
                    externalAddPdfCount = 0
                    viewModel.openPopover(ActivePopover.ADD_PAGE)
                },
                onClose = viewModel::dismissPopovers,
            )
        }

        // Deleted Pages Trash Bin Overlay
        if (uiState.activePopover == ActivePopover.DELETED_PAGES && isMultiPageDoc) {
            DeletedPagesScreen(
                deletedPages = uiState.deletedPages,
                primaryPdfSource = uiState.document?.pdfSourceUri,
                pdfController = viewModel.pdfController,
                onRestorePage = viewModel::restoreDeletedPage,
                onPermanentDeletePage = viewModel::permanentlyDeleteTrashedPage,
                onEmptyTrash = viewModel::emptyDeletedPagesTrash,
                onClose = viewModel::dismissPopovers,
            )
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
                    viewModel.flushAllSnapshotsNow()
                    viewModel.dismissPopovers()
                    viewModel.setStatusMessage("Stress test added 5,000 strokes (total: $total)")
                },
                onClearTileCache = {
                    canvasViewRef?.clearTileCache()
                    viewModel.pdfController.clearThumbnails()
                    memoryRefreshTick++
                    viewModel.setStatusMessage("Ink & PDF tile caches cleared")
                },
                onClose = viewModel::dismissPopovers,
            )
        }

        // Status snackbar (with Undo button for single or batch soft-deleted pages!)
        uiState.statusMessage?.let { msg ->
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .zIndex(25f),
                action = if (uiState.hasUndoableDeletedPages) {
                    {
                        TextButton(onClick = viewModel::undoSoftDeletePage) {
                            Text("UNDO")
                        }
                    }
                } else {
                    null
                },
            ) {
                Text(msg)
            }
        }
    }

    // Page Margins Dialog
    if (uiState.activePopover == ActivePopover.PAGE_MARGINS) {
        uiState.currentPage?.let { activePage ->
            PageMarginsDialog(
                page = activePage,
                onApply = viewModel::updatePageMargins,
                onDismiss = viewModel::dismissPopovers,
            )
        }
    }

    // Add Page Dialog (5 Vector Templates + Recently Used + Import External PDF)
    if (uiState.activePopover == ActivePopover.ADD_PAGE) {
        val doc = uiState.document
        AddPageDialog(
            defaultTemplate = doc?.defaultTemplateType ?: uiState.settings.quickNoteTemplate,
            defaultPaperTint = doc?.defaultPaperTint ?: uiState.settings.quickNotePaperTint,
            defaultSpacing = doc?.defaultTemplateSpacing ?: uiState.settings.quickNoteSpacing,
            recentTemplates = uiState.settings.recentTemplates,
            selectedExternalPdfUri = externalAddPdfUri,
            selectedExternalPdfName = externalAddPdfName,
            selectedExternalPdfPageCount = externalAddPdfCount,
            onPickExternalPdf = { pickExternalPdfForInsertLauncher.launch(arrayOf("application/pdf")) },
            onAddTemplatePage = viewModel::addTemplatePage,
            onImportExternalPdfPages = viewModel::importPagesFromAnotherPdf,
            onDismiss = viewModel::dismissPopovers,
        )
    }

    // Change Template (Current Page Only)
    if (uiState.activePopover == ActivePopover.CHANGE_TEMPLATE) {
        uiState.currentPage?.let { activePage ->
            ChangeTemplateDialog(
                title = "Change Template (This Page)",
                subtitle = "Updates only page ${uiState.currentPageIndex + 1}. Your strokes remain untouched.",
                initialTemplate = activePage.templateType,
                initialTint = activePage.paperTint,
                initialSpacing = activePage.templateSpacing,
                onApply = viewModel::changeCurrentPageTemplate,
                onDismiss = viewModel::dismissPopovers,
            )
        }
    }

    // Change New Page Template (Document Default)
    if (uiState.activePopover == ActivePopover.CHANGE_DEFAULT_TEMPLATE) {
        uiState.document?.let { doc ->
            ChangeTemplateDialog(
                title = "Change New Page Template",
                subtitle = "Sets the default vector template and paper tint for newly appended pages in this document.",
                initialTemplate = doc.defaultTemplateType,
                initialTint = doc.defaultPaperTint,
                initialSpacing = doc.defaultTemplateSpacing,
                onApply = viewModel::changeDefaultNewPageTemplate,
                onDismiss = viewModel::dismissPopovers,
            )
        }
    }

    // Jump to Page Dialog
    if (uiState.activePopover == ActivePopover.JUMP_TO_PAGE && isMultiPageDoc) {
        JumpToPageDialog(
            currentPageNumber = (uiState.currentPageIndex + 1).coerceIn(1, uiState.pages.size.coerceAtLeast(1)),
            totalPages = uiState.pages.size.coerceAtLeast(1),
            onJump = viewModel::jumpToPage,
            onOpenOverview = { viewModel.openPopover(ActivePopover.DOCUMENT_OVERVIEW) },
            onDismiss = viewModel::dismissPopovers,
        )
    }

    // Export Dialog (Vector PDF + Page Image + Save to Storage + Share to PdfLab)
    if (uiState.activePopover == ActivePopover.EXPORT) {
        ExportDialog(
            isPdfDocument = isMultiPageDoc,
            currentPageNumber = (uiState.currentPageIndex + 1).coerceIn(1, uiState.pages.size.coerceAtLeast(1)),
            totalPages = uiState.pages.size.coerceAtLeast(1),
            isExporting = uiState.isExporting,
            progressText = uiState.exportProgressText,
            exportResult = uiState.lastExportResult,
            onExportFullPdf = viewModel::exportFullPdf,
            onExportRangePdf = viewModel::exportRangePdf,
            onExportCurrentImage = viewModel::exportCurrentPageImage,
            onSaveToStorage = { exported ->
                pendingSaveExport = exported
                when (exported.mimeType) {
                    "application/pdf" -> savePdfExportLauncher.launch(exported.suggestedFileName)
                    "image/png" -> savePngExportLauncher.launch(exported.suggestedFileName)
                    else -> saveJpgExportLauncher.launch(exported.suggestedFileName)
                }
            },
            onShareToPdfLab = { exported ->
                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    exported.file,
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = exported.mimeType
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    putExtra(Intent.EXTRA_SUBJECT, exported.suggestedFileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share / Open in PdfLab"))
            },
            onDismiss = viewModel::dismissPopovers,
            initialPageRange = uiState.exportInitialPageRange,
        )
    }

    // Preset Editor Dialog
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
            title = { Text("Rename Document") },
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
