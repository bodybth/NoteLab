package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometricStrokeSplitterTest {

    private fun makeHorizontalStroke(id: String = "s1"): StrokeElement {
        val pts = floatArrayOf(0f, 0f, 50f, 0f, 100f, 0f, 150f, 0f, 200f, 0f)
        return StrokeElement(
            id = id,
            layerId = "layer_a",
            toolType = ToolType.PENCIL,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 5.5f,
            opacity = 0.82f,
            softness = 0.70f,
            adaptiveWidth = true,
            points = pts,
        )
    }

    @Test
    fun partialEraseMiddleSplitsIntoTwoPureVectorStrokesPreservingBrushProperties() {
        val original = makeHorizontalStroke()
        var seq = 0
        val res = GeometricStrokeSplitter.splitStrokeByCircle(
            stroke = original,
            cx = 100f,
            cy = 0f,
            radius = 20f,
            idGenerator = { "piece_${++seq}" },
        )

        assertTrue("Middle cut must mark stroke modified", res.wasModified)
        assertEquals("Middle cut must split stroke into 2 pieces", 2, res.replacements.size)

        val leftPiece = res.replacements[0] as StrokeElement
        val rightPiece = res.replacements[1] as StrokeElement

        // Verify left piece ends right at x=80 and right piece starts at x=120
        assertEquals(0f, leftPiece.points[0], 0.01f)
        assertEquals(80f, leftPiece.points[leftPiece.points.size - 2], 0.05f)
        assertEquals(120f, rightPiece.points[0], 0.05f)
        assertEquals(200f, rightPiece.points[rightPiece.points.size - 2], 0.01f)

        // Exact brush property preservation
        for (piece in listOf(leftPiece, rightPiece)) {
            assertEquals(original.layerId, piece.layerId)
            assertEquals(original.toolType, piece.toolType)
            assertEquals(original.colorArgb, piece.colorArgb)
            assertEquals(original.widthWorld, piece.widthWorld, 0.001f)
            assertEquals(original.opacity, piece.opacity, 0.001f)
            assertEquals(original.softness, piece.softness, 0.001f)
            assertEquals(original.adaptiveWidth, piece.adaptiveWidth)
        }
    }

    @Test
    fun partialEraseOneEndTrimsIntoSingleStroke() {
        val original = makeHorizontalStroke()
        val res = GeometricStrokeSplitter.splitStrokeByCircle(original, cx = 0f, cy = 0f, radius = 30f)
        assertTrue(res.wasModified)
        assertEquals(1, res.replacements.size)
        val trimmed = res.replacements[0] as StrokeElement
        assertEquals(30f, trimmed.points[0], 0.05f)
        assertEquals(200f, trimmed.points[trimmed.points.size - 2], 0.05f)
    }

    @Test
    fun partialEraseEnclosingEntireStrokeRemovesItCompletely() {
        val shortStroke = StrokeElement(
            id = "short",
            layerId = "l1",
            toolType = ToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(10f, 10f, 20f, 10f),
        )
        val res = GeometricStrokeSplitter.splitStrokeByCircle(shortStroke, cx = 15f, cy = 10f, radius = 50f)
        assertTrue(res.wasModified)
        assertTrue(res.replacements.isEmpty())
    }

    @Test
    fun partialEraseMissesStrokeLeavesItUnmodified() {
        val original = makeHorizontalStroke()
        val res = GeometricStrokeSplitter.splitStrokeByCircle(original, cx = 100f, cy = 100f, radius = 20f)
        assertFalse(res.wasModified)
        assertEquals(1, res.replacements.size)
        assertEquals(original.id, res.replacements[0].id)
    }

    @Test
    fun partialEraseSplitsShapeElementIntoPureVectorStrokesAndSupportsAtomicUndoRedo() {
        val rect = ShapeElement(
            id = "rect_1",
            layerId = "l1",
            shapeType = ShapeType.RECTANGLE,
            colorArgb = 0xFFC62828.toInt(),
            widthWorld = 4f,
            opacity = 1f,
            startX = 0f,
            startY = 0f,
            endX = 200f,
            endY = 100f,
        )
        val res = GeometricStrokeSplitter.splitElementByCircle(rect, cx = 100f, cy = 0f, radius = 25f)
        assertTrue(res.wasModified)
        assertTrue(res.replacements.isNotEmpty())
        assertTrue(res.replacements.all { it is StrokeElement })

        // Verify atomic Undo/Redo restores the exact original ShapeElement and replays the split on Redo
        val undoManager = UndoRedoManager()
        undoManager.record(CanvasAction.ReplaceElements(removed = listOf(rect), added = res.replacements))

        val undoDelta = undoManager.undo()!!
        assertEquals(listOf(rect), undoDelta.allElementsToAdd())
        assertEquals(res.replacements.map { it.id }, undoDelta.allIdsToRemove())

        val redoDelta = undoManager.redo()!!
        assertEquals(res.replacements, redoDelta.allElementsToAdd())
        assertEquals(listOf(rect.id), redoDelta.allIdsToRemove())
    }
}
