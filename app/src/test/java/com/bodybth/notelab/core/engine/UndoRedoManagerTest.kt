package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.storage.WalRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoRedoManagerTest {

    private fun stroke(id: String): StrokeElement = StrokeElement(
        id = id,
        layerId = "layer_1",
        toolType = ToolType.PEN,
        colorArgb = 0xFF000000.toInt(),
        widthWorld = 3f,
        opacity = 1f,
        points = floatArrayOf(0f, 0f, 10f, 10f),
    )

    @Test
    fun undoAndRedoTransitionsProduceExactDeltasAndWalRecords() {
        val manager = UndoRedoManager(maxHistory = 150)
        val s1 = stroke("s1")
        val s2 = stroke("s2")

        assertFalse(manager.canUndo)
        assertFalse(manager.canRedo)

        manager.record(CanvasAction.AddStroke(s1))
        manager.record(CanvasAction.AddStroke(s2))
        manager.record(CanvasAction.RemoveStrokes(listOf(s1)))

        assertTrue(manager.canUndo)
        assertFalse(manager.canRedo)

        // Undo RemoveStrokes(s1) -> restores s1
        val undoRemove = manager.undo()
        assertNotNull(undoRemove)
        assertEquals(listOf(s1), undoRemove!!.strokesToAdd)
        assertTrue(undoRemove.walRecord is WalRecord.RestoreStrokes)
        assertTrue(manager.canRedo)

        // Undo AddStroke(s2) -> removes s2
        val undoAdd = manager.undo()
        assertNotNull(undoAdd)
        assertEquals(listOf("s2"), undoAdd!!.strokeIdsToRemove)
        assertTrue(undoAdd.walRecord is WalRecord.RemoveStrokes)

        // Redo AddStroke(s2) -> adds s2 back
        val redoAdd = manager.redo()
        assertNotNull(redoAdd)
        assertEquals(listOf(s2), redoAdd!!.strokesToAdd)
        assertTrue(redoAdd.walRecord is WalRecord.AddStroke)

        // Recording a new action clears the redo stack
        val s3 = stroke("s3")
        manager.record(CanvasAction.AddStroke(s3))
        assertFalse(manager.canRedo)
        assertNull(manager.redo())
    }

    @Test
    fun clearPageActionIsFullyReversible() {
        val manager = UndoRedoManager()
        val all = listOf(stroke("a"), stroke("b"))
        manager.record(CanvasAction.ClearPage(all))

        val undoClear = manager.undo()
        assertNotNull(undoClear)
        assertEquals(all, undoClear!!.strokesToAdd)
        assertFalse(undoClear.clearAll)

        val redoClear = manager.redo()
        assertNotNull(redoClear)
        assertTrue(redoClear!!.clearAll)
        assertEquals(WalRecord.ClearPage, redoClear.walRecord)
    }

    @Test
    fun enforcesMaxHistoryCeilingOver100Steps() {
        val manager = UndoRedoManager(maxHistory = 120)
        for (i in 1..150) {
            manager.record(CanvasAction.AddStroke(stroke("s_$i")))
        }
        assertEquals(120, manager.undoCount)

        var undone = 0
        while (manager.undo() != null) {
            undone++
        }
        assertEquals(120, undone)
        assertFalse(manager.canUndo)
        assertEquals(120, manager.redoCount)
    }
}
