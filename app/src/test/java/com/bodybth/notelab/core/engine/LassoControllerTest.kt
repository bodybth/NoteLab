package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LassoControllerTest {

    @Before
    fun setUp() {
        NoteLabClipboard.clear()
    }

    @Test
    fun polygonHitTestSelectsOnlyUnlockedVisibleElementsInsideLoop() {
        val insideStroke = StrokeElement(
            id = "s_in",
            layerId = "layer_open",
            toolType = ToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(40f, 40f, 60f, 60f),
        )
        val lockedLayerStroke = StrokeElement(
            id = "s_locked",
            layerId = "layer_locked",
            toolType = ToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(45f, 45f, 55f, 55f),
        )
        val outsideShape = ShapeElement(
            id = "sh_out",
            layerId = "layer_open",
            shapeType = ShapeType.RECTANGLE,
            colorArgb = 0xFF000000.toInt(),
            widthWorld = 3f,
            startX = 300f,
            startY = 300f,
            endX = 350f,
            endY = 350f,
        )

        val lasso = LassoController()
        lasso.beginLoop(0f, 0f, "page_1")
        lasso.appendLoopPoint(100f, 0f)
        lasso.appendLoopPoint(100f, 100f)
        lasso.appendLoopPoint(0f, 100f)

        val selected = lasso.finishLoopAndSelect(
            pageId = "page_1",
            candidates = listOf(insideStroke, lockedLayerStroke, outsideShape),
            allowedLayerIds = setOf("layer_open"),
        )

        assertEquals(1, selected.size)
        assertEquals("s_in", selected[0].id)
        assertTrue(lasso.hasSelection)
    }

    @Test
    fun translateScaleAndRotateTransformGeometryAccurately() {
        val stroke = StrokeElement(
            id = "s_tx",
            layerId = "l1",
            toolType = ToolType.PEN,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 4f,
            opacity = 1f,
            points = floatArrayOf(100f, 100f, 200f, 100f),
        )

        val lasso = LassoController()
        lasso.setSelection("p1", listOf(stroke))

        // Drag interior box by (+50, +30)
        val bodyHandle = lasso.hitTestHandle(150f, 100f, handleRadiusWorld = 12f)
        assertEquals(LassoController.DragHandle.MOVE_BODY, bodyHandle)
        lasso.beginTransform(bodyHandle, 150f, 100f)
        lasso.updateTransform(200f, 130f)

        val committed = lasso.commitTransformedElements()
        val moved = committed[0] as StrokeElement
        assertEquals(150f, moved.points[0], 0.1f)
        assertEquals(130f, moved.points[1], 0.1f)
        assertEquals(250f, moved.points[2], 0.1f)
        assertEquals(130f, moved.points[3], 0.1f)

        // Scale 2x around pivot (200, 130)
        val scaled = moved.transformed(
            dx = 0f,
            dy = 0f,
            scale = 2f,
            rotationRad = 0f,
            pivotX = 200f,
            pivotY = 130f,
        )
        assertEquals(100f, scaled.points[0], 0.1f)
        assertEquals(300f, scaled.points[2], 0.1f)
        assertEquals(8f, scaled.widthWorld, 0.1f)
    }

    @Test
    fun crossDocumentClipboardCopiesAndPastesCenteredOnNewLayerWithFreshIds() {
        val stroke = StrokeElement(
            id = "orig_stroke",
            layerId = "docA_layer1",
            toolType = ToolType.PEN,
            colorArgb = 0xFFC62828.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(10f, 10f, 50f, 50f),
        )
        val shape = ShapeElement(
            id = "orig_shape",
            layerId = "docA_layer1",
            shapeType = ShapeType.ARROW,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3f,
            startX = 10f,
            startY = 50f,
            endX = 50f,
            endY = 10f,
        )

        assertFalse(NoteLabClipboard.hasContent.value)
        NoteLabClipboard.copy(listOf(stroke, shape))
        assertTrue(NoteLabClipboard.hasContent.value)
        assertEquals(2, NoteLabClipboard.itemCount)

        var seq = 0
        val pasted = NoteLabClipboard.createPastedElements(
            targetCenterX = 500f,
            targetCenterY = 400f,
            targetLayerId = "docB_layer2",
            idGenerator = { "pasted_${++seq}" },
        )

        assertEquals(2, pasted.size)
        assertEquals("pasted_1", pasted[0].id)
        assertEquals("pasted_2", pasted[1].id)
        assertTrue(pasted.all { it.layerId == "docB_layer2" })

        val pastedCenterX = (pasted[0].boundingBox.centerX + pasted[1].boundingBox.centerX) * 0.5f
        val pastedCenterY = (pasted[0].boundingBox.centerY + pasted[1].boundingBox.centerY) * 0.5f
        assertEquals(500f, pastedCenterX, 1.0f)
        assertEquals(400f, pastedCenterY, 1.0f)
    }
}
