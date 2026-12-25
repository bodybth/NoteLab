package com.bodybth.notelab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bodybth.notelab.feature.editor.EditorScreen
import com.bodybth.notelab.feature.editor.EditorViewModel
import com.bodybth.notelab.feature.home.HomeScreen
import com.bodybth.notelab.feature.home.HomeViewModel
import com.bodybth.notelab.ui.theme.NoteLabTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as NoteLabApplication).container

        setContent {
            NoteLabTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var activeDocumentId by rememberSaveable { mutableStateOf<String?>(null) }

                    val docId = activeDocumentId
                    if (docId == null) {
                        val homeViewModel: HomeViewModel = viewModel(
                            factory = HomeViewModel.Factory(container.noteRepository),
                        )
                        HomeScreen(
                            viewModel = homeViewModel,
                            onOpenDocument = { id -> activeDocumentId = id },
                        )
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
