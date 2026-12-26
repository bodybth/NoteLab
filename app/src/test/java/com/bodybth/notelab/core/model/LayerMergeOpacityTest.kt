package com.bodybth.notelab.core.model

import com.bodybth.notelab.core.engine.CanvasAction
import com.bodybth.notelab.core.engine.UndoRedoManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LayerMergeOpacityTest {

    @Test
    fun mergeDownBakesEffectiveOpacityForBothLayersAndRestoresCleanlyOnUndo() {
        val pageId = "page_merge_test"
        val bottomLayer = Layer(
            id = "layer_bottom",
            pageId = pageId,
            name = "Layer 1",
            isVisible = true,
            isLocked = false,
            opacity = 0.80f,
            orderIndex = 0,
        )
        val topLayer = Layer(
            id = "layer_top",
            pageId = pageId,
            name = "Layer 2",
            isVisible = true,
            isLocked = false,
            opacity = 0.40f,
            orderIndex = 1,
        )
        val initialLayers = listOf(bottomLayer, topLayer)

        val bottomStroke = StrokeElement(
            id = "s_bottom",
            layerId = bottomLayer.id,
            toolType = ToolType.PEN,
            colorArgb = 0xFF1A1C1E.toInt(),
            widthWorld = 3f,
            opacity = 0.50f, // effective before merge: 0.50 * 0.80 = 0.40
            points = floatArrayOf(10f, 10f, 100f, 10f),
        )
        val topStroke = StrokeElement(
            id = "s_top",
            layerId = topLayer.id,
            toolType = ToolType.PEN,
            colorArgb = 0xFFC62828.toInt(),
            widthWorld = 4f,
            opacity = 1.0f, // effective before merge: 1.0 * 0.40 = 0.40
            points = floatArrayOf(20f, 40f, 120f, 40f),
        )
        val topShape = ShapeElement(
            id = "sh_top",
            layerId = topLayer.id,
            shapeType = ShapeType.DIAMOND,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3f,
            opacity = 0.50f, // effective before merge: 0.50 * 0.40 = 0.20
            startX = 30f,
            startY = 60f,
            endX = 110f,
            endY = 140f,
        )
        val initialElements = linkedMapOf<String, Element>(
            bottomStroke.id to bottomStroke,
            topStroke.id to topStroke,
            topShape.id to topShape,
        )

        val result = LayerOperations.mergeDown(
            layers = initialLayers,
            elements = initialElements.values,
            sourceLayerId = topLayer.id,
            pageId = pageId,
        )
        assertNotNull(result)
        val merge = result!!

        // Resulting layer list has only bottomLayer with opacity reset to 1.0f
        assertEquals(1, merge.nextLayers.size)
        assertEquals(bottomLayer.id, merge.nextLayers[0].id)
        assertEquals(1.0f, merge.nextLayers[0].opacity, 0.0001f)

        // Apply merge onto a mutable page map + record atomic UndoRedo action
        val undoRedo = UndoRedoManager()
        var activeLayers = initialLayers
        val elementsMap = LinkedHashMap(initialElements)

        val action = CanvasAction.SetLayers(
            previousLayers = activeLayers,
            newLayers = merge.nextLayers,
            removedElements = merge.removedElements,
            addedElements = merge.addedElements,
        )
        for (r in action.removedElements) elementsMap.remove(r.id)
        for (a in action.addedElements) elementsMap[a.id] = a
        activeLayers = action.newLayers
        undoRedo.record(action)

        // Verify exact baked effective opacities after Merge Down
        val mergedBottom = elementsMap["s_bottom"]!!
        val mergedTopStroke = elementsMap["s_top"]!!
        val mergedTopShape = elementsMap["sh_top"]!!

        assertEquals(bottomLayer.id, mergedBottom.layerId)
        assertEquals(bottomLayer.id, mergedTopStroke.layerId)
        assertEquals(bottomLayer.id, mergedTopShape.layerId)

        assertEquals(0.40f, mergedBottom.opacity, 0.001f)
        assertEquals(0.40f, mergedTopStroke.opacity, 0.001f)
        assertEquals(0.20f, mergedTopShape.opacity, 0.001f)

        // Undo the atomic SetLayers action -> restores both layers & exact original opacities
        val undoneDelta = undoRedo.undo()!!
        for (id in undoneDelta.allIdsToRemove()) elementsMap.remove(id)
        for (el in undoneDelta.allElementsToAdd()) elementsMap[el.id] = el
        activeLayers = undoneDelta.layersToSet!!

        assertEquals(2, activeLayers.size)
        assertEquals(0.80f, activeLayers[0].opacity, 0.0001f)
        assertEquals(0.40f, activeLayers[1].opacity, 0.0001f)
        assertEquals(0.50f, elementsMap["s_bottom"]!!.opacity, 0.0001f)
        assertEquals(1.00f, elementsMap["s_top"]!!.opacity, 0.0001f)
        assertEquals(topLayer.id, elementsMap["s_top"]!!.layerId)
        assertEquals(0.50f, elementsMap["sh_top"]!!.opacity, 0.0001f)
        assertEquals(topLayer.id, elementsMap["sh_top"]!!.layerId)

        // Attempting to merge down the bottom-most layer returns null safely
        assertNull(LayerOperations.mergeDown(activeLayers, elementsMap.values, bottomLayer.id, pageId))
    }
}
