package com.bodybth.notelab.core.model

import com.bodybth.notelab.core.storage.PageStorageManager
import com.bodybth.notelab.core.storage.WalRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeletedPagesTrashTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun softDeleteRecordsTimestampAndRestoreReturnsPageToOriginalPosition() {
        val pages = listOf(
            VirtualPage(id = "p0", documentId = "d1", orderIndex = 0, width = 595f, height = 842f, isInfinite = false),
            VirtualPage(id = "p1", documentId = "d1", orderIndex = 1, width = 595f, height = 842f, isInfinite = false),
            VirtualPage(id = "p2", documentId = "d1", orderIndex = 2, width = 595f, height = 842f, isInfinite = false),
        )

        val (afterDelete, deleted) = PageOperations.softDeletePage(pages, "p1", deletedAtMs = 123456L)
        assertTrue(deleted)

        val activeAfter = PageOperations.activeSorted(afterDelete)
        assertEquals(listOf("p0", "p2"), activeAfter.map { it.id })

        val trashed = PageOperations.deletedSorted(afterDelete)
        assertEquals(1, trashed.size)
        assertEquals("p1", trashed[0].id)
        assertEquals(123456L, trashed[0].deletedAt)
        assertEquals(1, trashed[0].orderIndex) // Original position preserved!

        // Restore brings p1 back cleanly to index 1 between p0 and p2
        val afterRestore = PageOperations.restoreSoftDeletedPage(afterDelete, "p1")
        val activeRestored = PageOperations.activeSorted(afterRestore)
        assertEquals(listOf("p0", "p1", "p2"), activeRestored.map { it.id })
        assertTrue(PageOperations.deletedSorted(afterRestore).isEmpty())
    }

    @Test
    fun permanentDeleteRemovesPageRecordAndDiskInkFiles() = runTest {
        val storage = PageStorageManager(tempFolder.newFolder("pages"), compactionDebounceMs = 5_000L)
        try {
            val stroke = StrokeElement(
                id = "s1",
                layerId = "layer_p1",
                toolType = ToolType.PEN,
                colorArgb = 0xFF000000.toInt(),
                widthWorld = 3.5f,
                opacity = 1f,
                points = floatArrayOf(0f, 0f, 50f, 50f),
            )
            storage.compactNow(
                PageSnapshot("p1", listOf(Layer.createDefault("p1")), listOf(stroke)),
            )
            storage.appendWalSync("p1", WalRecord.AddStroke(stroke))

            assertTrue(storage.snapshotFile("p1").exists())
            assertTrue(storage.walFile("p1").exists())

            val pages = listOf(
                VirtualPage(id = "p0", documentId = "d1", orderIndex = 0, isInfinite = false),
                VirtualPage(id = "p1", documentId = "d1", orderIndex = 1, isInfinite = false, isDeleted = true, deletedAt = 99L),
            )
            val remaining = PageOperations.permanentlyRemovePage(pages, "p1")
            assertEquals(listOf("p0"), remaining.map { it.id })

            storage.deletePageFiles("p1")
            assertFalse(storage.snapshotFile("p1").exists())
            assertFalse(storage.walFile("p1").exists())
            assertNotNull(remaining.firstOrNull())
        } finally {
            storage.close()
        }
    }
}
