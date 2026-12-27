package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextSelectionMappingTest {

    @Test
    fun `mapTextPositionToAnchoredRect handles 0 and 90 degree virtual page rotations accurately`() {
        val r0 = PdfTextSelectionHelper.mapTextPositionToAnchoredRect(
            xDirAdj = 50f,
            yDirAdj = 100f,
            widthDirAdj = 10f,
            heightDir = 12f,
            pageWidthPt = 600f,
            pageHeightPt = 800f,
            virtualRotationDeg = 0,
        )
        assertEquals(50f, r0.left, 0.01f)
        assertEquals(88f, r0.top, 0.01f)
        assertEquals(60f, r0.right, 0.01f)
        assertTrue(r0.bottom > 100f)

        val r90 = PdfTextSelectionHelper.mapTextPositionToAnchoredRect(
            xDirAdj = 50f,
            yDirAdj = 100f,
            widthDirAdj = 10f,
            heightDir = 12f,
            pageWidthPt = 600f,
            pageHeightPt = 800f,
            virtualRotationDeg = 90,
        )
        assertEquals(800f - r0.bottom, r90.left, 0.01f)
        assertEquals(r0.left, r90.top, 0.01f)
        assertEquals(800f - r0.top, r90.right, 0.01f)
        assertEquals(r0.right, r90.bottom, 0.01f)
    }

    @Test
    fun `multi-line text selection merges line rects and converts to vector highlights, underlines, and text box`() {
        val glyphs = listOf(
            // Line 0: "Ohm Law"
            PdfTextGlyphBox('O', 40f, 80f, 50f, 94f, lineIndex = 0),
            PdfTextGlyphBox('h', 50f, 80f, 58f, 94f, lineIndex = 0),
            PdfTextGlyphBox('m', 58f, 80f, 68f, 94f, lineIndex = 0),
            PdfTextGlyphBox('L', 78f, 80f, 86f, 94f, lineIndex = 0), // gap > space threshold
            PdfTextGlyphBox('a', 86f, 80f, 94f, 94f, lineIndex = 0),
            PdfTextGlyphBox('w', 94f, 80f, 104f, 94f, lineIndex = 0),
            // Line 1: "V=IR"
            PdfTextGlyphBox('V', 40f, 110f, 50f, 124f, lineIndex = 1),
            PdfTextGlyphBox('=', 50f, 110f, 58f, 124f, lineIndex = 1),
            PdfTextGlyphBox('I', 58f, 110f, 64f, 124f, lineIndex = 1),
            PdfTextGlyphBox('R', 64f, 110f, 74f, 124f, lineIndex = 1),
        )
        val layout = PdfPageTextLayout("doc.pdf", 0, 0, glyphs)

        val selection = PdfTextSelectionHelper.selectBetweenWorldPoints(
            layout = layout,
            startWorldX = 42f,
            startWorldY = 85f,
            endWorldX = 72f,
            endWorldY = 118f,
        )
        assertNotNull(selection)
        assertEquals("Ohm Law\nV=IR", selection!!.selectedText)
        assertEquals(2, selection.lineRects.size)
        assertEquals(40f, selection.lineRects[0].left, 0.01f)
        assertEquals(104f, selection.lineRects[0].right, 0.01f)
        assertEquals(40f, selection.lineRects[1].left, 0.01f)
        assertEquals(74f, selection.lineRects[1].right, 0.01f)

        val highlights = PdfTextSelectionHelper.buildHighlightStrokes("layer-1", selection.lineRects, 0xFFFDE047.toInt())
        assertEquals(2, highlights.size)
        assertTrue(highlights.all { it.toolType == ToolType.HIGHLIGHTER && it.layerId == "layer-1" })

        val underlines = PdfTextSelectionHelper.buildUnderlineStrokes("layer-1", selection.lineRects, 0xFFEF4444.toInt())
        assertEquals(2, underlines.size)
        assertTrue(underlines.all { it.toolType == ToolType.PEN })
        assertTrue(underlines[0].points[1] > selection.lineRects[0].bottom)

        val textBox = PdfTextSelectionHelper.buildTextBoxFromSelection("layer-1", selection.selectedText, selection.lineRects)
        assertEquals("Ohm Law\nV=IR", textBox.text)
        assertTrue(textBox.y > selection.unionBounds.bottom)
    }
}
