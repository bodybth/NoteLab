package com.bodybth.notelab.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.storage.NoteRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(
    private val noteRepository: NoteRepository,
) : ViewModel() {

    val documents: StateFlow<List<Document>> = noteRepository.observeDocuments()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    fun createNewCanvas(title: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val (doc, _) = noteRepository.createInfiniteCanvasDocument(title)
            onCreated(doc.id)
        }
    }

    fun renameDocument(documentId: String, newTitle: String) {
        viewModelScope.launch {
            noteRepository.renameDocument(documentId, newTitle)
        }
    }

    fun deleteDocument(documentId: String) {
        viewModelScope.launch {
            noteRepository.deleteDocument(documentId)
        }
    }

    class Factory(
        private val noteRepository: NoteRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(noteRepository) as T
        }
    }
}
