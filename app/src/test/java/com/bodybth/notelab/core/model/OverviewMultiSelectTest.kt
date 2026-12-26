package com.bodybth.notelab.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewMultiSelectTest {

    private fun samplePages(count: Int = 5): List<VirtualPage> =
        (0 until count).map { idx ->
            VirtualPage(
                id = "p$idx",
                documentId = "doc1",
                orderIndex = idx,
                width = 595f,
                height = 842f,
                isInfinite = false,
                rotation = 0,
            )
        }

    @Test
    fun selectAllDeselectAllAndToggleTransitionsWorkCleanly() {
        val visible = listOf("p0", "p1", "p2", "p3")
        var state = OverviewSelectionState()
        assertFalse(state.isSelecting)
        assertFalse(state.isAllSelected(visible))

        // Select All
        state = state.toggleSelectAll(visible)
        assertTrue(state.isSelecting)
        assertTrue(state.isAllSelected(visible))
        assertEquals(4, state.count)

        // Toggle single page off -> no longer all selected
        state = state.toggle("p2")
        assertFalse(state.isAllSelected(visible))
        assertEquals(setOf("p0", "p1", "p3"), state.selectedPageIds)

        // Toggle Select All again -> selects all again
        state = state.toggleSelectAll(visible)
        assertTrue(state.isAllSelected(visible))

        // Toggle Select All while all selected -> deselects all
        state = state.toggleSelectAll(visible)
        assertFalse(state.isSelecting)
        assertEquals(0, state.count)
    }

    @Test
    fun batchSoftDeleteGuardsAllPagesAndSupportsUndoRestore() {
        val pages = samplePages(4)

        // Attempting to delete ALL pages without keepFirstIfAllSelected is blocked cleanly
        val blocked = PageOperations.softDeletePages(
            allPages = pages,
            pageIds = setOf("p0", "p1", "p2", "p3"),
            keepFirstIfAllSelected = false,
            deletedAtMs = 5000L,
        )
        assertTrue(blocked.blockedAllPages)
        assertTrue(blocked.deletedPageIds.isEmpty())
        assertEquals(4, PageOperations.activeSorted(blocked.updatedPages).size)

        // Confirmed "Keep Page 1 & Delete Others" preserves p0 and soft-deletes p1, p2, p3
        val keptFirst = PageOperations.softDeletePages(
            allPages = pages,
            pageIds = setOf("p0", "p1", "p2", "p3"),
            keepFirstIfAllSelected = true,
            deletedAtMs = 5000L,
        )
        assertFalse(keptFirst.blockedAllPages)
        assertEquals(listOf("p0"), PageOperations.activeSorted(keptFirst.updatedPages).map { it.id })
        assertEquals(listOf("p1", "p2", "p3"), keptFirst.deletedPageIds)

        // Batch undo restores all deleted pages cleanly in exact original order
        val restored = PageOperations.restoreSoftDeletedPages(keptFirst.updatedPages, keptFirst.deletedPageIds)
        assertEquals(listOf("p0", "p1", "p2", "p3"), PageOperations.activeSorted(restored).map { it.id })
        assertTrue(PageOperations.deletedSorted(restored).isEmpty())
    }

    @Test
    fun batchRotateDuplicateAndSelectedRangeFormattingWorkAccurately() {
        val pages = samplePages(6)
        val selected = setOf("p0", "p1", "p2", "p4")

        // Format range string for Export dialog pre-fill
        assertEquals("1-3, 5", PageOperations.formatSelectedPageRange(pages, selected))

        // Batch rotate 90° affects ONLY selected pages
        val rotated = PageOperations.rotatePages(pages, selected, deltaDegrees = 90)
        assertEquals(listOf(90, 90, 90, 0, 90, 0), rotated.map { it.rotation })

        // Batch duplicate inserts clones right after each selected page
        var cloneSeq = 0
        val (duplicated, pairs) = PageOperations.duplicatePages(pages, setOf("p1", "p4")) {
            "clone_${cloneSeq++}"
        }
        assertEquals(8, duplicated.size)
        assertEquals(listOf("p1" to "clone_0", "p4" to "clone_1"), pairs)
        assertEquals(
            listOf("p0", "p1", "clone_0", "p2", "p3", "p4", "clone_1", "p5"),
            duplicated.map { it.id },
        )
    }
}
