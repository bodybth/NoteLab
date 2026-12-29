package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PageStorageSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeStroke(id: String, layerId: String, offset: Float): StrokeElement = StrokeElement(
        id = id,
        layerId = layerId,
        toolType = ToolType.PEN,
        colorArgb = 0xFF1A1C1E.toInt(),
        widthWorld = 3.5f,
        opacity = 1f,
        points = floatArrayOf(offset, offset, offset + 15f, offset + 25f, offset + 40f, offset + 55f),
    )

    @Test
    fun unloadedPageDuringDebouncedCompactionAbortsWithoutOverwritingSnapshotOrDeletingWal() = runBlocking {
        val pagesDir = tempFolder.newFolder("pages")
        val backupsDir = tempFolder.newFolder("corrupt_backups")
        val storage = PageStorageManager(
            pagesDir = pagesDir,
            compactionDebounceMs = 40L,
            corruptBackupsDir = backupsDir,
        )
        try {
            val pageId = "page_unloaded_test"
            val defaultLayer = Layer.createDefault(pageId)
            val stroke1 = makeStroke("s1", defaultLayer.id, 10f)
            val stroke2 = makeStroke("s2", defaultLayer.id, 100f)

            // 1. Write a real initial snapshot with stroke1
            storage.compactNow(PageSnapshot(pageId, listOf(defaultLayer), listOf(stroke1)))
            assertTrue(storage.snapshotFile(pageId).exists())

            // 2. Append stroke2 to WAL
            storage.appendWalSync(pageId, WalRecord.AddStroke(stroke2))
            assertTrue(storage.walFile(pageId).exists())
            assertTrue(storage.walFile(pageId).length() > 0L)

            // 3. Simulate debounced compaction firing AFTER the page was unloaded (provider returns null)
            storage.scheduleCompaction(pageId) { null }
            delay(150L)

            // 4. Both .nl and .wal MUST still exist untouched, and loading MUST recover BOTH strokes!
            assertTrue("Snapshot .nl must not be deleted", storage.snapshotFile(pageId).exists())
            assertTrue("WAL must NOT be deleted when compaction aborts", storage.walFile(pageId).exists())

            val loaded = storage.loadPageResult(pageId)
            assertTrue("Expected PageLoadResult.Success, got $loaded", loaded is PageLoadResult.Success)
            val success = loaded as PageLoadResult.Success
            assertTrue(success.recoveredFromWal)
            assertEquals(listOf("s1", "s2"), success.snapshot.elements.map { it.id })
        } finally {
            storage.close()
        }
    }

    @Test
    fun immutableSnapshotStressTestHasZeroConcurrentModificationExceptions() = runBlocking {
        val pagesDir = tempFolder.newFolder("pages_concurrent")
        val backupsDir = tempFolder.newFolder("corrupt_backups_concurrent")
        val storage = PageStorageManager(
            pagesDir = pagesDir,
            compactionDebounceMs = 20L,
            corruptBackupsDir = backupsDir,
        )
        try {
            val pageId = "page_concurrent"
            val defaultLayer = Layer.createDefault(pageId)
            val liveMutableMap = LinkedHashMap<String, Element>()
            val liveMutableLayers = mutableListOf(defaultLayer)

            // Simulate rapid Main-Thread mutations interleaved with immutable snapshot captures
            // handed off asynchronously to the single-threaded IO dispatcher.
            for (i in 1..60) {
                val stroke = makeStroke("s_$i", defaultLayer.id, i * 5f)
                liveMutableMap[stroke.id] = stroke
                if (i % 10 == 0) {
                    liveMutableMap.remove("s_${i - 5}")
                }
                // Capture immutable defensive snapshot on the single-writer thread
                val immutableSnapshot = PageSnapshot(
                    pageId = pageId,
                    layers = liveMutableLayers.toList(),
                    elements = liveMutableMap.values.toList(),
                )
                // Immediately mutate the live collections further while IO serializes immutableSnapshot!
                storage.compactNowAsync(immutableSnapshot)
                liveMutableMap["transient_$i"] = makeStroke("transient_$i", defaultLayer.id, i * 9f)
                liveMutableMap.remove("transient_$i")
            }

            // Final authoritative snapshot
            val finalSnapshot = PageSnapshot(
                pageId = pageId,
                layers = liveMutableLayers.toList(),
                elements = liveMutableMap.values.toList(),
            )
            storage.compactNow(finalSnapshot)

            val loaded = storage.loadPageResult(pageId)
            assertTrue(loaded is PageLoadResult.Success)
            val snap = (loaded as PageLoadResult.Success).snapshot
            assertEquals(liveMutableMap.size, snap.elements.size)
            assertEquals(liveMutableMap.keys.toList(), snap.elements.map { it.id })
        } finally {
            storage.close()
        }
    }

    @Test
    fun corruptSnapshotIsQuarantinedBackedUpAndNeverSilentlyOverwritten() = runBlocking {
        val pagesDir = tempFolder.newFolder("pages_corrupt")
        val backupsDir = tempFolder.newFolder("corrupt_backups_test")
        val storage = PageStorageManager(
            pagesDir = pagesDir,
            compactionDebounceMs = 30L,
            corruptBackupsDir = backupsDir,
        )
        try {
            val pageId = "page_corrupt_42"
            val corruptBytes = byteArrayOf(0x01, 0x02, 0x03, 0x7F, 0x55, 0x66, 0x77, 0x42)
            val snapFile = storage.snapshotFile(pageId)
            snapFile.writeBytes(corruptBytes)

            val walBytes = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            storage.walFile(pageId).writeBytes(walBytes)

            // 1. Loading MUST return PageLoadResult.Corrupted (never silently empty Success!)
            val result = storage.loadPageResult(pageId)
            assertTrue("Expected Corrupted result, got $result", result is PageLoadResult.Corrupted)
            val corrupted = result as PageLoadResult.Corrupted
            assertEquals(pageId, corrupted.pageId)
            assertTrue(storage.isPageQuarantined(pageId))

            // 2. Untouched backup copies MUST exist in corrupt_backups/
            val backupFile = File(corrupted.backupPath)
            assertTrue("Backup file must exist in corrupt_backups/", backupFile.exists())
            assertEquals(backupsDir.canonicalPath, backupFile.parentFile?.canonicalPath)
            assertArrayEquals("Backup must match untouched corrupt bytes", corruptBytes, backupFile.readBytes())

            val walBackups = backupsDir.listFiles { _, name -> name.endsWith(".wal.bak") }.orEmpty()
            assertEquals("Expected .wal.bak copy alongside .nl.bak", 1, walBackups.size)
            assertArrayEquals(walBytes, walBackups.first().readBytes())

            // 3. Automatic compaction / flush MUST NOT overwrite the original corrupt file while quarantined!
            storage.compactNow(PageSnapshot(pageId, listOf(Layer.createDefault(pageId)), emptyList()))
            storage.scheduleCompaction(pageId) {
                PageSnapshot(pageId, listOf(Layer.createDefault(pageId)), emptyList())
            }
            storage.flushAllPendingWals()
            delay(80L)
            assertArrayEquals(
                "Original corrupt file must remain untouched until user explicitly acknowledges recovery",
                corruptBytes,
                snapFile.readBytes(),
            )

            // 4. Explicit user recovery ("Start Fresh (Keep Backup)") clears quarantine & keeps backup intact
            val fresh = storage.acknowledgeCorruptPageStartFresh(pageId)
            assertFalse(storage.isPageQuarantined(pageId))
            assertEquals(0, fresh.elements.size)
            assertTrue("Quarantined backup must remain preserved after Start Fresh", backupFile.exists())
            assertArrayEquals(corruptBytes, backupFile.readBytes())

            val reloaded = storage.loadPageResult(pageId)
            assertTrue(reloaded is PageLoadResult.Success)
        } finally {
            storage.close()
        }
    }
}
