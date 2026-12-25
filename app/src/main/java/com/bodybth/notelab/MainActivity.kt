package com.bodybth.notelab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.feature.editor.EditorScreen
import com.bodybth.notelab.feature.editor.EditorViewModel
import com.bodybth.notelab.feature.home.HomeScreen
import com.bodybth.notelab.feature.home.HomeViewModel
import com.bodybth.notelab.feature.settings.SettingsScreen
import com.bodybth.notelab.ui.theme.NoteLabTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as NoteLabApplication).container

        setContent {
            NoteLabTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var activeDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
                    var showHomeSettings by rememberSaveable { mutableStateOf(false) }

                    val docId = activeDocumentId
                    if (docId == null) {
                        val homeViewModel: HomeViewModel = viewModel(
                            factory = HomeViewModel.Factory(container.noteRepository),
                        )
                        val settings by container.preferencesRepository.settingsFlow
                            .collectAsStateWithLifecycle(initialValue = UserSettings())
                        val scope = rememberCoroutineScope()

                        Box(modifier = Modifier.fillMaxSize()) {
                            HomeScreen(
                                viewModel = homeViewModel,
                                onOpenDocument = { id ->
                                    showHomeSettings = false
                                    activeDocumentId = id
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
                            ),
                        )
                        EditorScreen(
                            viewModel = editorViewModel,
                            window = window,
                            onBack = { activeDocumentId = null },
                        )
                    }
                }
            }
        }
    }
}
