package com.bodybth.notelab.core.model

import com.bodybth.notelab.core.engine.CanvasAction
import com.bodybth.notelab.core.engine.SpatialGrid
import com.bodybth.notelab.core.engine.UndoRedoManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitScreenSwapAndClearTest {

    @Test
    fun swapPanesSwapsDocIdsSlotIdsActiveFocusAndIncrementGeneration() {
        val docA = OpenTab("doc_pdf", "Physics Slides", DocumentMode.PDF)
        val docB = OpenTab("doc_inf", "Problem Scratchpad", DocumentMode.INFINITE_CANVAS)

        var state = TabWorkspaceController.openOrFocusTab(TabWorkspaceState(), docA, nowMs = 10L).state
        state = TabWorkspaceController.enableSplit(state, docB, nowMs = 20L)

        assertEquals("doc_pdf", state.primaryDocId)
        assertEquals("doc_inf", state.secondaryDocId)
        assertEquals(WorkspacePane.SECONDARY, state.activePane)
        val origPrimarySlot = state.primarySlotId
        val origSecondarySlot = state.secondarySlotId

        val swapped = TabWorkspaceController.swapPanes(state)
        assertEquals("doc_inf", swapped.primaryDocId)
        assertEquals("doc_pdf", swapped.secondaryDocId)
        assertEquals(origSecondarySlot, swapped.primarySlotId)
        assertEquals(origPrimarySlot, swapped.secondarySlotId)
        assertEquals(WorkspacePane.PRIMARY, swapped.activePane)
        assertEquals(1, swapped.swapGeneration)

        // Same-document Split Screen swap ALSO swaps slot IDs and increments swapGeneration
        var sameDocSplit = TabWorkspaceController.openOrFocusTab(TabWorkspaceState(), docA, nowMs = 30L).state
        sameDocSplit = TabWorkspaceController.enableSplit(sameDocSplit, docA, nowMs = 40L)
        val sameSwapped = TabWorkspaceController.swapPanes(sameDocSplit)
        assertNotEquals(sameDocSplit.primarySlotId, sameSwapped.primarySlotId)
        assertEquals(sameDocSplit.secondarySlotId, sameSwapped.primarySlotId)
        assertEquals(sameDocSplit.swapGeneration + 1, sameSwapped.swapGeneration)
    }

    @Test
    fun clearAllUnlockedElementsRemovesAllFiveTypesAndUndoRestoresAtomically() {
        val editableLayer = Layer(id = "l_open", pageId = "p1", name = "Main", isVisible = true, isLocked = false, orderIndex = 0)
        val lockedLayer = Layer(id = "l_lock", pageId = "p1", name = "Ref", isVisible = true, isLocked = true, orderIndex = 1)
        val layers = listOf(editableLayer, lockedLayer)

        val elements = listOf<Element>(
            StrokeElement("s1", "l_open", ToolType.PEN, 0xFF000000.toInt(), 3f, 1f, points = floatArrayOf(0f, 0f, 50f, 50f)),
            ShapeElement("sh1", "l_open", ShapeType.RECTANGLE, 0xFF1565C0.toInt(), 3f, startX = 10f, startY = 10f, endX = 80f, endY = 60f),
            TextElement("t1", "l_open", "Equation", x = 20f, y = 90f, widthWorld = 180f, fontSizeWorld = 18f, colorArgb = 0xFF000000.toInt()),
            ImageElement("img1", "l_open", "asset_1", x = 100f, y = 100f, widthWorld = 200f, heightWorld = 120f),
            StickyNoteElement("st1", "l_open", x = 300f, y = 50f, title = "Hint", body = "Check units"),
            StrokeElement("s_locked", "l_lock", ToolType.PEN, 0xFFC62828.toInt(), 3f, 1f, points = floatArrayOf(10f, 10f, 90f, 90f)),
        )

        val map = LinkedHashMap<String, Element>()
        val grid = SpatialGrid(cellSize = 256f)
        for (el in elements) {
            map[el.id] = el
            grid.insertElement(el)
        }
        assertEquals(6, grid.size)

        // Simulate authoritative Erase All across unlocked layers
        val editableIds = layers.filter { it.isEditable }.map { it.id }.toSet()
        val toRemove = map.values.filter { it.layerId in editableIds }
        val toKeep = map.values.filter { it.layerId !in editableIds }

        map.clear()
        grid.clear()
        for (k in toKeep) {
            map[k.id] = k
            grid.insertElement(k)
        }

        // All 5 unlocked element types cleared, locked element preserved
        assertEquals(5, toRemove.size)
        assertEquals(1, map.size)
        assertEquals(1, grid.size)
        assertTrue(map.containsKey("s_locked"))

        // Single atomic Undo restores all 5 removed elements cleanly
        val undoRedo = UndoRedoManager()
        undoRedo.record(CanvasAction.ReplaceElements(removed = toRemove, added = emptyList()))
        val undoDelta = undoRedo.undo()!!
        assertEquals(5, undoDelta.allElementsToAdd().size)
        for (restored in undoDelta.allElementsToAdd()) {
            map[restored.id] = restored
            grid.insertElement(restored)
        }
        assertEquals(6, map.size)
        assertEquals(6, grid.size)
    }
}
