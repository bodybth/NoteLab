package com.bodybth.notelab

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bodybth.notelab.core.model.AppLanguage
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
import java.util.Locale

/**
 * Lightweight ContextWrapper that overrides only [resources] for instant runtime locale switching
 * (English / Arabic / System) while preserving [FragmentActivity] as [baseContext] so BiometricPrompt
 * and Activity intents keep working seamlessly.
 */
private class LocalizedActivityContextWrapper(
    base: Context,
    private val localizedResources: Resources,
) : ContextWrapper(base) {
    override fun getResources(): Resources = localizedResources
}

class MainActivity : FragmentActivity() {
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
            val globalSettings by container.preferencesRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = UserSettings())

            // Instant runtime locale & RTL/LTR layout direction switching
            val baseContext = LocalContext.current
            val (localizedContext, resolvedLayoutDirection) = remember(globalSettings.appLanguage, baseContext) {
                val targetLocale: Locale = when (globalSettings.appLanguage) {
                    AppLanguage.SYSTEM -> {
                        val sysLocales = Resources.getSystem().configuration.locales
                        if (!sysLocales.isEmpty) sysLocales[0] else Locale.getDefault()
                    }
                    AppLanguage.ENGLISH -> Locale.ENGLISH
                    AppLanguage.ARABIC -> Locale("ar")
                }
                val config = Configuration(baseContext.resources.configuration).apply {
                    setLocale(targetLocale)
                    setLayoutDirection(targetLocale)
                }
                val res = baseContext.createConfigurationContext(config).resources
                val dir = if (targetLocale.language.equals("ar", ignoreCase = true) ||
                    config.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
                ) {
                    LayoutDirection.Rtl
                } else {
                    LayoutDirection.Ltr
                }
                LocalizedActivityContextWrapper(baseContext, res) to dir
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalLayoutDirection provides resolvedLayoutDirection,
            ) {
                NoteLabTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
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
                        var unlockedDocIds by remember { mutableStateOf(emptySet<String>()) }

                        val pendingImportFromIntent by incomingPdfIntentFlow.collectAsStateWithLifecycle()
                        var pendingImportFromPicker by remember { mutableStateOf<PendingPdfImport?>(null) }
                        var pendingImportTargetFolderId by remember { mutableStateOf<String?>(null) }
                        var isImportingPdf by remember { mutableStateOf(false) }
                        var importError by remember { mutableStateOf<String?>(null) }
                        val scope = rememberCoroutineScope()

                        // Phase 6: Auto-relock locked documents when app enters background
                        val lifecycleOwner = LocalLifecycleOwner.current
                        val latestAutoRelock by rememberUpdatedState(globalSettings.autoRelockOnBackground)
                        val latestWorkspace by rememberUpdatedState(workspaceState)
                        val latestInEditor by rememberUpdatedState(inEditor)
                        DisposableEffect(lifecycleOwner) {
                            val observer = LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_STOP && latestAutoRelock) {
                                    unlockedDocIds = emptySet()
                                    if (latestInEditor) {
                                        val openIds = listOfNotNull(
                                            latestWorkspace.primaryDocId,
                                            latestWorkspace.secondaryDocId,
                                        )
                                        scope.launch {
                                            val anyLocked = openIds.any { id ->
                                                container.noteRepository.getDocument(id)?.isLocked == true
                                            }
                                            if (anyLocked) {
                                                inEditor = false
                                            }
                                        }
                                    }
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }

                        // Hydrate persisted study tabs on startup (pruning any deleted or locked documents)
                        LaunchedEffect(Unit) {
                            if (!tabsHydrated) {
                                tabsHydrated = true
                                val savedTabs = runCatching {
                                    container.preferencesRepository.openTabsFlow.first()
                                }.getOrDefault(emptyList())
                                val validTabs = savedTabs.filter { tab ->
                                    val doc = container.noteRepository.getDocument(tab.documentId)
                                    doc != null && !doc.isLocked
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
                                    unlockedDocIds = unlockedDocIds,
                                    onDocumentUnlocked = { id -> unlockedDocIds = unlockedDocIds + id },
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
