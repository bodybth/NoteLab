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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.pdf.PendingPdfImport
import com.bodybth.notelab.feature.editor.EditorScreen
import com.bodybth.notelab.feature.editor.EditorViewModel
import com.bodybth.notelab.feature.editor.PdfImportDialog
import com.bodybth.notelab.feature.home.HomeScreen
import com.bodybth.notelab.feature.home.HomeViewModel
import com.bodybth.notelab.feature.settings.SettingsScreen
import com.bodybth.notelab.ui.theme.NoteLabTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val incomingPdfIntentFlow = MutableStateFlow<PendingPdfImport?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as NoteLabApplication).container
        handleIncomingPdfIntent(intent, container)

        setContent {
            NoteLabTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var activeDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
                    var showHomeSettings by rememberSaveable { mutableStateOf(false) }

                    val pendingImportFromIntent by incomingPdfIntentFlow.collectAsStateWithLifecycle()
                    var pendingImportFromPicker by remember { mutableStateOf<PendingPdfImport?>(null) }
                    var isImportingPdf by remember { mutableStateOf(false) }
                    var importError by remember { mutableStateOf<String?>(null) }
                    val scope = rememberCoroutineScope()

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

                    val docId = activeDocumentId
                    if (docId == null) {
                        val homeViewModel: HomeViewModel = viewModel(
                            factory = HomeViewModel.Factory(
                                noteRepository = container.noteRepository,
                                pdfExportManager = container.pdfExportManager,
                            ),
                        )
                        val settings by container.preferencesRepository.settingsFlow
                            .collectAsStateWithLifecycle(initialValue = UserSettings())

                        Box(modifier = Modifier.fillMaxSize()) {
                            HomeScreen(
                                viewModel = homeViewModel,
                                onOpenDocument = { id ->
                                    showHomeSettings = false
                                    activeDocumentId = id
                                },
                                onRequestImportPdf = {
                                    pdfPickerLauncher.launch(arrayOf("application/pdf"))
                                },
                                onOpenSettings = { showHomeSettings = true },
                            )

                            if (showHomeSettings) {
                                BackHandler {
                                    showHomeSettings = false
                                }
                                SettingsScreen(
                                    settings = settings,
                                    memorySnapshot = container.memoryGovernor.snapshot(),
                                    onUpdateSettings = { transform ->
                                        scope.launch {
                                            container.preferencesRepository.updateSettings(transform)
                                        }
                                    },
                                    onRunStressTest = null,
                                    onClearTileCache = null,
                                    onClose = { showHomeSettings = false },
                                )
                            }
                        }
                    } else {
                        BackHandler {
                            activeDocumentId = null
                        }
                        val editorViewModel: EditorViewModel = viewModel(
                            key = "editor_$docId",
                            factory = EditorViewModel.Factory(
                                documentId = docId,
                                noteRepository = container.noteRepository,
                                preferencesRepository = container.preferencesRepository,
                                memoryGovernor = container.memoryGovernor,
                                performanceMonitor = container.performanceMonitor,
                                pdfController = container.pdfDocumentController,
                                pdfImportManager = container.pdfImportManager,
                                pdfExportManager = container.pdfExportManager,
                            ),
                        )
                        EditorScreen(
                            viewModel = editorViewModel,
                            window = window,
                            onBack = { activeDocumentId = null },
                        )
                    }

                    // Global PDF Import Dialog (works for both Home Import button AND PdfLab Open With / Share)
                    val activePendingImport = pendingImportFromIntent ?: pendingImportFromPicker
                    if (activePendingImport != null) {
                        PdfImportDialog(
                            pending = activePendingImport,
                            isImporting = isImportingPdf,
                            errorMessage = importError,
                            onConfirm = { title, mode ->
                                isImportingPdf = true
                                importError = null
                                scope.launch {
                                    val result = container.pdfImportManager.importNewPdfDocument(
                                        uri = activePendingImport.uri,
                                        title = title,
                                        requestedMode = mode,
                                    )
                                    isImportingPdf = false
                                    result.onSuccess { doc ->
                                        incomingPdfIntentFlow.value = null
                                        pendingImportFromPicker = null
                                        showHomeSettings = false
                                        activeDocumentId = doc.id
                                    }.onFailure { err ->
                                        importError = err.message ?: "Failed to import PDF"
                                    }
                                }
                            },
                            onDismiss = {
                                incomingPdfIntentFlow.value = null
                                pendingImportFromPicker = null
                                importError = null
                            },
                        )
                    }
                }
            }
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
