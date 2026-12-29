package com.bodybth.notelab.feature.editor

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Window
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SwapHoriz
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bodybth.notelab.AppContainer
import com.bodybth.notelab.core.engine.NoteCanvasView
import com.bodybth.notelab.core.engine.NoteLabClipboard
import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.ImageElement
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.OpenTab
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.TabWorkspaceController
import com.bodybth.notelab.core.model.TabWorkspaceState
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.WorkspacePane
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.core.storage.WalRecord
import com.bodybth.notelab.feature.settings.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

private enum class DocumentPickerPurpose {
    OPEN_NEW_TAB,
    PICK_FOR_SPLIT,
}

private enum class WorkspaceAuthKind {
    OPEN_NEW_TAB,
    ENABLE_SPLIT,
    SWITCH_TAB,
    UNLOCK_PANE,
}

private data class PendingWorkspaceAuth(
    val docId: String,
    val docTitle: String,
    val docMode: DocumentMode,
    val kind: WorkspaceAuthKind,
)

private data class CropSession(
    val pane: WorkspacePane,
    val isRecroppingExistingImage: Boolean,
    val initialRect: ScreenRect? = null,
)

private data class TextEditSession(
    val pane: WorkspacePane,
    val pageId: String,
    val element: TextElement,
)

private data class StickyNoteSession(
    val pane: WorkspacePane,
    val pageId: String,
    val note: StickyNoteElement,
)

/**
 * Unified Phase 5 Editor Workspace hosting:
 * - Compact StarNote-inspired Document Tabs bar with strict Tab Virtualization
 * - Single-Pane OR Side-by-Side Split Screen (50/50 shared MemoryGovernor budget)
 * - Single shared MainToolbar, FloatingPenDock, WristGuardOverlay, and PerformanceOverlayHud
 * - Full Images & Slide Crop-Paste, Text Boxes, Collapsible Sticky Notes, and On-Demand PDF Search
 */
@Composable
fun WorkspaceScreen(
    container: AppContainer,
    workspaceState: TabWorkspaceState,
    window: Window?,
    unlockedDocIds: Set<String> = emptySet(),
    onDocumentUnlocked: (String) -> Unit = {},
    onUpdateWorkspace: (TabWorkspaceState) -> Unit,
    onBackToLibrary: () -> Unit,
) {
    val primaryDocId = workspaceState.primaryDocId ?: return
    val secondaryDocId = if (workspaceState.splitEnabled) workspaceState.secondaryDocId else null

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Enforce strict 50/50 split-screen memory budget on MemoryGovernor (and restore 100% on exit)
    LaunchedEffect(workspaceState.activePaneCount) {
        container.memoryGovernor.setActivePaneCount(workspaceState.activePaneCount)
    }
    DisposableEffect(Unit) {
        onDispose {
            container.memoryGovernor.setActivePaneCount(1)
        }
    }

    // Create independent ViewModels per slot+doc key so swapping left/right works cleanly
    // for BOTH different documents AND two independent views of the exact same document!
    val primaryViewModel: EditorViewModel = viewModel(
        key = "editor_${workspaceState.primarySlotId}_$primaryDocId",
        factory = EditorViewModel.Factory(
            documentId = primaryDocId,
            noteRepository = container.noteRepository,
            preferencesRepository = container.preferencesRepository,
            memoryGovernor = container.memoryGovernor,
            performanceMonitor = container.performanceMonitor,
            pdfController = container.pdfDocumentController,
            pdfImportManager = container.pdfImportManager,
            pdfExportManager = container.pdfExportManager,
            imageAssetStore = container.imageAssetStore,
            imageBitmapCache = container.imageBitmapCache,
            pdfSearchEngine = container.pdfSearchEngine,
            pdfTextLayoutExtractor = container.pdfTextLayoutExtractor,
        ),
    )

    val secondaryViewModel: EditorViewModel? = if (secondaryDocId != null) {
        viewModel(
            key = "editor_${workspaceState.secondarySlotId}_$secondaryDocId",
            factory = EditorViewModel.Factory(
                documentId = secondaryDocId,
                noteRepository = container.noteRepository,
                preferencesRepository = container.preferencesRepository,
                memoryGovernor = container.memoryGovernor,
                performanceMonitor = container.performanceMonitor,
                pdfController = container.pdfDocumentController,
                pdfImportManager = container.pdfImportManager,
                pdfExportManager = container.pdfExportManager,
                imageAssetStore = container.imageAssetStore,
                imageBitmapCache = container.imageBitmapCache,
                pdfSearchEngine = container.pdfSearchEngine,
                pdfTextLayoutExtractor = container.pdfTextLayoutExtractor,
            ),
        )
    } else {
        null
    }

    val primaryUiState by primaryViewModel.uiState.collectAsStateWithLifecycle()
    val secondaryUiState = secondaryViewModel?.uiState?.collectAsStateWithLifecycle()?.value
    val perfSnapshot by container.performanceMonitor.snapshot.collectAsStateWithLifecycle()
    val allDocuments by container.noteRepository.observeDocuments().collectAsStateWithLifecycle(initialValue = emptyList())

    val activePane = if (secondaryViewModel != null) workspaceState.activePane else WorkspacePane.PRIMARY
    val activeViewModel = if (activePane == WorkspacePane.SECONDARY && secondaryViewModel != null) {
        secondaryViewModel
    } else {
        primaryViewModel
    }
    val inactiveViewModel = if (activePane == WorkspacePane.SECONDARY) primaryViewModel else secondaryViewModel
    val activeUiState = if (activePane == WorkspacePane.SECONDARY && secondaryUiState != null) {
        secondaryUiState
    } else {
        primaryUiState
    }

    // Keep tool state synchronized across both Split Screen panes (single shared toolbar & pen dock)
    LaunchedEffect(activeUiState.toolState, inactiveViewModel) {
        inactiveViewModel?.syncSharedToolState(activeUiState.toolState)
    }

    var primaryCanvasRef by remember { mutableStateOf<NoteCanvasView?>(null) }
    var secondaryCanvasRef by remember { mutableStateOf<NoteCanvasView?>(null) }
    val activeCanvasRef = if (activePane == WorkspacePane.SECONDARY && secondaryViewModel != null) {
        secondaryCanvasRef
    } else {
        primaryCanvasRef
    }

    fun canvasRefFor(pane: WorkspacePane): NoteCanvasView? =
        if (pane == WorkspacePane.SECONDARY && secondaryViewModel != null) secondaryCanvasRef else primaryCanvasRef

    fun viewModelFor(pane: WorkspacePane): EditorViewModel =
        if (pane == WorkspacePane.SECONDARY && secondaryViewModel != null) secondaryViewModel else primaryViewModel

    // Keep open tab titles/modes synced with live loaded documents
    LaunchedEffect(primaryUiState.document?.id, primaryUiState.document?.title) {
        val doc = primaryUiState.document ?: return@LaunchedEffect
        val existing = workspaceState.tabs.firstOrNull { it.documentId == doc.id }
        if (existing != null && existing.title != doc.title) {
            onUpdateWorkspace(TabWorkspaceController.updateTabTitle(workspaceState, doc.id, doc.title))
        }
    }
    LaunchedEffect(secondaryUiState?.document?.id, secondaryUiState?.document?.title) {
        val doc = secondaryUiState?.document ?: return@LaunchedEffect
        val existing = workspaceState.tabs.firstOrNull { it.documentId == doc.id }
        if (existing != null && existing.title != doc.title) {
            onUpdateWorkspace(TabWorkspaceController.updateTabTitle(workspaceState, doc.id, doc.title))
        }
    }

    // UI overlay & modal states
    var tabBarExpandedManually by remember { mutableStateOf(false) }
    var documentPickerPurpose by remember { mutableStateOf<DocumentPickerPurpose?>(null) }
    var activeCropSession by remember { mutableStateOf<CropSession?>(null) }
    var activeTextSession by remember { mutableStateOf<TextEditSession?>(null) }
    var activeStickySession by remember { mutableStateOf<StickyNoteSession?>(null) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }

    // Camera temp file holder
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    // External PDF import state inside AddPageDialog
    var externalAddPdfUri by remember { mutableStateOf<Uri?>(null) }
    var externalAddPdfName by remember { mutableStateOf<String?>(null) }
    var externalAddPdfCount by remember { mutableIntStateOf(0) }

    // Pending SAF Save target for exported file
    var pendingSaveExport by remember { mutableStateOf<ExportResult?>(null) }

    // System clipboard text monitoring
    var systemClipboardText by remember { mutableStateOf<String?>(null) }
    val refreshSystemClipboard = remember(context) {
        { systemClipboardText = readSystemClipboardText(context) }
    }

    // Media & Document Launchers
    val galleryImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            val targetVm = activeViewModel
            val targetCanvas = activeCanvasRef
            targetVm.importImageFromUri(context, uri) { asset ->
                targetVm.selectTool(ToolType.LASSO)
                val inserted = targetCanvas?.insertImageAsset(asset.assetId, asset.widthPx, asset.heightPx) == true
                if (inserted) {
                    targetVm.setStatusMessage("Image inserted")
                }
            }
        }
    }

    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val photoFile = pendingCameraFile
        pendingCameraFile = null
        if (success && photoFile != null && photoFile.exists()) {
            val targetVm = activeViewModel
            val targetCanvas = activeCanvasRef
            val fileUri = Uri.fromFile(photoFile)
            targetVm.importImageFromUri(context, fileUri) { asset ->
                runCatching { photoFile.delete() }
                targetVm.selectTool(ToolType.LASSO)
                val inserted = targetCanvas?.insertImageAsset(asset.assetId, asset.widthPx, asset.heightPx) == true
                if (inserted) {
                    targetVm.setStatusMessage("Photo inserted")
                }
            }
        } else {
            runCatching { photoFile?.delete() }
        }
    }

    val relinkPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            activeViewModel.relinkPdf(uri, PdfImportMode.INTERNAL_COPY)
        }
    }

    val pickExternalPdfForInsertLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            externalAddPdfUri = uri
            externalAddPdfName = activeViewModel.pdfImportManager
                .inspectIncomingUri(uri, fromExternalIntent = false).displayName
            scope.launch {
                externalAddPdfCount = activeViewModel.pdfImportManager.inspectPageCount(uri)
            }
        }
    }

    val savePdfExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) {
            activeViewModel.saveExportedFileToUri(src.file, destUri)
        }
    }

    val savePngExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) {
            activeViewModel.saveExportedFileToUri(src.file, destUri)
        }
    }

    val saveJpgExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) {
            activeViewModel.saveExportedFileToUri(src.file, destUri)
        }
    }

    // Lifecycle flush + system clipboard monitoring
    DisposableEffect(lifecycleOwner, context) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipListener = ClipboardManager.OnPrimaryClipChangedListener { refreshSystemClipboard() }
        clipboard?.addPrimaryClipChangedListener(clipListener)
        refreshSystemClipboard()

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    primaryViewModel.flushAllSnapshotsNow()
                    secondaryViewModel?.flushAllSnapshotsNow()
                }
                Lifecycle.Event.ON_RESUME -> refreshSystemClipboard()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            clipboard?.removePrimaryClipChangedListener(clipListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
            primaryViewModel.flushAllSnapshotsNow()
            secondaryViewModel?.flushAllSnapshotsNow()
        }
    }

    LaunchedEffect(activeUiState.toolState.toolType, activeUiState.activePopover) {
        if (
            activeUiState.toolState.toolType == ToolType.LASSO ||
            activeUiState.toolState.toolType == ToolType.TEXT ||
            activeUiState.activePopover == ActivePopover.TOOL_OPTIONS
        ) {
            refreshSystemClipboard()
        }
    }

    // Bind PerformanceMonitor to Activity Window only when HUD is enabled
    LaunchedEffect(activeUiState.settings.showPerformanceOverlay, window) {
        container.performanceMonitor.setEnabled(activeUiState.settings.showPerformanceOverlay, window)
    }
    DisposableEffect(Unit) {
        onDispose {
            container.performanceMonitor.setEnabled(false, null)
        }
    }

    // Auto-dismiss transient status banner on active ViewModel
    LaunchedEffect(activeUiState.statusMessage, activeUiState.lastSoftDeletedPageIds) {
        if (activeUiState.statusMessage != null) {
            delay(if (activeUiState.hasUndoableDeletedPages) 4_500L else 2_500L)
            activeViewModel.setStatusMessage(null)
        }
    }

    val hideSystemNavBars = activeUiState.settings.wristGuardEnabled || activeUiState.settings.editorImmersiveMode
    val clipboardHasContent by NoteLabClipboard.hasContent.collectAsStateWithLifecycle()

    val pasteSystemTextForPane: (WorkspacePane) -> Unit = { pane ->
        val vm = viewModelFor(pane)
        val canvas = canvasRefFor(pane)
        val latest = readSystemClipboardText(context) ?: systemClipboardText
        systemClipboardText = latest
        if (!latest.isNullOrBlank()) {
            vm.selectTool(ToolType.LASSO)
            val pasted = canvas?.pasteExternalText(
                rawText = latest,
                colorArgb = vm.uiState.value.toolState.penConfig.colorArgb,
            ) == true
            if (pasted) {
                vm.setStatusMessage("Pasted text onto canvas")
            }
        } else {
            vm.setStatusMessage("System clipboard has no text to paste")
        }
    }

    val launchCameraCapture: () -> Unit = {
        runCatching {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val photoFile = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            pendingCameraFile = photoFile
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile,
            )
            cameraCaptureLauncher.launch(uri)
        }.onFailure { err ->
            activeViewModel.setStatusMessage(err.message ?: "Unable to launch camera")
        }
    }

    val insertStickyNoteOnActivePane: () -> Unit = {
        val pane = activePane
        val created = activeCanvasRef?.insertStickyNoteAtCenter()
        if (created != null) {
            activeStickySession = StickyNoteSession(pane = pane, pageId = created.first, note = created.second)
        }
    }

    val isPdfDoc = activeUiState.document?.mode == DocumentMode.PDF
    val isMultiPageDoc = activeUiState.document?.mode != DocumentMode.INFINITE_CANVAS
    val toolbarEdge = activeUiState.settings.toolbarEdge
    var isFullscreenFocus by remember { mutableStateOf(false) }
    var timerState by remember { mutableStateOf(StudyTimerState()) }
    var showTimerSetupDialog by remember { mutableStateOf(false) }
    var showCustomizeToolbarDialog by remember { mutableStateOf(false) }
    var showPinSetupForLock by remember { mutableStateOf(false) }
    var pendingWorkspaceAuth by remember { mutableStateOf<PendingWorkspaceAuth?>(null) }

    val lockedDocIds = remember(allDocuments) {
        allDocuments.filter { it.isLocked }.map { it.id }.toSet()
    }
    val docsById = remember(allDocuments) { allDocuments.associateBy { it.id } }
    val fragmentActivity = remember(context) {
        com.bodybth.notelab.core.security.BiometricUnlockHelper.findFragmentActivity(context)
    }
    val biometricReady = remember(fragmentActivity, activeUiState.settings.biometricUnlockEnabled) {
        activeUiState.settings.biometricUnlockEnabled &&
            fragmentActivity != null &&
            com.bodybth.notelab.core.security.BiometricUnlockHelper.canUseBiometrics(fragmentActivity)
    }

    fun closeDocumentTab(docId: String) {
        primaryViewModel.flushAllSnapshotsNow()
        secondaryViewModel?.flushAllSnapshotsNow()
        val outcome = TabWorkspaceController.closeTab(workspaceState, docId)
        onUpdateWorkspace(outcome.state)
        if (outcome.state.primaryDocId == null) {
            onBackToLibrary()
        }
    }

    fun executeWorkspaceAction(action: PendingWorkspaceAuth) {
        val tab = OpenTab(documentId = action.docId, title = action.docTitle, mode = action.docMode)
        when (action.kind) {
            WorkspaceAuthKind.OPEN_NEW_TAB -> {
                primaryViewModel.flushAllSnapshotsNow()
                onUpdateWorkspace(TabWorkspaceController.openOrFocusTab(workspaceState, tab).state)
            }
            WorkspaceAuthKind.ENABLE_SPLIT -> {
                onUpdateWorkspace(TabWorkspaceController.enableSplit(workspaceState, tab))
            }
            WorkspaceAuthKind.SWITCH_TAB -> {
                if (workspaceState.splitEnabled && tab.documentId == workspaceState.secondaryDocId) {
                    onUpdateWorkspace(workspaceState.copy(activePane = WorkspacePane.SECONDARY))
                } else if (tab.documentId == workspaceState.primaryDocId) {
                    onUpdateWorkspace(workspaceState.copy(activePane = WorkspacePane.PRIMARY))
                } else {
                    primaryViewModel.flushAllSnapshotsNow()
                    onUpdateWorkspace(TabWorkspaceController.openOrFocusTab(workspaceState, tab).state)
                }
            }
            WorkspaceAuthKind.UNLOCK_PANE -> Unit // Marking unlocked immediately removes the Locked Pane Overlay
        }
    }

    fun requestWorkspaceAuth(
        docId: String,
        docTitle: String,
        docMode: DocumentMode,
        isLocked: Boolean,
        kind: WorkspaceAuthKind,
    ) {
        val action = PendingWorkspaceAuth(docId, docTitle, docMode, kind)
        val requiresAuth = container.sessionUnlockCache.requiresAuthenticationById(
            documentId = docId,
            isDocumentLocked = isLocked,
            pinHash = activeUiState.settings.pinHash,
        ) && (docId !in unlockedDocIds)

        if (!requiresAuth) {
            executeWorkspaceAction(action)
            return
        }
        if (biometricReady && fragmentActivity != null) {
            com.bodybth.notelab.core.security.BiometricUnlockHelper.authenticate(
                activity = fragmentActivity,
                title = context.getString(com.bodybth.notelab.R.string.lock_title_unlock),
                subtitle = context.getString(com.bodybth.notelab.R.string.lock_subtitle_unlock, docTitle),
                negativeButtonText = context.getString(com.bodybth.notelab.R.string.action_cancel),
                onSuccess = {
                    activeViewModel.onPinVerifiedWithUpgrade(null)
                    onDocumentUnlocked(docId)
                    executeWorkspaceAction(action)
                },
                onFallbackToPin = {
                    pendingWorkspaceAuth = action
                },
            )
        } else {
            pendingWorkspaceAuth = action
        }
    }

    // 1-second tick loop ONLY when Study Timer is actively running
    LaunchedEffect(timerState.isRunning) {
        while (timerState.isRunning) {
            delay(1_000L)
            timerState = timerState.tickOneSecond()
        }
    }

    val showTabBar = !isFullscreenFocus && (workspaceState.tabs.size > 1 || workspaceState.splitEnabled || tabBarExpandedManually)

    val tabBarContent: @Composable () -> Unit = {
        if (showTabBar) {
            EditorTabBar(
                tabs = workspaceState.tabs,
                primaryDocId = workspaceState.primaryDocId,
                secondaryDocId = workspaceState.secondaryDocId,
                splitEnabled = workspaceState.splitEnabled,
                applyStatusBarPadding = true,
                lockedDocIds = lockedDocIds,
                onSelectTab = { tab ->
                    val isLocked = docsById[tab.documentId]?.isLocked == true || (tab.documentId in lockedDocIds)
                    requestWorkspaceAuth(
                        docId = tab.documentId,
                        docTitle = tab.title,
                        docMode = tab.mode,
                        isLocked = isLocked,
                        kind = WorkspaceAuthKind.SWITCH_TAB,
                    )
                },
                onCloseTab = ::closeDocumentTab,
                onOpenNewTabPicker = { documentPickerPurpose = DocumentPickerPurpose.OPEN_NEW_TAB },
                onCollapseBar = { tabBarExpandedManually = false },
            )
        }
    }

    val toolbarContent: @Composable () -> Unit = {
        if (!isFullscreenFocus) MainToolbar(
            title = activeUiState.document?.title ?: "Untitled Canvas",
            isMultiPageDocument = isMultiPageDoc,
            isPdfDocument = isPdfDoc,
            isCurrentPagePdfBacked = activeUiState.currentPage?.isPdfPage == true,
            currentPageNumber = (activeUiState.currentPageIndex + 1).coerceIn(1, activeUiState.pages.size.coerceAtLeast(1)),
            totalPageCount = activeUiState.pages.size.coerceAtLeast(1),
            deletedPagesCount = activeUiState.deletedPages.size,
            isCurrentPageBookmarked = activeUiState.currentPage?.isBookmarked == true,
            browsingMode = activeUiState.document?.browsingMode ?: BrowsingMode.VERTICAL_CONTINUOUS,
            smartDarkMode = activeUiState.document?.smartDarkMode == true,
            toolState = activeUiState.toolState,
            canUndo = activeUiState.canUndo,
            canRedo = activeUiState.canRedo,
            wristGuardEnabled = activeUiState.settings.wristGuardEnabled,
            floatingDockVisible = activeUiState.settings.showFloatingPenDock,
            layersPanelOpen = activeUiState.layersPanelOpen,
            searchOpen = activeUiState.searchOpen,
            openTabCount = workspaceState.tabs.size,
            splitScreenEnabled = workspaceState.splitEnabled,
            applyStatusBarPadding = !(showTabBar && toolbarEdge == DockEdge.TOP),
            hasSystemClipboardText = !systemClipboardText.isNullOrBlank(),
            dockEdge = toolbarEdge,
            onBack = {
                primaryViewModel.flushAllSnapshotsNow()
                secondaryViewModel?.flushAllSnapshotsNow()
                onBackToLibrary()
            },
            onTitleClick = {
                renameDraft = activeUiState.document?.title ?: ""
                showRenameDialog = true
            },
            onUndo = { activeCanvasRef?.undo() },
            onRedo = { activeCanvasRef?.redo() },
            onToolTap = activeViewModel::onToolTapped,
            onInsertImageFromGallery = { galleryImageLauncher.launch("image/*") },
            onInsertImageFromCamera = launchCameraCapture,
            onStartSlideCrop = {
                activeViewModel.dismissPopovers()
                activeCropSession = CropSession(pane = activePane, isRecroppingExistingImage = false)
            },
            onInsertStickyNote = insertStickyNoteOnActivePane,
            onTogglePdfSearch = activeViewModel::togglePdfSearch,
            onToggleTabBar = {
                if (showTabBar && workspaceState.tabs.size <= 1 && !workspaceState.splitEnabled) {
                    documentPickerPurpose = DocumentPickerPurpose.OPEN_NEW_TAB
                } else {
                    tabBarExpandedManually = !tabBarExpandedManually
                }
            },
            onToggleSplitScreen = {
                if (workspaceState.splitEnabled) {
                    secondaryViewModel?.flushAllSnapshotsNow()
                    onUpdateWorkspace(TabWorkspaceController.closeSplit(workspaceState).state)
                } else {
                    documentPickerPurpose = DocumentPickerPurpose.PICK_FOR_SPLIT
                }
            },
            onToggleLayersPanel = {
                activeCanvasRef?.getCurrentPageLayers()?.let { (layers, activeId) ->
                    activeViewModel.onLayersChanged(layers, activeId)
                }
                activeViewModel.toggleLayersPanel()
            },
            onToggleZoomLock = activeViewModel::toggleZoomLock,
            onToggleWristGuard = activeViewModel::toggleWristGuard,
            onToggleFloatingDock = activeViewModel::toggleFloatingPenDock,
            onPasteSystemText = { pasteSystemTextForPane(activePane) },
            onOpenSettings = { activeViewModel.openPopover(ActivePopover.SETTINGS) },
            onOpenJumpToPage = { activeViewModel.openPopover(ActivePopover.JUMP_TO_PAGE) },
            onOpenOverview = { activeViewModel.openPopover(ActivePopover.DOCUMENT_OVERVIEW) },
            onOpenPageMargins = { activeViewModel.openPopover(ActivePopover.PAGE_MARGINS) },
            onOpenAddPage = {
                externalAddPdfUri = null
                externalAddPdfName = null
                externalAddPdfCount = 0
                activeViewModel.openPopover(ActivePopover.ADD_PAGE)
            },
            onOpenChangeTemplate = { activeViewModel.openPopover(ActivePopover.CHANGE_TEMPLATE) },
            onOpenChangeDefaultTemplate = { activeViewModel.openPopover(ActivePopover.CHANGE_DEFAULT_TEMPLATE) },
            onOpenDeletedPages = { activeViewModel.openPopover(ActivePopover.DELETED_PAGES) },
            onToggleBookmark = {
                activeUiState.currentPage?.let { activeViewModel.toggleBookmark(it.id) }
            },
            onSelectBrowsingMode = activeViewModel::setBrowsingMode,
            onToggleSmartDarkMode = activeViewModel::toggleSmartDarkMode,
            onOpenExport = { activeViewModel.openPopover(ActivePopover.EXPORT) },
            visibleShortcuts = activeUiState.settings.visibleToolbarShortcuts,
            isDocumentLocked = activeUiState.document?.isLocked == true,
            isTimerVisible = timerState.isVisible,
            isFullscreenFocus = isFullscreenFocus,
            onToggleTimer = {
                if (timerState.isVisible) {
                    timerState = timerState.copy(isVisible = false, isRunning = false)
                } else {
                    showTimerSetupDialog = true
                }
            },
            onToggleFullscreenFocus = { isFullscreenFocus = !isFullscreenFocus },
            onOpenCustomizeToolbar = { showCustomizeToolbarDialog = true },
            onToggleDocumentLock = {
                val currentlyLocked = activeUiState.document?.isLocked == true
                if (currentlyLocked) {
                    activeViewModel.setCurrentDocumentLocked(false)
                } else if (activeUiState.settings.pinHash.isNullOrBlank()) {
                    showPinSetupForLock = true
                } else {
                    activeUiState.document?.id?.let { onDocumentUnlocked(it) }
                    activeViewModel.setCurrentDocumentLocked(true)
                }
            },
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
            val dividerWidthDp = 32.dp
            val dividerWidthPx = with(density) { dividerWidthDp.toPx() }

            val statusTopPx = if (toolbarEdge == DockEdge.TOP || showTabBar) {
                0f
            } else {
                WindowInsets.statusBars.getTop(density).toFloat()
            }
            val navBottomPx = if (hideSystemNavBars || toolbarEdge == DockEdge.BOTTOM) {
                0f
            } else {
                WindowInsets.navigationBars.getBottom(density).toFloat()
            }

            var liveWristGuardRect by remember { mutableStateOf<ScreenRect?>(null) }

            // Compute pane-local Wrist Guard rects so palm rejection works across BOTH split panes
            val leftPaneWidthPx = if (secondaryViewModel != null) {
                ((containerWidthPx - dividerWidthPx) * workspaceState.splitRatio).coerceAtLeast(1f)
            } else {
                containerWidthPx
            }
            val rightPaneStartPx = leftPaneWidthPx + dividerWidthPx
            val rightPaneWidthPx = (containerWidthPx - rightPaneStartPx).coerceAtLeast(1f)

            val primaryGuardRect = if (activeUiState.settings.wristGuardEnabled) {
                intersectAndTranslateRect(liveWristGuardRect, 0f, leftPaneWidthPx)
            } else {
                null
            }
            val secondaryGuardRect = if (activeUiState.settings.wristGuardEnabled && secondaryViewModel != null) {
                intersectAndTranslateRect(liveWristGuardRect, rightPaneStartPx, containerWidthPx)
            } else {
                null
            }

            val isPrimaryPaneLocked = (primaryUiState.document?.isLocked == true || primaryDocId in lockedDocIds) &&
                !primaryUiState.settings.pinHash.isNullOrBlank() &&
                (primaryDocId !in unlockedDocIds)
            val isSecondaryPaneLocked = secondaryDocId != null &&
                (secondaryUiState?.document?.isLocked == true || secondaryDocId in lockedDocIds) &&
                !activeUiState.settings.pinHash.isNullOrBlank() &&
                (secondaryDocId !in unlockedDocIds)

            // Primary + optional Split Secondary panes
            if (secondaryViewModel == null || secondaryUiState == null) {
                key("pane_primary_${workspaceState.primarySlotId}_$primaryDocId") {
                    EditorPaneHost(
                        pane = WorkspacePane.PRIMARY,
                        documentId = primaryDocId,
                        viewModel = primaryViewModel,
                        uiState = primaryUiState,
                        isSplitScreen = false,
                        isFocused = true,
                        isPaneLocked = isPrimaryPaneLocked,
                        onRequestUnlockPane = {
                            val doc = primaryUiState.document ?: docsById[primaryDocId]
                            requestWorkspaceAuth(
                                docId = primaryDocId,
                                docTitle = doc?.title ?: "Document",
                                docMode = doc?.mode ?: DocumentMode.INFINITE_CANVAS,
                                isLocked = true,
                                kind = WorkspaceAuthKind.UNLOCK_PANE,
                            )
                        },
                        onCloseLockedPane = { closeDocumentTab(primaryDocId) },
                        wristGuardRect = primaryGuardRect,
                        safeBottomInsetPx = navBottomPx,
                        clipboardHasContent = clipboardHasContent,
                        hasSystemClipboardText = !systemClipboardText.isNullOrBlank(),
                        cropSession = activeCropSession?.takeIf { it.pane == WorkspacePane.PRIMARY },
                        onCanvasRefAttached = { primaryCanvasRef = it },
                        onCanvasRefDetached = { detached ->
                            if (primaryCanvasRef === detached) primaryCanvasRef = null
                        },
                        onPaneFocused = {},
                        onRelinkPdf = { relinkPdfLauncher.launch(arrayOf("application/pdf")) },
                        onOpenTextEditor = { pageId, textEl ->
                            activeTextSession = TextEditSession(WorkspacePane.PRIMARY, pageId, textEl)
                        },
                        onOpenStickyNote = { pageId, note ->
                            activeStickySession = StickyNoteSession(WorkspacePane.PRIMARY, pageId, note)
                        },
                        onStartRecropSelectedImage = { bounds ->
                            activeCropSession = CropSession(
                                pane = WorkspacePane.PRIMARY,
                                isRecroppingExistingImage = true,
                                initialRect = bounds,
                            )
                        },
                        onCancelCrop = { activeCropSession = null },
                        onFallbackToRegionSelect = {
                            primaryViewModel.setPdfSelectSubMode(PdfSelectSubMode.SELECT_REGION)
                            primaryViewModel.setStatusMessage(
                                context.getString(com.bodybth.notelab.R.string.pdf_sel_no_text_fallback),
                            )
                            activeCropSession = CropSession(pane = WorkspacePane.PRIMARY, isRecroppingExistingImage = false)
                        },
                        onPasteSystemText = { pasteSystemTextForPane(WorkspacePane.PRIMARY) },
                        onToggleFullscreenFocus = { isFullscreenFocus = !isFullscreenFocus },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                val latestWorkspace by rememberUpdatedState(workspaceState)
                val latestTotalW by rememberUpdatedState(containerWidthPx.coerceAtLeast(1f))

                // Keep physical left/right Split Screen pane geometry LTR so Wrist Guard rects &
                // divider drag deltas match screen pixels 1:1 in Arabic RTL mode.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        key("pane_left_${workspaceState.primarySlotId}_${primaryDocId}_${workspaceState.swapGeneration}") {
                            EditorPaneHost(
                                pane = WorkspacePane.PRIMARY,
                                documentId = primaryDocId,
                                viewModel = primaryViewModel,
                                uiState = primaryUiState,
                                isSplitScreen = true,
                                isFocused = activePane == WorkspacePane.PRIMARY,
                                isPaneLocked = isPrimaryPaneLocked,
                                onRequestUnlockPane = {
                                    val doc = primaryUiState.document ?: docsById[primaryDocId]
                                    requestWorkspaceAuth(
                                        docId = primaryDocId,
                                        docTitle = doc?.title ?: "Document",
                                        docMode = doc?.mode ?: DocumentMode.INFINITE_CANVAS,
                                        isLocked = true,
                                        kind = WorkspaceAuthKind.UNLOCK_PANE,
                                    )
                                },
                                onCloseLockedPane = { closeDocumentTab(primaryDocId) },
                                wristGuardRect = primaryGuardRect,
                                safeBottomInsetPx = navBottomPx,
                                clipboardHasContent = clipboardHasContent,
                                hasSystemClipboardText = !systemClipboardText.isNullOrBlank(),
                                cropSession = activeCropSession?.takeIf { it.pane == WorkspacePane.PRIMARY },
                                onCanvasRefAttached = { primaryCanvasRef = it },
                                onCanvasRefDetached = { detached ->
                                    if (primaryCanvasRef === detached) primaryCanvasRef = null
                                },
                                onPaneFocused = {
                                    if (latestWorkspace.activePane != WorkspacePane.PRIMARY) {
                                        onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.PRIMARY))
                                    }
                                },
                                onRelinkPdf = {
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.PRIMARY))
                                    relinkPdfLauncher.launch(arrayOf("application/pdf"))
                                },
                                onOpenTextEditor = { pageId, textEl ->
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.PRIMARY))
                                    activeTextSession = TextEditSession(WorkspacePane.PRIMARY, pageId, textEl)
                                },
                                onOpenStickyNote = { pageId, note ->
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.PRIMARY))
                                    activeStickySession = StickyNoteSession(WorkspacePane.PRIMARY, pageId, note)
                                },
                                onStartRecropSelectedImage = { bounds ->
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.PRIMARY))
                                    activeCropSession = CropSession(
                                        pane = WorkspacePane.PRIMARY,
                                        isRecroppingExistingImage = true,
                                        initialRect = bounds,
                                    )
                                },
                                onCancelCrop = { activeCropSession = null },
                                onFallbackToRegionSelect = {
                                    primaryViewModel.setPdfSelectSubMode(PdfSelectSubMode.SELECT_REGION)
                                    primaryViewModel.setStatusMessage(
                                        context.getString(com.bodybth.notelab.R.string.pdf_sel_no_text_fallback),
                                    )
                                    activeCropSession = CropSession(pane = WorkspacePane.PRIMARY, isRecroppingExistingImage = false)
                                },
                                onPasteSystemText = { pasteSystemTextForPane(WorkspacePane.PRIMARY) },
                                onToggleFullscreenFocus = { isFullscreenFocus = !isFullscreenFocus },
                                modifier = Modifier
                                    .weight(workspaceState.splitRatio)
                                    .fillMaxHeight(),
                            )
                        }

                        // Draggable Split Screen Divider (30%..70%, double-tap resets 50/50)
                        SplitScreenDivider(
                            onDragDeltaPx = { deltaPx ->
                                val nextRatio = latestWorkspace.splitRatio + (deltaPx / latestTotalW)
                                onUpdateWorkspace(TabWorkspaceController.updateSplitRatio(latestWorkspace, nextRatio))
                            },
                            onResetRatio = {
                                onUpdateWorkspace(TabWorkspaceController.updateSplitRatio(latestWorkspace, 0.5f))
                            },
                            onSwapPanes = {
                                primaryViewModel.flushAllSnapshotsNow()
                                secondaryViewModel.flushAllSnapshotsNow()
                                onUpdateWorkspace(TabWorkspaceController.swapPanes(latestWorkspace))
                            },
                            onPickSecondaryDoc = {
                                documentPickerPurpose = DocumentPickerPurpose.PICK_FOR_SPLIT
                            },
                            onCloseSplit = {
                                secondaryViewModel.flushAllSnapshotsNow()
                                onUpdateWorkspace(TabWorkspaceController.closeSplit(latestWorkspace).state)
                            },
                            modifier = Modifier
                                .width(dividerWidthDp)
                                .fillMaxHeight()
                                .zIndex(8f),
                        )

                        key("pane_right_${workspaceState.secondarySlotId}_${secondaryDocId}_${workspaceState.swapGeneration}") {
                            EditorPaneHost(
                                pane = WorkspacePane.SECONDARY,
                                documentId = secondaryDocId!!,
                                viewModel = secondaryViewModel,
                                uiState = secondaryUiState,
                                isSplitScreen = true,
                                isFocused = activePane == WorkspacePane.SECONDARY,
                                isPaneLocked = isSecondaryPaneLocked,
                                onRequestUnlockPane = {
                                    val doc = secondaryUiState.document ?: docsById[secondaryDocId]
                                    requestWorkspaceAuth(
                                        docId = secondaryDocId,
                                        docTitle = doc?.title ?: "Document",
                                        docMode = doc?.mode ?: DocumentMode.INFINITE_CANVAS,
                                        isLocked = true,
                                        kind = WorkspaceAuthKind.UNLOCK_PANE,
                                    )
                                },
                                onCloseLockedPane = {
                                    secondaryViewModel.flushAllSnapshotsNow()
                                    onUpdateWorkspace(TabWorkspaceController.closeSplit(latestWorkspace).state)
                                },
                                wristGuardRect = secondaryGuardRect,
                                safeBottomInsetPx = navBottomPx,
                                clipboardHasContent = clipboardHasContent,
                                hasSystemClipboardText = !systemClipboardText.isNullOrBlank(),
                                cropSession = activeCropSession?.takeIf { it.pane == WorkspacePane.SECONDARY },
                                onCanvasRefAttached = { secondaryCanvasRef = it },
                                onCanvasRefDetached = { detached ->
                                    if (secondaryCanvasRef === detached) secondaryCanvasRef = null
                                },
                                onPaneFocused = {
                                    if (latestWorkspace.activePane != WorkspacePane.SECONDARY) {
                                        onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.SECONDARY))
                                    }
                                },
                                onRelinkPdf = {
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.SECONDARY))
                                    relinkPdfLauncher.launch(arrayOf("application/pdf"))
                                },
                                onOpenTextEditor = { pageId, textEl ->
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.SECONDARY))
                                    activeTextSession = TextEditSession(WorkspacePane.SECONDARY, pageId, textEl)
                                },
                                onOpenStickyNote = { pageId, note ->
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.SECONDARY))
                                    activeStickySession = StickyNoteSession(WorkspacePane.SECONDARY, pageId, note)
                                },
                                onStartRecropSelectedImage = { bounds ->
                                    onUpdateWorkspace(latestWorkspace.copy(activePane = WorkspacePane.SECONDARY))
                                    activeCropSession = CropSession(
                                        pane = WorkspacePane.SECONDARY,
                                        isRecroppingExistingImage = true,
                                        initialRect = bounds,
                                    )
                                },
                                onCancelCrop = { activeCropSession = null },
                                onFallbackToRegionSelect = {
                                    secondaryViewModel.setPdfSelectSubMode(PdfSelectSubMode.SELECT_REGION)
                                    secondaryViewModel.setStatusMessage(
                                        context.getString(com.bodybth.notelab.R.string.pdf_sel_no_text_fallback),
                                    )
                                    activeCropSession = CropSession(pane = WorkspacePane.SECONDARY, isRecroppingExistingImage = false)
                                },
                                onPasteSystemText = { pasteSystemTextForPane(WorkspacePane.SECONDARY) },
                                onToggleFullscreenFocus = { isFullscreenFocus = !isFullscreenFocus },
                                modifier = Modifier
                                    .weight(1f - workspaceState.splitRatio)
                                    .fillMaxHeight(),
                            )
                        }
                    }
                }
            }

            // Physical-screen-coordinate overlays (Wrist Guard & Floating Pen Dock) stay in LTR
            // coordinate space so Arabic RTL never mirrors raw screen-pixel dragging or palm rect math.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Shared Capacitive Wrist Guard Shield
                    if (activeUiState.settings.wristGuardEnabled) {
                        WristGuardOverlay(
                            edge = activeUiState.settings.wristGuardEdge,
                            sizeDp = activeUiState.settings.wristGuardSizeDp,
                            opacity = activeUiState.settings.wristGuardOpacity,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            onBoundsChanged = { rect -> liveWristGuardRect = rect },
                            onSizeCommitted = activeViewModel::updateWristGuardSizeDp,
                        )
                    }

                    // Shared Smooth 1:1 Draggable Floating Pen Dock
                    if (activeUiState.settings.showFloatingPenDock) {
                        FloatingPenDock(
                            presets = activeUiState.presets,
                            activePresetId = activeUiState.toolState.activePresetId,
                            persistedOrientation = activeUiState.settings.floatingDockOrientation,
                            initialNormX = activeUiState.settings.floatingDockNormX,
                            initialNormY = activeUiState.settings.floatingDockNormY,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            safeInsetTopPx = statusTopPx,
                            safeInsetBottomPx = navBottomPx,
                            safeInsetLeftPx = 0f,
                            safeInsetRightPx = 0f,
                            onSelectPreset = activeViewModel::selectPreset,
                            onEditPreset = activeViewModel::startEditPreset,
                            onAddPreset = activeViewModel::startCreatePreset,
                            onDockStateCommitted = activeViewModel::commitFloatingDockState,
                        )
                    }
                }
            }

            // Shared StarNote-Style Floating Layers Panel (targets focused pane)
            if (activeUiState.layersPanelOpen) {
                LayersPanel(
                    layers = activeUiState.activePageLayers,
                    activeLayerId = activeUiState.activeLayerId,
                    refreshTick = activeUiState.layersRefreshTick,
                    renderThumbnails = {
                        activeCanvasRef?.renderCurrentPageLayerThumbnails(sizePx = 96) ?: emptyMap()
                    },
                    onSelectLayer = { id -> activeCanvasRef?.selectActiveLayer(id) },
                    onAddLayer = { activeCanvasRef?.addLayer() },
                    onRenameLayer = { id, name -> activeCanvasRef?.renameLayer(id, name) },
                    onToggleVisibility = { id -> activeCanvasRef?.toggleLayerVisibility(id) },
                    onToggleLock = { id -> activeCanvasRef?.toggleLayerLock(id) },
                    onSetOpacity = { id, op -> activeCanvasRef?.setLayerOpacity(id, op) },
                    onMoveLayer = { id, delta -> activeCanvasRef?.moveLayer(id, delta) },
                    onClearLayer = { id -> activeCanvasRef?.clearLayer(id) },
                    onMergeDown = { id -> activeCanvasRef?.mergeLayerDown(id) },
                    onDeleteLayer = { id -> activeCanvasRef?.deleteLayer(id) },
                    onDismiss = activeViewModel::closeLayersPanel,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 12.dp)
                        .zIndex(11f),
                )
            }

            // Shared Tool Options Popover
            if (activeUiState.activePopover == ActivePopover.TOOL_OPTIONS) {
                ToolOptionsPopover(
                    toolState = activeUiState.toolState,
                    recentColors = activeUiState.settings.recentColors,
                    autoShapeSnapEnabled = activeUiState.settings.autoShapeSnapEnabled,
                    clipboardHasContent = clipboardHasContent,
                    clipboardItemCount = NoteLabClipboard.itemCount,
                    hasSystemClipboardText = !systemClipboardText.isNullOrBlank(),
                    onUpdateBrush = activeViewModel::updateActiveBrush,
                    onSelectQuickColor = activeViewModel::applyColorToActiveTool,
                    onOpenColorPalette = { activeViewModel.openPopover(ActivePopover.COLOR_PALETTE) },
                    onToggleAutoShapeSnap = activeViewModel::setAutoShapeSnapEnabled,
                    onUpdateEraserRadius = activeViewModel::updateEraserRadius,
                    onSelectEraserMode = activeViewModel::setEraserMode,
                    onToggleEraserHighlighterOnly = activeViewModel::setEraserHighlighterOnly,
                    onSelectShapeType = activeViewModel::setShapeType,
                    onUpdateShapeWidth = activeViewModel::updateShapeWidth,
                    onUpdateShapeOpacity = activeViewModel::updateShapeOpacity,
                    onToggleShapeFill = activeViewModel::setShapeFillEnabled,
                    onSelectLaserMode = activeViewModel::setLaserMode,
                    onSelectLaserColor = activeViewModel::setLaserColor,
                    onLassoPaste = { activeCanvasRef?.lassoPaste() },
                    onPasteSystemText = { pasteSystemTextForPane(activePane) },
                    onAddStickyNote = insertStickyNoteOnActivePane,
                    onSetPdfSelectSubMode = { subMode ->
                        activeViewModel.setPdfSelectSubMode(subMode)
                        if (subMode == PdfSelectSubMode.SELECT_REGION) {
                            activeCanvasRef?.clearPdfTextSelection()
                            activeCropSession = CropSession(pane = activePane, isRecroppingExistingImage = false)
                        } else if (activeCropSession != null) {
                            activeCropSession = null
                        }
                    },
                    onClearPage = {
                        val res = activeCanvasRef?.clearCurrentPage()
                        if (res != null && res.removedIds.isNotEmpty()) {
                            // If both Split Screen panes show the same document, sync clear immediately
                            if (secondaryViewModel != null && primaryDocId == secondaryDocId) {
                                val otherCanvas = if (activePane == WorkspacePane.PRIMARY) {
                                    secondaryCanvasRef
                                } else {
                                    primaryCanvasRef
                                }
                                otherCanvas?.applyExternalPageClear(res.pageId, res.removedIds)
                            }
                            if (res.skippedLockedCount > 0) {
                                activeViewModel.setStatusMessage(
                                    "Cleared ${res.removedIds.size} items (${res.skippedLockedCount} on locked/hidden layers kept)",
                                )
                            } else {
                                activeViewModel.setStatusMessage("Cleared page (${res.removedIds.size} items)")
                            }
                        }
                    },
                    onDismiss = activeViewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(11f),
                )
            }

            // Phase 5.2: Compact 2-mode PDF Select pill toggle (Select Text | Select Region)
            if (
                activeUiState.toolState.toolType == ToolType.PDF_SELECT &&
                activeUiState.activePopover == ActivePopover.NONE &&
                activeCropSession == null
            ) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                        .zIndex(10f),
                    shape = RoundedCornerShape(20.dp),
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.FilterChip(
                            selected = activeUiState.toolState.pdfSelectSubMode == PdfSelectSubMode.SELECT_TEXT,
                            onClick = {
                                activeViewModel.setPdfSelectSubMode(PdfSelectSubMode.SELECT_TEXT)
                                activeCropSession = null
                            },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_pdf_select_text)) },
                        )
                        androidx.compose.material3.FilterChip(
                            selected = activeUiState.toolState.pdfSelectSubMode == PdfSelectSubMode.SELECT_REGION,
                            onClick = {
                                activeViewModel.setPdfSelectSubMode(PdfSelectSubMode.SELECT_REGION)
                                activeCanvasRef?.clearPdfTextSelection()
                                activeCropSession = CropSession(pane = activePane, isRecroppingExistingImage = false)
                            },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_pdf_select_region)) },
                        )
                    }
                }
            }

            // Phase 5.2: Floating PDF Text Selection Action Bar (Copy Text, Highlight, Underline, To Text Box)
            val pdfSelection = activeUiState.pdfTextSelection
            if (pdfSelection != null && pdfSelection.selectedText.isNotBlank() && activeCropSession == null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 28.dp, start = 12.dp, end = 12.dp)
                        .zIndex(12f),
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 8.dp,
                    shadowElevation = 10.dp,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.FilledTonalButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("PDF Text", pdfSelection.selectedText))
                                activeCanvasRef?.clearPdfTextSelection()
                                activeViewModel.setStatusMessage("Copied text")
                            },
                        ) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.pdf_sel_copy))
                        }
                        androidx.compose.material3.FilledTonalButton(
                            onClick = {
                                val hl = activeUiState.toolState.highlighterConfig
                                val ok = activeCanvasRef?.applyPdfTextHighlight(hl.colorArgb, hl.opacity) == true
                                if (ok) activeViewModel.setStatusMessage("Highlighted text")
                            },
                        ) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.pdf_sel_highlight))
                        }
                        androidx.compose.material3.FilledTonalButton(
                            onClick = {
                                val penColor = activeUiState.toolState.penConfig.colorArgb
                                val ok = activeCanvasRef?.applyPdfTextUnderline(penColor) == true
                                if (ok) activeViewModel.setStatusMessage("Underlined text")
                            },
                        ) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.pdf_sel_underline))
                        }
                        androidx.compose.material3.FilledTonalButton(
                            onClick = {
                                val penColor = activeUiState.toolState.penConfig.colorArgb
                                val ok = activeCanvasRef?.applyPdfTextToTextBox(penColor) == true
                                if (ok) activeViewModel.setStatusMessage("Created text box")
                            },
                        ) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.pdf_sel_textbox))
                        }
                        androidx.compose.material3.IconButton(
                            onClick = { activeCanvasRef?.clearPdfTextSelection() },
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_close),
                            )
                        }
                    }
                }
            }

            // Lasso Style Popover (targets focused pane)
            if (activeUiState.activePopover == ActivePopover.LASSO_STYLE && activeUiState.lassoSelectedCount > 0) {
                LassoStylePopover(
                    recentColors = activeUiState.settings.recentColors,
                    onApplyColor = { color ->
                        activeCanvasRef?.lassoUpdateStyle(newColorArgb = color)
                        activeViewModel.recordRecentColor(color)
                    },
                    onApplyWidthPx = { w ->
                        activeCanvasRef?.lassoUpdateStyle(newWidthWorld = w)
                    },
                    onDismiss = activeViewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(12f),
                )
            }

            // Rich Color Palette Popover
            if (activeUiState.activePopover == ActivePopover.COLOR_PALETTE) {
                ColorPalettePopover(
                    currentColorArgb = activeUiState.toolState.activeBrush.colorArgb,
                    currentOpacity = activeUiState.toolState.activeBrush.opacity,
                    recentColors = activeUiState.settings.recentColors,
                    favoriteColors = activeUiState.settings.favoriteColors,
                    onSelectColor = activeViewModel::applyColorToActiveTool,
                    onOpacityChange = activeViewModel::updateActiveToolOpacity,
                    onToggleFavorite = activeViewModel::toggleFavoriteColor,
                    onDismiss = activeViewModel::dismissPopovers,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .zIndex(12f),
                )
            }

            // Toggleable Performance Measurement HUD (shows Active Panes 1/2 + Image Cache MB)
            if (activeUiState.settings.showPerformanceOverlay) {
                PerformanceOverlayHud(
                    snapshot = perfSnapshot,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .zIndex(10f),
                )
            }

            // Phase 6: Draggable translucent Study Timer Pill
            if (timerState.isVisible) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Box(modifier = Modifier.fillMaxSize().zIndex(13f)) {
                        StudyTimerPill(
                            state = timerState,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            onTogglePlayPause = {
                                timerState = timerState.copy(
                                    isRunning = !timerState.isRunning,
                                    hasCompleted = false,
                                )
                            },
                            onReset = { timerState = timerState.reset() },
                            onConfigure = { showTimerSetupDialog = true },
                            onDismiss = { timerState = timerState.copy(isVisible = false, isRunning = false) },
                        )
                    }
                }
            }

            // Phase 6: Tiny translucent corner Exit Focus pill when in Fullscreen Focus Mode
            if (isFullscreenFocus) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 10.dp, end = 12.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { isFullscreenFocus = false }
                        .zIndex(14f),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                    tonalElevation = 4.dp,
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Exit Focus",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_exit_fullscreen),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }

    if (showTimerSetupDialog) {
        StudyTimerSetupDialog(
            initialState = timerState,
            onStartTimer = { started ->
                timerState = started
                showTimerSetupDialog = false
            },
            onDismiss = { showTimerSetupDialog = false },
        )
    }

    if (showCustomizeToolbarDialog) {
        CustomizeToolbarDialog(
            visibleShortcuts = activeUiState.settings.visibleToolbarShortcuts,
            onToggleShortcut = activeViewModel::toggleToolbarShortcut,
            onResetDefaults = activeViewModel::resetToolbarShortcuts,
            onDismiss = { showCustomizeToolbarDialog = false },
        )
    }

    if (showPinSetupForLock) {
        com.bodybth.notelab.feature.security.PinLockDialog(
            mode = com.bodybth.notelab.feature.security.PinDialogMode.SETUP_NEW,
            storedPinHash = activeUiState.settings.pinHash,
            biometricAvailable = false,
            title = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.lock_title_setup),
            subtitle = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.lock_subtitle_verify),
            onPinSaved = { hash ->
                activeViewModel.savePinHash(hash)
                activeUiState.document?.id?.let { onDocumentUnlocked(it) }
                activeViewModel.setCurrentDocumentLocked(true)
                showPinSetupForLock = false
            },
            onDismiss = { showPinSetupForLock = false },
        )
    }

    // Phase 6.1: Shared Workspace PIN/Biometric Unlock Dialog (gates New Tab, Split Screen, Tab Switch & Auto-Relocked Panes)
    pendingWorkspaceAuth?.let { pending ->
        com.bodybth.notelab.feature.security.PinLockDialog(
            mode = com.bodybth.notelab.feature.security.PinDialogMode.VERIFY_UNLOCK,
            storedPinHash = activeUiState.settings.pinHash,
            biometricAvailable = biometricReady,
            title = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.lock_title_unlock),
            subtitle = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.lock_subtitle_unlock, pending.docTitle),
            failedAttempts = activeUiState.settings.failedPinAttempts,
            lockoutUntilEpochMs = activeUiState.settings.pinLockoutUntilEpochMs,
            onRequestBiometric = if (biometricReady && fragmentActivity != null) {
                {
                    com.bodybth.notelab.core.security.BiometricUnlockHelper.authenticate(
                        activity = fragmentActivity,
                        title = context.getString(com.bodybth.notelab.R.string.lock_title_unlock),
                        subtitle = context.getString(com.bodybth.notelab.R.string.lock_subtitle_unlock, pending.docTitle),
                        negativeButtonText = context.getString(com.bodybth.notelab.R.string.action_cancel),
                        onSuccess = {
                            val target = pending
                            pendingWorkspaceAuth = null
                            activeViewModel.onPinVerifiedWithUpgrade(null)
                            onDocumentUnlocked(target.docId)
                            executeWorkspaceAction(target)
                        },
                        onFallbackToPin = {},
                    )
                }
            } else {
                null
            },
            onFailedAttempt = activeViewModel::recordFailedPinAttempt,
            onPinVerified = activeViewModel::onPinVerifiedWithUpgrade,
            onUnlocked = {
                val target = pending
                pendingWorkspaceAuth = null
                onDocumentUnlocked(target.docId)
                executeWorkspaceAction(target)
            },
            onDismiss = { pendingWorkspaceAuth = null },
        )
    }

    // Phase 6.1: Corrupt Page Quarantine Recovery Dialog (never silently overwrites corrupt disk files)
    activeUiState.corruptedPageAlert?.let { alert ->
        AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.corrupt_page_title)) },
            text = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.bodybth.notelab.R.string.corrupt_page_message,
                        alert.cause,
                        alert.backupPath,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val canvas = activeCanvasRef
                        activeViewModel.acknowledgeCorruptPageStartFresh(alert.pageId) { fresh ->
                            canvas?.resetPageAfterCorruptionRecovery(fresh)
                        }
                    },
                ) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.corrupt_page_start_fresh))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val docIdToClose = activeUiState.document?.id
                        if (docIdToClose != null) {
                            closeDocumentTab(docIdToClose)
                        } else {
                            onBackToLibrary()
                        }
                    },
                ) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.corrupt_page_close_doc))
                }
            },
        )
    }

    // Root Scaffold respecting Toolbar Edge + Top Document Tabs Bar
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            tabBarContent()
            when (toolbarEdge) {
                DockEdge.TOP -> Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    toolbarContent()
                    canvasArea(Modifier.weight(1f).fillMaxWidth())
                }
                DockEdge.BOTTOM -> Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    canvasArea(Modifier.weight(1f).fillMaxWidth())
                    toolbarContent()
                }
                DockEdge.LEFT -> Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    toolbarContent()
                    canvasArea(Modifier.weight(1f).fillMaxSize())
                }
                DockEdge.RIGHT -> Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    canvasArea(Modifier.weight(1f).fillMaxSize())
                    toolbarContent()
                }
            }
        }

        // Document Overview Grid Overlay (targets focused pane)
        if (activeUiState.activePopover == ActivePopover.DOCUMENT_OVERVIEW && isMultiPageDoc) {
            DocumentOverviewScreen(
                pages = activeUiState.pages,
                currentPageIndex = activeUiState.currentPageIndex,
                primaryPdfSource = activeUiState.document?.pdfSourceUri,
                pdfController = activeViewModel.pdfController,
                onJumpToPage = activeViewModel::jumpToPage,
                onReorderPage = activeViewModel::reorderPage,
                onRotatePage = { pid ->
                    activeViewModel.rotatePage(pid) { activeCanvasRef?.invalidatePdfPageTiles(it) }
                },
                onDuplicatePage = activeViewModel::duplicatePage,
                onDeletePage = activeViewModel::softDeletePage,
                onBatchRotatePages = { ids ->
                    activeViewModel.rotatePagesBatch(ids) { activeCanvasRef?.invalidatePdfPageTiles(it) }
                },
                onBatchDuplicatePages = activeViewModel::duplicatePagesBatch,
                onBatchDeletePages = activeViewModel::softDeletePagesBatch,
                onBatchExportPages = activeViewModel::openExportWithPageRange,
                onToggleBookmark = activeViewModel::toggleBookmark,
                onAddPage = {
                    externalAddPdfUri = null
                    externalAddPdfName = null
                    externalAddPdfCount = 0
                    activeViewModel.openPopover(ActivePopover.ADD_PAGE)
                },
                onClose = activeViewModel::dismissPopovers,
            )
        }

        // Deleted Pages Trash Bin Overlay
        if (activeUiState.activePopover == ActivePopover.DELETED_PAGES && isMultiPageDoc) {
            DeletedPagesScreen(
                deletedPages = activeUiState.deletedPages,
                primaryPdfSource = activeUiState.document?.pdfSourceUri,
                pdfController = activeViewModel.pdfController,
                onRestorePage = activeViewModel::restoreDeletedPage,
                onPermanentDeletePage = activeViewModel::permanentlyDeleteTrashedPage,
                onEmptyTrash = activeViewModel::emptyDeletedPagesTrash,
                onClose = activeViewModel::dismissPopovers,
            )
        }

        // Split-Pane Settings Overlay
        if (activeUiState.activePopover == ActivePopover.SETTINGS) {
            var memoryRefreshTick by remember { mutableIntStateOf(0) }
            val memorySnapshot = remember(memoryRefreshTick) { container.memoryGovernor.snapshot() }
            SettingsScreen(
                settings = activeUiState.settings,
                memorySnapshot = memorySnapshot,
                onUpdateSettings = activeViewModel::updateSettings,
                localBackupManager = container.localBackupManager,
                onRunStressTest = {
                    val targetVm = activeViewModel
                    val targetCanvas = activeCanvasRef
                    targetVm.dismissPopovers()
                    targetVm.setStatusMessage("Generating 5,000 strokes…")
                    targetCanvas?.generateStressTestStrokesAsync(5_000) { total ->
                        targetVm.setStatusMessage("Stress test added 5,000 strokes (total: $total)")
                    }
                },
                onClearTileCache = {
                    primaryCanvasRef?.clearTileCache()
                    secondaryCanvasRef?.clearTileCache()
                    container.imageBitmapCache.evictAll()
                    container.pdfDocumentController.clearThumbnails()
                    memoryRefreshTick++
                    activeViewModel.setStatusMessage("Ink, Image & PDF caches cleared")
                },
                onClose = activeViewModel::dismissPopovers,
            )
        }

        // Status snackbar with safe bottom clearance
        activeUiState.statusMessage?.let { msg ->
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 24.dp)
                    .zIndex(25f),
                action = if (activeUiState.hasUndoableDeletedPages) {
                    {
                        TextButton(onClick = activeViewModel::undoSoftDeletePage) {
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

    // ---- Modal Dialogs (targeting active pane) ----

    // Document Picker for + Open Tab or Split Screen (strictly gated via SessionUnlockCache)
    documentPickerPurpose?.let { purpose ->
        WorkspaceDocumentPickerDialog(
            title = androidx.compose.ui.res.stringResource(
                if (purpose == DocumentPickerPurpose.PICK_FOR_SPLIT) {
                    com.bodybth.notelab.R.string.picker_open_split_screen
                } else {
                    com.bodybth.notelab.R.string.picker_open_new_tab
                },
            ),
            documents = allDocuments,
            currentDocument = activeUiState.document,
            allowSplitSameDocument = purpose == DocumentPickerPurpose.PICK_FOR_SPLIT,
            onPickDocument = { doc ->
                documentPickerPurpose = null
                requestWorkspaceAuth(
                    docId = doc.id,
                    docTitle = doc.title,
                    docMode = doc.mode,
                    isLocked = doc.isLocked,
                    kind = if (purpose == DocumentPickerPurpose.PICK_FOR_SPLIT) {
                        WorkspaceAuthKind.ENABLE_SPLIT
                    } else {
                        WorkspaceAuthKind.OPEN_NEW_TAB
                    },
                )
            },
            onCreateQuickInfiniteCanvas = {
                scope.launch {
                    val (newDoc, _) = container.noteRepository.createInfiniteCanvasDocument("Scratch Canvas")
                    val tab = OpenTab(documentId = newDoc.id, title = newDoc.title, mode = newDoc.mode)
                    val next = if (purpose == DocumentPickerPurpose.PICK_FOR_SPLIT) {
                        TabWorkspaceController.enableSplit(workspaceState, tab)
                    } else {
                        primaryViewModel.flushAllSnapshotsNow()
                        TabWorkspaceController.openOrFocusTab(workspaceState, tab).state
                    }
                    onUpdateWorkspace(next)
                    documentPickerPurpose = null
                }
            },
            onDismiss = { documentPickerPurpose = null },
        )
    }

    // Rich Text Box Editor Dialog (English & Arabic)
    activeTextSession?.let { session ->
        val vm = viewModelFor(session.pane)
        val canvas = canvasRefFor(session.pane)
        TextBoxEditorDialog(
            initialElement = session.element,
            recentColors = vm.uiState.value.settings.recentColors,
            favoriteColors = vm.uiState.value.settings.favoriteColors,
            onToggleFavoriteColor = vm::toggleFavoriteColor,
            onRecordRecentColor = vm::recordRecentColor,
            onSave = { updated ->
                canvas?.updateTextElement(session.pageId, updated)
                activeTextSession = null
            },
            onDelete = {
                canvas?.deleteElementById(session.pageId, session.element.id)
                activeTextSession = null
            },
            onDismiss = { activeTextSession = null },
        )
    }

    // Collapsible Sticky Note Editor Card
    activeStickySession?.let { session ->
        val vm = viewModelFor(session.pane)
        val canvas = canvasRefFor(session.pane)
        StickyNoteEditorDialog(
            note = session.note,
            recentColors = vm.uiState.value.settings.recentColors,
            favoriteColors = vm.uiState.value.settings.favoriteColors,
            onToggleFavoriteColor = vm::toggleFavoriteColor,
            onRecordRecentColor = vm::recordRecentColor,
            onSave = { updated ->
                canvas?.updateStickyNoteElement(session.pageId, updated)
                activeStickySession = null
            },
            onDelete = {
                canvas?.deleteElementById(session.pageId, session.note.id)
                activeStickySession = null
            },
            onDismiss = { activeStickySession = null },
        )
    }

    // Page Margins Dialog
    if (activeUiState.activePopover == ActivePopover.PAGE_MARGINS) {
        activeUiState.currentPage?.let { activePage ->
            PageMarginsDialog(
                page = activePage,
                onApply = activeViewModel::updatePageMargins,
                onDismiss = activeViewModel::dismissPopovers,
            )
        }
    }

    // Add Page Dialog
    if (activeUiState.activePopover == ActivePopover.ADD_PAGE) {
        val doc = activeUiState.document
        AddPageDialog(
            defaultTemplate = doc?.defaultTemplateType ?: activeUiState.settings.quickNoteTemplate,
            defaultPaperTint = doc?.defaultPaperTint ?: activeUiState.settings.quickNotePaperTint,
            defaultSpacing = doc?.defaultTemplateSpacing ?: activeUiState.settings.quickNoteSpacing,
            recentTemplates = activeUiState.settings.recentTemplates,
            selectedExternalPdfUri = externalAddPdfUri,
            selectedExternalPdfName = externalAddPdfName,
            selectedExternalPdfPageCount = externalAddPdfCount,
            onPickExternalPdf = { pickExternalPdfForInsertLauncher.launch(arrayOf("application/pdf")) },
            onAddTemplatePage = activeViewModel::addTemplatePage,
            onImportExternalPdfPages = activeViewModel::importPagesFromAnotherPdf,
            onDismiss = activeViewModel::dismissPopovers,
        )
    }

    // Change Template (Current Page Only)
    if (activeUiState.activePopover == ActivePopover.CHANGE_TEMPLATE) {
        activeUiState.currentPage?.let { activePage ->
            ChangeTemplateDialog(
                title = "Change Template (This Page)",
                subtitle = "Updates only page ${activeUiState.currentPageIndex + 1}. Your strokes remain untouched.",
                initialTemplate = activePage.templateType,
                initialTint = activePage.paperTint,
                initialSpacing = activePage.templateSpacing,
                onApply = activeViewModel::changeCurrentPageTemplate,
                onDismiss = activeViewModel::dismissPopovers,
            )
        }
    }

    // Change New Page Template (Document Default)
    if (activeUiState.activePopover == ActivePopover.CHANGE_DEFAULT_TEMPLATE) {
        activeUiState.document?.let { doc ->
            ChangeTemplateDialog(
                title = "Change New Page Template",
                subtitle = "Sets the default vector template and paper tint for newly appended pages in this document.",
                initialTemplate = doc.defaultTemplateType,
                initialTint = doc.defaultPaperTint,
                initialSpacing = doc.defaultTemplateSpacing,
                onApply = activeViewModel::changeDefaultNewPageTemplate,
                onDismiss = activeViewModel::dismissPopovers,
            )
        }
    }

    // Jump to Page Dialog
    if (activeUiState.activePopover == ActivePopover.JUMP_TO_PAGE && isMultiPageDoc) {
        JumpToPageDialog(
            currentPageNumber = (activeUiState.currentPageIndex + 1).coerceIn(1, activeUiState.pages.size.coerceAtLeast(1)),
            totalPages = activeUiState.pages.size.coerceAtLeast(1),
            onJump = activeViewModel::jumpToPage,
            onOpenOverview = { activeViewModel.openPopover(ActivePopover.DOCUMENT_OVERVIEW) },
            onDismiss = activeViewModel::dismissPopovers,
        )
    }

    // Export Dialog
    if (activeUiState.activePopover == ActivePopover.EXPORT) {
        ExportDialog(
            isPdfDocument = isMultiPageDoc,
            currentPageNumber = (activeUiState.currentPageIndex + 1).coerceIn(1, activeUiState.pages.size.coerceAtLeast(1)),
            totalPages = activeUiState.pages.size.coerceAtLeast(1),
            isExporting = activeUiState.isExporting,
            progressText = activeUiState.exportProgressText,
            exportResult = activeUiState.lastExportResult,
            onExportFullPdf = activeViewModel::exportFullPdf,
            onExportRangePdf = activeViewModel::exportRangePdf,
            onExportCurrentImage = activeViewModel::exportCurrentPageImage,
            onClearExportResult = activeViewModel::clearExportResult,
            onSaveToStorage = { exported ->
                pendingSaveExport = exported
                when (com.bodybth.notelab.core.pdf.ExportModeRouter.resolveLauncherKind(exported)) {
                    com.bodybth.notelab.core.pdf.ExportLauncherKind.PDF ->
                        savePdfExportLauncher.launch(exported.suggestedFileName)
                    com.bodybth.notelab.core.pdf.ExportLauncherKind.PNG ->
                        savePngExportLauncher.launch(exported.suggestedFileName)
                    com.bodybth.notelab.core.pdf.ExportLauncherKind.JPEG ->
                        saveJpgExportLauncher.launch(exported.suggestedFileName)
                }
            },
            onShareToPdfLab = { exported ->
                val resolvedMime = com.bodybth.notelab.core.pdf.ExportModeRouter.resolveMimeType(exported)
                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    exported.file,
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = resolvedMime
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    putExtra(Intent.EXTRA_SUBJECT, exported.suggestedFileName)
                    clipData = android.content.ClipData.newRawUri(exported.suggestedFileName, contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share / Open in PdfLab"))
            },
            onDismiss = activeViewModel::dismissPopovers,
            initialPageRange = activeUiState.exportInitialPageRange,
        )
    }

    // Preset Editor Dialog
    activeUiState.editingPreset?.let { preset ->
        val idx = activeUiState.presets.indexOfFirst { it.id == preset.id }
        PresetEditorDialog(
            preset = preset,
            isCreating = activeUiState.isCreatingPreset,
            canDelete = activeUiState.presets.size > 1,
            canMoveBackward = idx > 0,
            canMoveForward = idx >= 0 && idx < activeUiState.presets.lastIndex,
            recentColors = activeUiState.settings.recentColors,
            favoriteColors = activeUiState.settings.favoriteColors,
            onToggleFavoriteColor = activeViewModel::toggleFavoriteColor,
            onRecordRecentColor = activeViewModel::recordRecentColor,
            onSave = activeViewModel::savePreset,
            onDelete = activeViewModel::deletePreset,
            onMove = activeViewModel::movePreset,
            onDismiss = activeViewModel::cancelPresetEditor,
        )
    }

    // Document Rename Dialog
    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.dialog_rename_doc)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.dialog_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        activeViewModel.renameCurrentDocument(renameDraft)
                        showRenameDialog = false
                    },
                ) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_cancel))
                }
            },
        )
    }
}

/**
 * Virtualized single document pane hosting one [NoteCanvasView] + its per-pane overlays
 * (PDF Search Bar, Missing PDF Banner, Lasso Selection/Paste Bar, Slide Crop Overlay, and
 * Auto-Relock Protected Pane Cover).
 * On dispose (tab switch or Split Screen close), flushes snapshots and immediately releases
 * all tile caches, PdfRenderer handles, and offscreen bitmaps.
 */
@Composable
private fun EditorPaneHost(
    pane: WorkspacePane,
    documentId: String,
    viewModel: EditorViewModel,
    uiState: EditorUiState,
    isSplitScreen: Boolean,
    isFocused: Boolean,
    isPaneLocked: Boolean = false,
    onRequestUnlockPane: () -> Unit = {},
    onCloseLockedPane: () -> Unit = {},
    wristGuardRect: ScreenRect?,
    safeBottomInsetPx: Float,
    clipboardHasContent: Boolean,
    hasSystemClipboardText: Boolean,
    cropSession: CropSession?,
    onCanvasRefAttached: (NoteCanvasView) -> Unit,
    onCanvasRefDetached: (NoteCanvasView) -> Unit,
    onPaneFocused: () -> Unit,
    onRelinkPdf: () -> Unit,
    onOpenTextEditor: (String, TextElement) -> Unit,
    onOpenStickyNote: (String, StickyNoteElement) -> Unit,
    onStartRecropSelectedImage: (ScreenRect) -> Unit,
    onCancelCrop: () -> Unit,
    onFallbackToRegionSelect: () -> Unit,
    onPasteSystemText: () -> Unit,
    onToggleFullscreenFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var canvasViewRef by remember(pane, documentId) { mutableStateOf<NoteCanvasView?>(null) }
    var lastAppliedLoadVersion by remember(pane, documentId) { mutableIntStateOf(0) }
    var lastAppliedLayoutVersion by remember(pane, documentId) { mutableIntStateOf(0) }
    var lastAppliedJumpEventId by remember(pane, documentId) { mutableIntStateOf(0) }

    val latestOnPaneFocused by rememberUpdatedState(onPaneFocused)
    val latestOnOpenTextEditor by rememberUpdatedState(onOpenTextEditor)
    val latestOnOpenStickyNote by rememberUpdatedState(onOpenStickyNote)
    val latestOnFallbackToRegionSelect by rememberUpdatedState(onFallbackToRegionSelect)
    val latestOnToggleFullscreen by rememberUpdatedState(onToggleFullscreenFocus)

    // Strict Tab Virtualization: flush WAL/snapshot & release ALL tiles/bitmaps on pane dispose
    DisposableEffect(pane, documentId) {
        onDispose {
            viewModel.flushAllSnapshotsNow()
            val disposing = canvasViewRef
            canvasViewRef = null
            if (disposing != null) {
                disposing.releaseResources()
                onCanvasRefDetached(disposing)
            }
        }
    }

    // Sync pane-local Wrist Guard rect
    LaunchedEffect(wristGuardRect, canvasViewRef) {
        canvasViewRef?.setWristGuardRect(wristGuardRect)
    }

    // Push tool changes imperatively (zero Compose recomposition during ACTION_MOVE)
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

    // Push user settings imperatively
    LaunchedEffect(uiState.settings, canvasViewRef) {
        canvasViewRef?.updateUserSettings(uiState.settings)
    }

    // Push Smart Dark Mode imperatively
    LaunchedEffect(uiState.document?.smartDarkMode, canvasViewRef) {
        canvasViewRef?.updateSmartDarkMode(uiState.document?.smartDarkMode ?: false)
    }

    // Load document or update multi-page layout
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

    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val density = LocalDensity.current
        val paneWidthPx = with(density) { maxWidth.toPx() }
        val paneHeightPx = with(density) { maxHeight.toPx() }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                NoteCanvasView(ctx).apply {
                    attachDependencies(
                        memoryGovernor = viewModel.memoryGovernor,
                        performanceMonitor = viewModel.performanceMonitor,
                        pdfController = viewModel.pdfController,
                        pageStorage = viewModel.noteRepository.pageStorage,
                        imageBitmapCache = viewModel.imageBitmapCache,
                        pdfTextLayoutExtractor = viewModel.pdfTextLayoutExtractor,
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
                                layers: List<Layer>,
                                activeLayerId: String,
                            ) {
                                viewModel.onLayersChanged(layers, activeLayerId)
                            }

                            override fun onLassoSelectionChanged(
                                selectedCount: Int,
                                screenBounds: ScreenRect?,
                                isGrouped: Boolean,
                                editableText: TextElement?,
                                editableImage: ImageElement?,
                                editableStickyNote: StickyNoteElement?,
                            ) {
                                viewModel.onLassoSelectionChanged(
                                    selectedCount = selectedCount,
                                    screenBounds = screenBounds,
                                    isGrouped = isGrouped,
                                    editableText = editableText,
                                    editableImage = editableImage,
                                    editableStickyNote = editableStickyNote,
                                )
                            }

                            override fun onOpenTextEditor(pageId: String, textElement: TextElement) {
                                latestOnOpenTextEditor(pageId, textElement)
                            }

                            override fun onOpenStickyNote(pageId: String, stickyNote: StickyNoteElement) {
                                latestOnOpenStickyNote(pageId, stickyNote)
                            }

                            override fun onPdfTextSelectionChanged(
                                pageId: String?,
                                selection: com.bodybth.notelab.core.pdf.PdfTextSelectionRange?,
                            ) {
                                viewModel.onPdfTextSelectionChanged(pageId, selection)
                            }

                            override fun onPdfPageHasNoSelectableText() {
                                latestOnFallbackToRegionSelect()
                            }

                            override fun onTwoFingerTap() {
                                when (viewModel.uiState.value.settings.twoFingerTapAction) {
                                    com.bodybth.notelab.core.model.TwoFingerTapAction.UNDO -> this@apply.undo()
                                    com.bodybth.notelab.core.model.TwoFingerTapAction.REDO -> this@apply.redo()
                                    com.bodybth.notelab.core.model.TwoFingerTapAction.TOGGLE_HAND_MODE -> {
                                        val cur = viewModel.uiState.value.toolState.toolType
                                        viewModel.onToolTapped(if (cur == ToolType.HAND) ToolType.PEN else ToolType.HAND)
                                    }
                                    com.bodybth.notelab.core.model.TwoFingerTapAction.DISABLED -> Unit
                                }
                            }

                            override fun onThreeFingerTap() {
                                when (viewModel.uiState.value.settings.threeFingerTapAction) {
                                    com.bodybth.notelab.core.model.ThreeFingerTapAction.REDO -> this@apply.redo()
                                    com.bodybth.notelab.core.model.ThreeFingerTapAction.TOGGLE_WRIST_GUARD ->
                                        viewModel.toggleWristGuard()
                                    com.bodybth.notelab.core.model.ThreeFingerTapAction.TOGGLE_FULLSCREEN ->
                                        latestOnToggleFullscreen()
                                    com.bodybth.notelab.core.model.ThreeFingerTapAction.DISABLED -> Unit
                                }
                            }

                            override fun onHandDoubleTap() {
                                when (viewModel.uiState.value.settings.handDoubleTapAction) {
                                    com.bodybth.notelab.core.model.HandDoubleTapAction.FIT_PAGE_WIDTH ->
                                        this@apply.fitCurrentPageToWidth()
                                    com.bodybth.notelab.core.model.HandDoubleTapAction.RESET_ZOOM_100 ->
                                        this@apply.resetZoomTo100()
                                    com.bodybth.notelab.core.model.HandDoubleTapAction.DISABLED -> Unit
                                }
                            }

                            override fun onPaneFocused() {
                                latestOnPaneFocused()
                            }

                            override fun onBlockedByLayerState(message: String) {
                                viewModel.setStatusMessage(message)
                            }

                            override fun onPageCorrupted(pageId: String, backupPath: String, cause: String) {
                                viewModel.onPageCorrupted(pageId, backupPath, cause)
                            }
                        },
                    )
                    canvasViewRef = this
                    onCanvasRefAttached(this)
                }
            },
        )

        // Subtle active pane indicator in Split Screen mode
        if (isSplitScreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(if (isFocused) 3.dp else 1.dp)
                    .background(
                        if (isFocused) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    )
                    .zIndex(9f),
            )
        }

        // On-Demand PDF Search Bar overlay (zero cost when closed)
        if (uiState.searchOpen && uiState.document?.mode == DocumentMode.PDF) {
            PdfSearchBar(
                query = uiState.searchQuery,
                isSearching = uiState.isSearching,
                indexProgress = uiState.searchIndexProgress,
                matches = uiState.searchMatches,
                activeMatchIndex = uiState.activeSearchMatchIndex,
                errorMessage = uiState.searchError,
                onQueryChange = viewModel::updateSearchQuery,
                onSubmitSearch = viewModel::submitPdfSearch,
                onPreviousMatch = viewModel::previousSearchMatch,
                onNextMatch = viewModel::nextSearchMatch,
                onSelectMatch = viewModel::selectSearchMatch,
                onClose = viewModel::closePdfSearch,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp, start = 10.dp, end = 10.dp)
                    .zIndex(10f),
            )
        }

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
                    Button(onClick = onRelinkPdf) {
                        Text("Relink PDF")
                    }
                }
            }
        }

        if (uiState.isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }

        // Per-pane Floating Lasso Selection Bar (supports Text Edit, Image Crop, Sticky Edit, Group, Copy/Paste)
        val lassoBounds = uiState.lassoScreenBounds
        if (uiState.lassoSelectedCount > 0 && lassoBounds != null && cropSession == null) {
            LassoSelectionBar(
                selectedCount = uiState.lassoSelectedCount,
                isGrouped = uiState.lassoIsGrouped,
                hasEditableText = uiState.lassoEditableText != null,
                hasEditableImage = uiState.lassoEditableImage != null,
                hasEditableStickyNote = uiState.lassoEditableStickyNote != null,
                screenBounds = lassoBounds,
                containerWidthPx = paneWidthPx,
                containerHeightPx = paneHeightPx,
                safeBottomInsetPx = safeBottomInsetPx,
                layers = uiState.activePageLayers,
                onOpenStyle = {
                    onPaneFocused()
                    viewModel.openPopover(ActivePopover.LASSO_STYLE)
                },
                onEditText = {
                    uiState.lassoEditableText?.let { textEl ->
                        val pageId = canvasViewRef?.getCurrentPageId().orEmpty()
                        if (pageId.isNotEmpty()) onOpenTextEditor(pageId, textEl)
                    }
                },
                onCropImage = {
                    onStartRecropSelectedImage(lassoBounds)
                },
                onEditStickyNote = {
                    uiState.lassoEditableStickyNote?.let { note ->
                        val pageId = canvasViewRef?.getCurrentPageId().orEmpty()
                        if (pageId.isNotEmpty()) onOpenStickyNote(pageId, note)
                    }
                },
                onGroup = {
                    canvasViewRef?.lassoGroup()
                    viewModel.setStatusMessage("Grouped ${uiState.lassoSelectedCount} items")
                },
                onUngroup = {
                    canvasViewRef?.lassoUngroup()
                    viewModel.setStatusMessage("Ungrouped selection")
                },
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
            cropSession == null &&
            isFocused &&
            uiState.toolState.toolType == ToolType.LASSO &&
            (clipboardHasContent || hasSystemClipboardText)
        ) {
            LassoPastePill(
                internalItemCount = if (clipboardHasContent) NoteLabClipboard.itemCount else 0,
                hasSystemText = hasSystemClipboardText,
                onPasteInternal = { canvasViewRef?.lassoPaste() },
                onPasteSystemText = onPasteSystemText,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(7f),
            )
        }

        // Slide Crop & Paste ("Slide Snip") OR Non-Destructive Image Re-Crop Overlay
        if (cropSession != null) {
            SlideCropOverlay(
                containerWidthPx = paneWidthPx,
                containerHeightPx = paneHeightPx,
                isRecroppingExistingImage = cropSession.isRecroppingExistingImage,
                initialRect = cropSession.initialRect,
                onCopySnip = { rect ->
                    val bmp = canvasViewRef?.captureScreenCropBitmap(rect)
                    onCancelCrop()
                    if (bmp != null) {
                        viewModel.saveCroppedBitmapAsset(bmp) { asset ->
                            val aspect = (asset.heightPx.coerceAtLeast(1).toFloat() / asset.widthPx.coerceAtLeast(1).toFloat())
                                .coerceIn(0.15f, 6f)
                            val worldW = 280f
                            val worldH = (worldW * aspect).coerceIn(60f, 520f)
                            val clipImage = ImageElement(
                                id = UUID.randomUUID().toString(),
                                layerId = "",
                                assetId = asset.assetId,
                                x = 0f,
                                y = 0f,
                                widthWorld = worldW,
                                heightWorld = worldH,
                                opacity = 1f,
                            )
                            NoteLabClipboard.copy(listOf(clipImage))
                            viewModel.selectTool(ToolType.LASSO)
                            viewModel.setStatusMessage("Snip copied — tap Paste in any note or split pane")
                        }
                    }
                },
                onInsertHere = { rect ->
                    val bmp = canvasViewRef?.captureScreenCropBitmap(rect)
                    onCancelCrop()
                    if (bmp != null) {
                        viewModel.saveCroppedBitmapAsset(bmp) { asset ->
                            viewModel.selectTool(ToolType.LASSO)
                            val inserted = canvasViewRef?.insertImageAsset(asset.assetId, asset.widthPx, asset.heightPx) == true
                            if (inserted) {
                                viewModel.setStatusMessage("Slide snip inserted")
                            }
                        }
                    }
                },
                onApplyImageCrop = { rect ->
                    val ok = canvasViewRef?.cropSelectedImageElement(rect) == true
                    onCancelCrop()
                    if (ok) {
                        viewModel.setStatusMessage("Image cropped")
                    }
                },
                onShareSnip = { rect ->
                    val bmp = canvasViewRef?.captureScreenCropBitmap(rect)
                    onCancelCrop()
                    if (bmp != null) {
                        viewModel.saveCroppedSnipForShare(context, bmp) { outFile ->
                            val contentUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                outFile,
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/png"
                                putExtra(Intent.EXTRA_STREAM, contentUri)
                                putExtra(Intent.EXTRA_SUBJECT, outFile.name)
                                clipData = android.content.ClipData.newRawUri(outFile.name, contentUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Slide Snip"))
                        }
                    }
                },
                onCancel = onCancelCrop,
            )
        }

        // Phase 6.1: Opaque Auto-Relock Cover Overlay (completely shields locked pane until re-authenticated)
        if (isPaneLocked) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(25f)
                    .pointerInput(Unit) {
                        // Consume all touches so nothing leaks to the underlying canvas
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                    Text(
                        text = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.lock_pane_protected_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
                    Text(
                        text = androidx.compose.ui.res.stringResource(
                            com.bodybth.notelab.R.string.lock_pane_protected_subtitle,
                            uiState.document?.title ?: "",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onRequestUnlockPane) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_unlock))
                        }
                        TextButton(onClick = onCloseLockedPane) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.lock_close_tab))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Draggable Split Screen center divider with dedicated non-competing Swap / Pick / Close buttons
 * on top and a smooth drag-to-resize + double-tap 50/50 reset grab strip below.
 */
@Composable
private fun SplitScreenDivider(
    onDragDeltaPx: (Float) -> Unit,
    onResetRatio: () -> Unit,
    onSwapPanes: () -> Unit,
    onPickSecondaryDoc: () -> Unit,
    onCloseSplit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnDrag by rememberUpdatedState(onDragDeltaPx)
    val latestOnReset by rememberUpdatedState(onResetRatio)
    val latestOnSwap by rememberUpdatedState(onSwapPanes)
    val latestOnPick by rememberUpdatedState(onPickSecondaryDoc)
    val latestOnClose by rememberUpdatedState(onCloseSplit)

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Dedicated Swap / Pick / Close buttons with ZERO competing drag/tap pointerInput on parent
        Column(
            modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DividerMiniButton(
                icon = Icons.Filled.SwapHoriz,
                contentDescription = "Swap Left/Right",
                onClick = { latestOnSwap() },
            )
            DividerMiniButton(
                icon = Icons.Filled.FolderOpen,
                contentDescription = "Pick Note for Right Pane",
                onClick = { latestOnPick() },
            )
            DividerMiniButton(
                icon = Icons.Filled.Close,
                contentDescription = "Close Split Screen",
                onClick = { latestOnClose() },
            )
        }

        // Draggable resize + double-tap 50/50 reset strip below the action buttons
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { latestOnReset() })
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        latestOnDrag(dragAmount)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)),
            )
        }
    }
}

@Composable
private fun DividerMiniButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 2.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

private fun intersectAndTranslateRect(
    rect: ScreenRect?,
    paneLeftPx: Float,
    paneRightPx: Float,
): ScreenRect? {
    if (rect == null) return null
    val l = maxOf(rect.left, paneLeftPx)
    val r = minOf(rect.right, paneRightPx)
    if (r <= l) return null
    return ScreenRect(
        left = l - paneLeftPx,
        top = rect.top,
        right = r - paneLeftPx,
        bottom = rect.bottom,
    )
}

private fun readSystemClipboardText(context: Context): String? {
    return runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        if (!clipboard.hasPrimaryClip()) return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val text = clip.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        text?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
