package com.bodybth.notelab.core.model

import com.bodybth.notelab.core.engine.DocumentLayoutEngine
import com.bodybth.notelab.feature.editor.computeAutoDockOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageGeometryAndOperationsTest {

    private fun pdfPage(
        id: String,
        orderIndex: Int = 0,
        width: Float = 600f,
        height: Float = 800f,
        rotation: Int = 0,
        margins: PageMargins = PageMargins(),
    ): VirtualPage = VirtualPage(
        id = id,
        documentId = "doc_1",
        orderIndex = orderIndex,
        width = width,
        height = height,
        isInfinite = false,
        rotation = rotation,
        margins = margins,
        pdfSourcePageIndex = orderIndex,
    )

    @Test
    fun fixedOriginMarginExpansionNeverShiftsExistingStrokesAndMapsToPdfAccurately() {
        val original = pdfPage("p1", width = 600f, height = 800f, margins = PageMargins())
        val expanded = original.copy(
            margins = PageMargins(left = 150f, top = 100f, right = 300f, bottom = 50f),
        )

        // Anchored content bounds stay at [0, 0, 600, 800] before and after margin expansion
        assertEquals(WorldBounds(0f, 0f, 600f, 800f), PageGeometry.contentLocalBounds(original))
        assertEquals(WorldBounds(0f, 0f, 600f, 800f), PageGeometry.contentLocalBounds(expanded))

        // Expanded total bounds extend cleanly into negative left/top coordinates
        assertEquals(WorldBounds(-150f, -100f, 900f, 850f), PageGeometry.totalLocalBounds(expanded))
        assertEquals(1050f, PageGeometry.totalWidth(expanded), 1e-4f)
        assertEquals(950f, PageGeometry.totalHeight(expanded), 1e-4f)

        // A stroke recorded at (120, 240) relative to original PDF content stays at (120, 240)
        // and maps to PDF export coordinates (120 + 150 = 270, 950 - (240 + 100) = 610)
        assertEquals(270f, PageGeometry.worldToPdfX(expanded, 120f), 1e-4f)
        assertEquals(610f, PageGeometry.worldToPdfY(expanded, 240f), 1e-4f)

        // A stroke drawn in the expanded negative left/top margin at (-50, -25) maps cleanly inside mediaBox
        assertEquals(100f, PageGeometry.worldToPdfX(expanded, -50f), 1e-4f)
        assertEquals(875f, PageGeometry.worldToPdfY(expanded, -25f), 1e-4f)

        // Layout engine places anchored origin (0, 0) consistently so docToLocal recovers exact stroke coordinates
        val layout = DocumentLayoutEngine()
        layout.layout(listOf(expanded), BrowsingMode.VERTICAL_CONTINUOUS)
        val lp = layout.getPage(0)!!
        val docX = lp.localToDocX(120f)
        val docY = lp.localToDocY(240f)
        assertEquals(120f, lp.docToLocalX(docX), 1e-4f)
        assertEquals(240f, lp.docToLocalY(docY), 1e-4f)
    }

    @Test
    fun rotationSwapsEffectiveContentDimensionsCleanly() {
        val page90 = pdfPage("p90", width = 600f, height = 800f, rotation = 90)
        assertEquals(800f, PageGeometry.effectiveContentWidth(page90), 1e-4f)
        assertEquals(600f, PageGeometry.effectiveContentHeight(page90), 1e-4f)

        val page180 = pdfPage("p180", width = 600f, height = 800f, rotation = 180)
        assertEquals(600f, PageGeometry.effectiveContentWidth(page180), 1e-4f)
        assertEquals(800f, PageGeometry.effectiveContentHeight(page180), 1e-4f)
    }

    @Test
    fun nonDestructivePageOperationsInsertReorderRotateDuplicateSoftDeleteAndRestore() {
        val initial = listOf(pdfPage("p1", 0), pdfPage("p2", 1), pdfPage("p3", 2))

        // Insert BEFORE p2
        val blankBefore = pdfPage("b_before", 0)
        val afterBefore = PageOperations.insertPages(initial, listOf(blankBefore), PageInsertPosition.BEFORE, "p2")
        assertEquals(listOf("p1", "b_before", "p2", "p3"), afterBefore.map { it.id })
        assertEquals(listOf(0, 1, 2, 3), afterBefore.map { it.orderIndex })

        // Insert AFTER p2
        val blankAfter = pdfPage("b_after", 0)
        val afterAfter = PageOperations.insertPages(afterBefore, listOf(blankAfter), PageInsertPosition.AFTER, "p2")
        assertEquals(listOf("p1", "b_before", "p2", "b_after", "p3"), afterAfter.map { it.id })

        // Insert LAST
        val blankLast = pdfPage("b_last", 0)
        val afterLast = PageOperations.insertPages(afterAfter, listOf(blankLast), PageInsertPosition.LAST, "p1")
        assertEquals("b_last", afterLast.last().id)

        // Reorder index 0 -> index 2
        val reordered = PageOperations.reorderPage(initial, fromIndex = 0, toIndex = 2)
        assertEquals(listOf("p2", "p3", "p1"), reordered.map { it.id })
        assertEquals(listOf(0, 1, 2), reordered.map { it.orderIndex })

        // Rotate 90° twice -> 180°
        val rot1 = PageOperations.rotatePage(initial, "p2", 90)
        val rot2 = PageOperations.rotatePage(rot1, "p2", 90)
        assertEquals(180, rot2.first { it.id == "p2" }.rotation)

        // Duplicate p1
        val (withDup, clone) = PageOperations.duplicatePage(initial, "p1", "p1_copy")
        assertNotNull(clone)
        assertEquals(listOf("p1", "p1_copy", "p2", "p3"), withDup.map { it.id })

        // Soft-delete p2 and restore
        val (afterDelete, deletedOk) = PageOperations.softDeletePage(initial, "p2")
        assertTrue(deletedOk)
        assertEquals(listOf("p1", "p3"), PageOperations.activeSorted(afterDelete).map { it.id })
        val restored = PageOperations.restoreSoftDeletedPage(afterDelete, "p2")
        assertEquals(3, PageOperations.activeSorted(restored).size)

        // Cannot soft-delete last remaining active page
        val single = listOf(pdfPage("only", 0))
        val (_, refused) = PageOperations.softDeletePage(single, "only")
        assertFalse(refused)
    }

    @Test
    fun autoDockOrientationPicksNearestEdgeWithHysteresis() {
        // Pointer inside left 64px edge zone -> flips from HORIZONTAL to VERTICAL
        assertEquals(
            DockOrientation.VERTICAL,
            computeAutoDockOrientation(
                pointerX = 40f,
                pointerY = 500f,
                safeMinX = 0f,
                safeMaxX = 1200f,
                safeMinY = 0f,
                safeMaxY = 1000f,
                currentOrientation = DockOrientation.HORIZONTAL,
                edgeZonePx = 96f,
                cornerHysteresisPx = 30f,
            ),
        )
        // Pointer inside bottom 64px edge zone -> flips from VERTICAL to HORIZONTAL immediately
        assertEquals(
            DockOrientation.HORIZONTAL,
            computeAutoDockOrientation(
                pointerX = 600f,
                pointerY = 960f,
                safeMinX = 0f,
                safeMaxX = 1200f,
                safeMinY = 0f,
                safeMaxY = 1000f,
                currentOrientation = DockOrientation.VERTICAL,
                edgeZonePx = 96f,
                cornerHysteresisPx = 30f,
            ),
        )
        // On exact corner diagonal (within corner hysteresis band) -> holds current orientation without jitter
        assertEquals(
            DockOrientation.HORIZONTAL,
            computeAutoDockOrientation(
                pointerX = 50f,
                pointerY = 55f,
                safeMinX = 0f,
                safeMaxX = 1200f,
                safeMinY = 0f,
                safeMaxY = 1000f,
                currentOrientation = DockOrientation.HORIZONTAL,
                edgeZonePx = 96f,
                cornerHysteresisPx = 30f,
            ),
        )
    }
}
