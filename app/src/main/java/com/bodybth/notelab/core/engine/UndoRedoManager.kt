package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.storage.WalRecord

/**
 * Lightweight reversible editing commands for deep Undo / Redo (>= 100 steps).
 */
sealed class CanvasAction {
    data class AddStroke(val stroke: StrokeElement) : CanvasAction()
    data class RemoveStrokes(val strokes: List<StrokeElement>) : CanvasAction()
    data class ClearPage(val removedStrokes: List<StrokeElement>) : CanvasAction()

    /** Phase 4 polymorphic element addition (StrokeElement or ShapeElement). */
    data class AddElement(val element: Element) : CanvasAction()

    /**
     * Phase 4 atomic batch replacement: Partial Eraser splits, Lasso transform/recolor/delete/paste,
     * Move-to-Layer, and Clear Layer.
     */
    data class ReplaceElements(
        val removed: List<Element>,
        val added: List<Element>,
    ) : CanvasAction()

    /**
     * Phase 4 atomic layer list change (add, delete, reorder, rename, visibility, lock, opacity, merge down)
     * with optional simultaneous element updates (e.g., deleting or merging a layer).
     */
    data class SetLayers(
        val previousLayers: List<Layer>,
        val newLayers: List<Layer>,
        val removedElements: List<Element> = emptyList(),
        val addedElements: List<Element> = emptyList(),
    ) : CanvasAction()
}

data class UndoRedoDelta(
    val strokesToAdd: List<StrokeElement> = emptyList(),
    val strokeIdsToRemove: List<String> = emptyList(),
    val elementsToAdd: List<Element> = emptyList(),
    val elementIdsToRemove: List<String> = emptyList(),
    val layersToSet: List<Layer>? = null,
    val clearAll: Boolean = false,
    val walRecord: WalRecord,
    val extraWalRecord: WalRecord? = null,
) {
    fun allElementsToAdd(): List<Element> =
        if (elementsToAdd.isEmpty()) strokesToAdd
        else if (strokesToAdd.isEmpty()) elementsToAdd
        else strokesToAdd + elementsToAdd

    fun allIdsToRemove(): List<String> =
        if (elementIdsToRemove.isEmpty()) strokeIdsToRemove
        else if (strokeIdsToRemove.isEmpty()) elementIdsToRemove
        else strokeIdsToRemove + elementIdsToRemove
}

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
                elementIdsToRemove = listOf(action.stroke.id),
                walRecord = WalRecord.RemoveStrokes(listOf(action.stroke.id)),
            )
            is CanvasAction.RemoveStrokes -> UndoRedoDelta(
                strokesToAdd = action.strokes,
                elementsToAdd = action.strokes,
                walRecord = WalRecord.RestoreStrokes(action.strokes),
            )
            is CanvasAction.ClearPage -> UndoRedoDelta(
                strokesToAdd = action.removedStrokes,
                elementsToAdd = action.removedStrokes,
                walRecord = WalRecord.RestoreStrokes(action.removedStrokes),
            )
            is CanvasAction.AddElement -> UndoRedoDelta(
                elementIdsToRemove = listOf(action.element.id),
                walRecord = WalRecord.RemoveStrokes(listOf(action.element.id)),
            )
            is CanvasAction.ReplaceElements -> UndoRedoDelta(
                elementsToAdd = action.removed,
                elementIdsToRemove = action.added.map { it.id },
                walRecord = WalRecord.ReplaceElements(
                    removeIds = action.added.map { it.id },
                    addElements = action.removed,
                ),
            )
            is CanvasAction.SetLayers -> {
                val elemWal = if (action.removedElements.isNotEmpty() || action.addedElements.isNotEmpty()) {
                    WalRecord.ReplaceElements(
                        removeIds = action.addedElements.map { it.id },
                        addElements = action.removedElements,
                    )
                } else null
                UndoRedoDelta(
                    elementsToAdd = action.removedElements,
                    elementIdsToRemove = action.addedElements.map { it.id },
                    layersToSet = action.previousLayers,
                    walRecord = WalRecord.SetLayers(action.previousLayers),
                    extraWalRecord = elemWal,
                )
            }
        }
    }

    fun redo(): UndoRedoDelta? {
        if (redoStack.isEmpty()) return null
        val action = redoStack.removeLast()
        undoStack.addLast(action)
        return when (action) {
            is CanvasAction.AddStroke -> UndoRedoDelta(
                strokesToAdd = listOf(action.stroke),
                elementsToAdd = listOf(action.stroke),
                walRecord = WalRecord.AddStroke(action.stroke),
            )
            is CanvasAction.RemoveStrokes -> {
                val ids = action.strokes.map { it.id }
                UndoRedoDelta(
                    strokeIdsToRemove = ids,
                    elementIdsToRemove = ids,
                    walRecord = WalRecord.RemoveStrokes(ids),
                )
            }
            is CanvasAction.ClearPage -> UndoRedoDelta(
                clearAll = true,
                walRecord = WalRecord.ClearPage,
            )
            is CanvasAction.AddElement -> UndoRedoDelta(
                elementsToAdd = listOf(action.element),
                walRecord = WalRecord.AddElement(action.element),
            )
            is CanvasAction.ReplaceElements -> UndoRedoDelta(
                elementsToAdd = action.added,
                elementIdsToRemove = action.removed.map { it.id },
                walRecord = WalRecord.ReplaceElements(
                    removeIds = action.removed.map { it.id },
                    addElements = action.added,
                ),
            )
            is CanvasAction.SetLayers -> {
                val elemWal = if (action.removedElements.isNotEmpty() || action.addedElements.isNotEmpty()) {
                    WalRecord.ReplaceElements(
                        removeIds = action.removedElements.map { it.id },
                        addElements = action.addedElements,
                    )
                } else null
                UndoRedoDelta(
                    elementsToAdd = action.addedElements,
                    elementIdsToRemove = action.removedElements.map { it.id },
                    layersToSet = action.newLayers,
                    walRecord = WalRecord.SetLayers(action.newLayers),
                    extraWalRecord = elemWal,
                )
            }
        }
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
