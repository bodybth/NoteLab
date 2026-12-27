package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StickyNoteElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollapsedStickyNoteDragTest {

    private fun sampleCollapsedNote(x: Float = 100f, y: Float = 200f): StickyNoteElement =
        StickyNoteElement(
            id = "sticky-1",
            layerId = "layer-1",
            x = x,
            y = y,
            widthWorld = 200f,
            heightWorld = 160f,
            title = "Formula",
            body = "F = ma",
            noteColorArgb = StickyNoteElement.COLOR_YELLOW,
            textColorArgb = StickyNoteElement.DEFAULT_TEXT_COLOR,
            isCollapsed = true,
            boundingBox = StickyNoteElement.computeStickyBounds(x, y, 200f, 160f, isCollapsed = true),
        )

    @Test
    fun `tap below 8dp slop expands collapsed sticky note in place`() {
        val controller = CollapsedStickyDragController(touchSlopPx = 16f) // 8dp at 2x density
        val note = sampleCollapsedNote(100f, 200f)

        controller.begin(pointerId = 0, pageId = "p1", note = note, downScreenX = 300f, downScreenY = 400f)
        val startedDrag = controller.onMove(screenX = 305f, screenY = 406f, zoom = 1.5f)
        assertFalse(startedDrag)
        assertFalse(controller.isDragging)

        val outcome = controller.onUp()
        assertTrue(outcome is CollapsedStickyDragController.DragOutcome.TapToExpand)
        val tap = outcome as CollapsedStickyDragController.DragOutcome.TapToExpand
        assertEquals("p1", tap.pageId)
        assertEquals(100f, tap.note.x, 0.01f)
        assertEquals(200f, tap.note.y, 0.01f)
    }

    @Test
    fun `drag at or above 8dp slop moves collapsed sticky note in world coordinates`() {
        val controller = CollapsedStickyDragController(touchSlopPx = 16f)
        val note = sampleCollapsedNote(100f, 200f)

        controller.begin(pointerId = 0, pageId = "p1", note = note, downScreenX = 300f, downScreenY = 400f)
        val startedDrag = controller.onMove(screenX = 340f, screenY = 480f, zoom = 2.0f)
        assertTrue(startedDrag)
        assertTrue(controller.isDragging)

        // Move further: total screen delta = (+100px, -60px) at zoom 2.0 => world delta (+50, -30)
        val secondStart = controller.onMove(screenX = 400f, screenY = 340f, zoom = 2.0f)
        assertFalse(secondStart)
        assertEquals(150f, controller.previewNote!!.x, 0.01f)
        assertEquals(170f, controller.previewNote!!.y, 0.01f)

        val outcome = controller.onUp()
        assertTrue(outcome is CollapsedStickyDragController.DragOutcome.DragMoved)
        val moved = (outcome as CollapsedStickyDragController.DragOutcome.DragMoved).moved
        assertTrue(moved.isCollapsed)
        assertEquals(150f, moved.x, 0.01f)
        assertEquals(170f, moved.y, 0.01f)
        assertEquals(StickyNoteElement.DEFAULT_TEXT_COLOR, moved.textColorArgb)
        assertEquals(150f - 4f, moved.boundingBox.left, 0.01f)
        assertEquals(170f - 4f, moved.boundingBox.top, 0.01f)
    }
}
