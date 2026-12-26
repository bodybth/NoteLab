package com.bodybth.notelab

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.OpenTab
import com.bodybth.notelab.core.model.TabWorkspaceController
import com.bodybth.notelab.core.model.TabWorkspaceState
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.pdf.PendingPdfImport
import com.bodybth.notelab.feature.editor.PdfImportDialog
import com.bodybth.notelab.feature.editor.WorkspaceScreen
import com.bodybth.notelab.feature.library.LibraryScreen
import com.bodybth.notelab.feature.library.LibraryViewModel
import com.bodybth.notelab.feature.settings.SettingsScreen
import com.bodybth.notelab.ui.theme.NoteLabTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val incomingPdfIntentFlow = MutableStateFlow<PendingPdfImport?>(null)

    @Volatile
    private var hideSystemNavBars: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyAppImmersiveMode()

        val container = (application as NoteLabApplication).container
        handleIncomingPdfIntent(intent, container)

        setContent {
            NoteLabTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val globalSettings by container.preferencesRepository.settingsFlow
                        .collectAsStateWithLifecycle(initialValue = UserSettings())

                    // App-wide Immersive Sticky Mode: hide system navigation bar by default across
                    // Library, Editor, and Settings (always active when Wrist Guard is ON too).
                    val shouldHideNav = globalSettings.editorImmersiveMode || globalSettings.wristGuardEnabled
                    LaunchedEffect(shouldHideNav) {
                        hideSystemNavBars = shouldHideNav
                        applyAppImmersiveMode()
                    }

                    var workspaceState by remember { mutableStateOf(TabWorkspaceState()) }
                    var inEditor by rememberSaveable { mutableStateOf(false) }
                    var showLibrarySettings by rememberSaveable { mutableStateOf(false) }
                    var tabsHydrated by remember { mutableStateOf(false) }

                    val pendingImportFromIntent by incomingPdfIntentFlow.collectAsStateWithLifecycle()
                    var pendingImportFromPicker by remember { mutableStateOf<PendingPdfImport?>(null) }
                    var pendingImportTargetFolderId by remember { mutableStateOf<String?>(null) }
                    var isImportingPdf by remember { mutableStateOf(false) }
                    var importError by remember { mutableStateOf<String?>(null) }
                    val scope = rememberCoroutineScope()

                    // Hydrate persisted study tabs on startup (pruning any deleted documents)
                    LaunchedEffect(Unit) {
                        if (!tabsHydrated) {
                            tabsHydrated = true
                            val savedTabs = runCatching {
                                container.preferencesRepository.openTabsFlow.first()
                            }.getOrDefault(emptyList())
                            val validTabs = savedTabs.filter { tab ->
                                container.noteRepository.getDocument(tab.documentId) != null
                            }
                            if (validTabs.isNotEmpty() && workspaceState.tabs.isEmpty()) {
                                workspaceState = workspaceState.copy(tabs = validTabs)
                            }
                        }
                    }

                    fun updateWorkspace(next: TabWorkspaceState) {
                        val tabsChanged = next.tabs != workspaceState.tabs
                        workspaceState = next
                        if (tabsChanged) {
                            scope.launch {
                                container.preferencesRepository.saveOpenTabs(next.tabs)
                            }
                        }
                    }

                    fun openDocumentInWorkspace(docId: String, title: String? = null, mode: DocumentMode? = null) {
                        scope.launch {
                            val doc = if (title == null || mode == null) {
                                container.noteRepository.getDocument(docId)
                            } else {
                                null
                            }
                            val tab = OpenTab(
                                documentId = docId,
                                title = title ?: doc?.title ?: "Untitled",
                                mode = mode ?: doc?.mode ?: DocumentMode.INFINITE_CANVAS,
                            )
                            val outcome = TabWorkspaceController.openOrFocusTab(workspaceState, tab)
                            updateWorkspace(outcome.state)
                            showLibrarySettings = false
                            inEditor = true
                        }
                    }

                    val pdfPickerLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocument(),
                    ) { uri ->
                        if (uri != null) {
                            importError = null
                            pendingImportFromPicker = container.pdfImportManager.inspectIncomingUri(
                                uri = uri,
                                fromExternalIntent = false,
                            )
                        }
                    }

                    if (!inEditor || workspaceState.primaryDocId == null) {
                        val libraryViewModel: LibraryViewModel = viewModel(
                            factory = LibraryViewModel.Factory(
                                noteRepository = container.noteRepository,
                                preferencesRepository = container.preferencesRepository,
                                pdfExportManager = container.pdfExportManager,
                            ),
                        )

                        Box(modifier = Modifier.fillMaxSize()) {
                            LibraryScreen(
                                viewModel = libraryViewModel,
                                onOpenDocument = { id ->
                                    openDocumentInWorkspace(id)
                                },
                                onRequestImportPdf = { targetFolderId ->
                                    pendingImportTargetFolderId = targetFolderId
                                    pdfPickerLauncher.launch(arrayOf("application/pdf"))
                                },
                                onOpenSettings = { showLibrarySettings = true },
                            )

                            if (showLibrarySettings) {
                                BackHandler {
                                    showLibrarySettings = false
                                }
                                SettingsScreen(
                                    settings = globalSettings,
                                    memorySnapshot = container.memoryGovernor.snapshot(),
                                    onUpdateSettings = { transform ->
                                        scope.launch {
                                            container.preferencesRepository.updateSettings(transform)
                                        }
                                    },
                                    localBackupManager = container.localBackupManager,
                                    onBackupRestored = {
                                        // Clear stale tab list after restore
                                        updateWorkspace(TabWorkspaceState())
                                    },
                                    onRunStressTest = null,
                                    onClearTileCache = null,
                                    onClose = { showLibrarySettings = false },
                                )
                            }
                        }
                    } else {
                        BackHandler {
                            inEditor = false
                        }
                        WorkspaceScreen(
                            container = container,
                            workspaceState = workspaceState,
                            window = window,
                            onUpdateWorkspace = ::updateWorkspace,
                            onBackToLibrary = { inEditor = false },
                        )
                    }

                    // Global PDF Import Dialog (works for both Library Import AND PdfLab Open With / Share)
                    val activePendingImport = pendingImportFromIntent ?: pendingImportFromPicker
                    if (activePendingImport != null) {
                        PdfImportDialog(
                            pending = activePendingImport,
                            isImporting = isImportingPdf,
                            errorMessage = importError,
                            onConfirm = { title, mode ->
                                isImportingPdf = true
                                importError = null
                                val folderForImport = if (pendingImportFromIntent != null) null else pendingImportTargetFolderId
                                scope.launch {
                                    val result = container.pdfImportManager.importNewPdfDocument(
                                        uri = activePendingImport.uri,
                                        title = title,
                                        requestedMode = mode,
                                        folderId = folderForImport,
                                    )
                                    isImportingPdf = false
                                    result.onSuccess { doc ->
                                        incomingPdfIntentFlow.value = null
                                        pendingImportFromPicker = null
                                        pendingImportTargetFolderId = null
                                        openDocumentInWorkspace(doc.id, doc.title, doc.mode)
                                    }.onFailure { err ->
                                        importError = err.message ?: "Failed to import PDF"
                                    }
                                }
                            },
                            onDismiss = {
                                incomingPdfIntentFlow.value = null
                                pendingImportFromPicker = null
                                pendingImportTargetFolderId = null
                                importError = null
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyAppImmersiveMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyAppImmersiveMode()
        }
    }

    private fun applyAppImmersiveMode() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hideSystemNavBars) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val container = (application as NoteLabApplication).container
        handleIncomingPdfIntent(intent, container)
    }

    private fun handleIncomingPdfIntent(intent: Intent?, container: AppContainer) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            else -> null
        }
        if (uri != null) {
            incomingPdfIntentFlow.value = container.pdfImportManager.inspectIncomingUri(
                uri = uri,
                fromExternalIntent = true,
            )
        }
    }
}
