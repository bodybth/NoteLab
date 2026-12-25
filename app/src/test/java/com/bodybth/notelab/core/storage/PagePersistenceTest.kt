package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException

class PagePersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleStroke(
        id: String,
        tool: ToolType = ToolType.PEN,
        points: FloatArray = floatArrayOf(-120.5f, 44.25f, 0f, 0f, 310.75f, -99.5f),
        softness: Float = 0.65f,
    ): StrokeElement = StrokeElement(
        id = id,
        layerId = "page_1_default_layer",
        toolType = tool,
        colorArgb = 0xFF1565C0.toInt(),
        widthWorld = 5.5f,
        opacity = 0.85f,
        softness = softness,
        adaptiveWidth = true,
        points = points,
    )

    @Test
    fun versionedBinaryRoundTripPreservesHeaderAndAllStrokeFields() {
        val s1 = sampleStroke("s1", ToolType.PEN, softness = 0f)
        val s2 = sampleStroke("s2", ToolType.PENCIL, floatArrayOf(1f, 2f, 3f, 4f), softness = 0.8f)
        val s3 = sampleStroke("s3", ToolType.HIGHLIGHTER, floatArrayOf(-10f, -20f), softness = 0f)
        val snapshot = PageSnapshot(
            pageId = "page_1",
            layers = listOf(Layer.createDefault("page_1")),
            elements = listOf(s1, s2, s3),
        )

        val out = ByteArrayOutputStream()
        PageBinarySerializer.writeSnapshot(snapshot, out)
        val bytes = out.toByteArray()

        // Verify magic header "NLAB"
        assertEquals('N'.code.toByte(), bytes[0])
        assertEquals('L'.code.toByte(), bytes[1])
        assertEquals('A'.code.toByte(), bytes[2])
        assertEquals('B'.code.toByte(), bytes[3])

        val restored = PageBinarySerializer.readSnapshot(ByteArrayInputStream(bytes))
        assertEquals(snapshot.pageId, restored.pageId)
        assertEquals(snapshot.layers, restored.layers)
        assertEquals(3, restored.elements.size)
        assertEquals(s1, restored.elements[0])
        assertEquals(s2, restored.elements[1])
        assertEquals(s3, restored.elements[2])
        assertArrayEquals(s1.points, (restored.elements[0] as StrokeElement).points, 0f)
    }

    @Test(expected = IOException::class)
    fun binaryReaderRejectsCorruptMagicHeader() {
        val bad = byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x00, 0x01, 0x01)
        PageBinarySerializer.readSnapshot(ByteArrayInputStream(bad))
    }

    @Test
    fun walCrashRecoveryReplaysUncompactedRecordsAndSurvivesTruncatedTail() = runTest {
        val pagesDir = tempFolder.newFolder("pages")
        val manager = PageStorageManager(pagesDir, compactionDebounceMs = 60_000L)
        val pageId = "crash_test_page"
        try {
            val baseStroke = sampleStroke("base_1")
            manager.compactNow(
                PageSnapshot(
                    pageId = pageId,
                    layers = listOf(Layer.createDefault(pageId)),
                    elements = listOf(baseStroke),
                ),
            )
            assertTrue(manager.snapshotFile(pageId).exists())
            assertFalse(manager.walFile(pageId).exists())

            // Simulate drawing & erasing committed to WAL right before an abrupt Force Stop
            val walStroke1 = sampleStroke("wal_1", ToolType.PENCIL)
            val walStroke2 = sampleStroke("wal_2", ToolType.HIGHLIGHTER)
            manager.appendWalSync(pageId, WalRecord.AddStroke(walStroke1))
            manager.appendWalSync(pageId, WalRecord.AddStroke(walStroke2))
            manager.appendWalSync(pageId, WalRecord.RemoveStrokes(listOf("base_1")))

            // Simulate a mid-write crash leaving truncated garbage bytes at the end of `.wal`
            FileOutputStream(manager.walFile(pageId), true).use { fos ->
                fos.write(byteArrayOf(0x57, 0x41, 0x01, 0x00, 0x00, 0x01, 0x20, 0x7F, 0x33))
            }

            // Re-open with a fresh PageStorageManager (simulating cold restart after Force Stop)
            val recovered = manager.loadPage(pageId)
            assertEquals(listOf("wal_1", "wal_2"), recovered.elements.map { it.id })

            // Atomic compaction merges WAL into `.nl` and deletes `.wal`
            manager.compactNow(recovered)
            assertTrue(manager.snapshotFile(pageId).exists())
            assertFalse(manager.walFile(pageId).exists())
            assertFalse(manager.tempSnapshotFile(pageId).exists())

            val reloadedAfterCompact = manager.loadPage(pageId)
            assertEquals(listOf("wal_1", "wal_2"), reloadedAfterCompact.elements.map { it.id })
        } finally {
            manager.close()
        }
    }
}
