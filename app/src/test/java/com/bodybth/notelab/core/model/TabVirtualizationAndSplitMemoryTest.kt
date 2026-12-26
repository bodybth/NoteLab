package com.bodybth.notelab.core.model

import com.bodybth.notelab.core.engine.MemoryBudgetAllocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabVirtualizationAndSplitMemoryTest {

    @Test
    fun tabControllerEnforcesMaxCapWithLruEvictionAndReportsDeactivatedTabs() {
        var state = TabWorkspaceState()
        for (i in 1..8) {
            val out = TabWorkspaceController.openOrFocusTab(
                current = state,
                tab = OpenTab("doc_$i", "Note $i", DocumentMode.NOTEBOOK),
                nowMs = i * 1_000L,
            )
            state = out.state
            assertTrue(out.evictedDocIds.isEmpty())
        }
        assertEquals(8, state.tabs.size)
        assertEquals("doc_8", state.primaryDocId)

        // Opening 9th tab must evict LRU tab ("doc_1") and deactivate previous primary ("doc_8")
        val ninth = TabWorkspaceController.openOrFocusTab(
            current = state,
            tab = OpenTab("doc_9", "Note 9", DocumentMode.PDF),
            nowMs = 9_000L,
        )
        assertEquals(8, ninth.state.tabs.size)
        assertEquals(listOf("doc_1"), ninth.evictedDocIds)
        assertEquals(listOf("doc_8"), ninth.deactivatedDocIds)
        assertEquals("doc_9", ninth.state.primaryDocId)
        assertFalse(ninth.state.tabs.any { it.documentId == "doc_1" })
    }

    @Test
    fun splitScreenSupportsSameDocumentSwapRatioClampingAndCleanClose() {
        val docA = OpenTab("pdf_1", "Lecture 4.pdf", DocumentMode.PDF)
        val docB = OpenTab("inf_1", "Scratch Solutions", DocumentMode.INFINITE_CANVAS)

        var state = TabWorkspaceController.openOrFocusTab(TabWorkspaceState(), docA, nowMs = 100L).state
        assertEquals(1, state.activePaneCount)

        // Split with same document (two independent views of Lecture 4)
        val sameSplit = TabWorkspaceController.enableSplit(state, docA, nowMs = 200L)
        assertTrue(sameSplit.splitEnabled)
        assertEquals(2, sameSplit.activePaneCount)
        assertEquals("pdf_1", sameSplit.primaryDocId)
        assertEquals("pdf_1", sameSplit.secondaryDocId)
        // Closing same-doc split does not deactivate the still-open primary doc
        val closedSame = TabWorkspaceController.closeSplit(sameSplit)
        assertFalse(closedSame.state.splitEnabled)
        assertTrue(closedSame.deactivatedDocIds.isEmpty())

        // Split PDF + Infinite Canvas
        state = TabWorkspaceController.enableSplit(state, docB, nowMs = 300L)
        assertEquals(2, state.activePaneCount)
        assertEquals("inf_1", state.focusedDocId)

        // Ratio clamps strictly within [0.30, 0.70]
        assertEquals(0.30f, TabWorkspaceController.updateSplitRatio(state, 0.05f).splitRatio, 0.001f)
        assertEquals(0.70f, TabWorkspaceController.updateSplitRatio(state, 0.95f).splitRatio, 0.001f)
        assertEquals(0.55f, TabWorkspaceController.updateSplitRatio(state, 0.55f).splitRatio, 0.001f)

        // Swap panes
        val swapped = TabWorkspaceController.swapPanes(state)
        assertEquals("inf_1", swapped.primaryDocId)
        assertEquals("pdf_1", swapped.secondaryDocId)
        assertEquals(WorkspacePane.PRIMARY, swapped.activePane)

        // Close split deactivates secondary pane cleanly
        val closed = TabWorkspaceController.closeSplit(swapped)
        assertFalse(closed.state.splitEnabled)
        assertNull(closed.state.secondaryDocId)
        assertEquals(1, closed.state.activePaneCount)
        assertEquals(listOf("pdf_1"), closed.deactivatedDocIds)
    }

    @Test
    fun tabPersistenceSerializationRoundTripsCleanly() {
        val original = listOf(
            OpenTab("d1", "Thermodynamics | Ch 1", DocumentMode.PDF, 1000L),
            OpenTab("d2", "Scratch Canvas", DocumentMode.INFINITE_CANVAS, 2000L),
            OpenTab("d3", "Physics Notebook", DocumentMode.NOTEBOOK, 3000L),
        )
        val encoded = TabWorkspaceController.serializeTabs(original)
        val decoded = TabWorkspaceController.deserializeTabs(encoded)

        assertEquals(3, decoded.size)
        assertEquals("d1", decoded[0].documentId)
        assertEquals("Thermodynamics / Ch 1", decoded[0].title) // delimiter sanitized safely
        assertEquals(DocumentMode.PDF, decoded[0].mode)
        assertEquals(DocumentMode.INFINITE_CANVAS, decoded[1].mode)
        assertEquals(DocumentMode.NOTEBOOK, decoded[2].mode)
    }

    @Test
    fun memoryBudgetAllocatorSplits5050InSplitScreenAndRestores100PercentOnTabA7AndA15() {
        val mb = MemoryBudgetAllocator.MB

        // Samsung Galaxy Tab A7 (~3GB RAM profile: memoryClass = 192 MB, lowRam = true)
        val tabA7Single = MemoryBudgetAllocator.compute(memoryClassMb = 192, isLowRamDevice = true, activePaneCount = 1)
        val tabA7Split = MemoryBudgetAllocator.compute(memoryClassMb = 192, isLowRamDevice = true, activePaneCount = 2)

        assertEquals(32 * mb, tabA7Single.totalTileCacheBudgetBytes)
        assertEquals(32 * mb, tabA7Single.perPaneTileCacheBudgetBytes)
        assertEquals(24 * mb, tabA7Single.totalPdfTileCacheBudgetBytes)
        assertEquals(12 * mb, tabA7Single.imageCacheBudgetBytes)

        // Split Screen splits BOTH TileCache and PdfTileCache 50/50 so combined RAM never exceeds single-device ceiling
        assertEquals(16 * mb, tabA7Split.perPaneTileCacheBudgetBytes)
        assertEquals(12 * mb, tabA7Split.perPanePdfTileCacheBudgetBytes)
        assertTrue(tabA7Split.perPaneTileCacheBudgetBytes * 2 <= tabA7Single.totalTileCacheBudgetBytes)
        assertTrue(tabA7Split.perPanePdfTileCacheBudgetBytes * 2 <= tabA7Single.totalPdfTileCacheBudgetBytes)

        // Samsung Galaxy A15 (8GB RAM profile: memoryClass = 512 MB)
        val a15Single = MemoryBudgetAllocator.compute(memoryClassMb = 512, isLowRamDevice = false, activePaneCount = 1)
        val a15Split = MemoryBudgetAllocator.compute(memoryClassMb = 512, isLowRamDevice = false, activePaneCount = 2)
        assertEquals(96 * mb, a15Single.totalTileCacheBudgetBytes)
        assertEquals(48 * mb, a15Split.perPaneTileCacheBudgetBytes)
        assertEquals(32 * mb, a15Single.imageCacheBudgetBytes)
        // Restoring single pane gives back 100%
        assertEquals(96 * mb, a15Single.perPaneTileCacheBudgetBytes)
    }
}
