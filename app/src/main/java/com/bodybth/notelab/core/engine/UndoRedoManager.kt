package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.storage.WalRecord

/**
 * Lightweight reversible editing commands for deep Undo / Redo (>= 100 steps).
 */
sealed class CanvasAction {
    data class AddStroke(val stroke: StrokeElement) : CanvasAction()
    data class RemoveStrokes(val strokes: List<StrokeElement>) : CanvasAction()
    data class ClearPage(val removedStrokes: List<StrokeElement>) : CanvasAction()
}

data class UndoRedoDelta(
    val strokesToAdd: List<StrokeElement> = emptyList(),
    val strokeIdsToRemove: List<String> = emptyList(),
    val clearAll: Boolean = false,
    val walRecord: WalRecord,
)

/**
 * Deep command-stack Undo / Redo manager (default capacity 150 steps).
 * Pure Kotlin for fast JVM unit testing.
 */
class UndoRedoManager(
    val maxHistory: Int = 150,
) {
    private val undoStack = ArrayDeque<CanvasAction>(maxHistory)
    private val redoStack = ArrayDeque<CanvasAction>(maxHistory)

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size

    fun record(action: CanvasAction) {
        if (undoStack.size >= maxHistory) {
            undoStack.removeFirst()
        }
        undoStack.addLast(action)
        redoStack.clear()
    }

    fun undo(): UndoRedoDelta? {
        if (undoStack.isEmpty()) return null
        val action = undoStack.removeLast()
        redoStack.addLast(action)
        return when (action) {
            is CanvasAction.AddStroke -> UndoRedoDelta(
                strokeIdsToRemove = listOf(action.stroke.id),
                walRecord = WalRecord.RemoveStrokes(listOf(action.stroke.id)),
            )
            is CanvasAction.RemoveStrokes -> UndoRedoDelta(
                strokesToAdd = action.strokes,
                walRecord = WalRecord.RestoreStrokes(action.strokes),
            )
            is CanvasAction.ClearPage -> UndoRedoDelta(
                strokesToAdd = action.removedStrokes,
                walRecord = WalRecord.RestoreStrokes(action.removedStrokes),
            )
        }
    }

    fun redo(): UndoRedoDelta? {
        if (redoStack.isEmpty()) return null
        val action = redoStack.removeLast()
        undoStack.addLast(action)
        return when (action) {
            is CanvasAction.AddStroke -> UndoRedoDelta(
                strokesToAdd = listOf(action.stroke),
                walRecord = WalRecord.AddStroke(action.stroke),
            )
            is CanvasAction.RemoveStrokes -> {
                val ids = action.strokes.map { it.id }
                UndoRedoDelta(
                    strokeIdsToRemove = ids,
                    walRecord = WalRecord.RemoveStrokes(ids),
                )
            }
            is CanvasAction.ClearPage -> UndoRedoDelta(
                clearAll = true,
                walRecord = WalRecord.ClearPage,
            )
        }
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
