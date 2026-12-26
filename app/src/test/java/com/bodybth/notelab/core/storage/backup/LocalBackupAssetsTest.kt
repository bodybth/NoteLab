package com.bodybth.notelab.core.storage.backup

import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.ImageElement
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.storage.PageStorageManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LocalBackupAssetsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class SimpleAdapter(
        private val pageStorage: PageStorageManager,
        var documents: MutableList<Document> = mutableListOf(),
        var pages: MutableList<VirtualPage> = mutableListOf(),
    ) : BackupDataStoreAdapter {
        override suspend fun flushAllPendingWals() {
            pageStorage.flushAllPendingWals()
        }

        override suspend fun readAllFolders(): List<Folder> = emptyList()
        override suspend fun readAllTags(): List<Tag> = emptyList()
        override suspend fun readAllDocuments(): List<Document> = documents.toList()
        override suspend fun readAllDocumentTagRefs(): List<DocumentTagRef> = emptyList()
        override suspend fun readAllPages(): List<VirtualPage> = pages.toList()
        override suspend fun readPenPresets(): List<PenPreset> = PenPreset.defaults()
        override suspend fun readSettings(): UserSettings = UserSettings()

        override suspend fun commitReplaceAll(
            folders: List<Folder>,
            tags: List<Tag>,
            documents: List<Document>,
            documentTagRefs: List<DocumentTagRef>,
            pages: List<VirtualPage>,
            penPresets: List<PenPreset>?,
            settings: BackupSettingsPayload?,
        ) {
            this.documents = documents.toMutableList()
            this.pages = pages.toMutableList()
        }

        override suspend fun commitMerge(
            folders: List<Folder>,
            tags: List<Tag>,
            documents: List<Document>,
            documentTagRefs: List<DocumentTagRef>,
            pages: List<VirtualPage>,
            penPresets: List<PenPreset>?,
            settings: BackupSettingsPayload?,
        ) {
            this.documents.addAll(documents)
            this.pages.addAll(pages)
        }
    }

    @Test
    fun backupStreamsImageAssetsAndRestoresInBothMergeAndReplaceModes() = runTest {
        val srcPages = tempFolder.newFolder("src_pages")
        val srcPdfs = tempFolder.newFolder("src_pdfs")
        val srcAssets = tempFolder.newFolder("src_assets")
        val srcStorage = PageStorageManager(srcPages, compactionDebounceMs = 60_000L)

        val dstPages = tempFolder.newFolder("dst_pages")
        val dstPdfs = tempFolder.newFolder("dst_pdfs")
        val dstAssets = tempFolder.newFolder("dst_assets")
        val dstStorage = PageStorageManager(dstPages, compactionDebounceMs = 60_000L)

        try {
            val assetBytes = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x10, 0x20, 0x30, 0x40)
            File(srcAssets, "snip_diagram_1.webp").writeBytes(assetBytes)

            val doc = Document("doc_img", "Circuit Notes", DocumentMode.INFINITE_CANVAS, createdAt = 1L, updatedAt = 2L)
            val page = VirtualPage("page_img", "doc_img", 0, 0f, 0f, isInfinite = true)
            val layer = Layer.createDefault(page.id)
            val imgEl = ImageElement(
                id = "el_img_1",
                layerId = layer.id,
                assetId = "snip_diagram_1",
                x = 10f,
                y = 20f,
                widthWorld = 300f,
                heightWorld = 200f,
            )
            srcStorage.compactNow(PageSnapshot(page.id, listOf(layer), listOf(imgEl)))

            val srcAdapter = SimpleAdapter(srcStorage, mutableListOf(doc), mutableListOf(page))
            val srcEngine = LocalBackupEngine(
                store = srcAdapter,
                pagesDir = srcPages,
                internalPdfsDir = srcPdfs,
                stagingRootDir = tempFolder.newFolder("src_stage"),
                assetsDir = srcAssets,
            )

            val zipBytes = ByteArrayOutputStream().use { out ->
                val result = srcEngine.createBackupToStream(out, includeCopiedPdfs = true)
                assertEquals(1, result.assetFileCount)
                out.toByteArray()
            }

            // Inspect confirms bundledAssetCount == 1
            val dstAdapter = SimpleAdapter(dstStorage)
            val dstEngine = LocalBackupEngine(
                store = dstAdapter,
                pagesDir = dstPages,
                internalPdfsDir = dstPdfs,
                stagingRootDir = tempFolder.newFolder("dst_stage"),
                assetsDir = dstAssets,
            )
            val inspection = dstEngine.inspectBackupFromStream(ByteArrayInputStream(zipBytes))
            assertEquals(1, inspection.bundledAssetCount)

            // Pre-existing local asset must survive MERGE restore (orphan-safe)
            val existingLocalAsset = File(dstAssets, "local_existing.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            dstEngine.restoreBackupFromStream(
                inputStream = ByteArrayInputStream(zipBytes),
                mode = RestoreMode.MERGE,
            )
            assertTrue(existingLocalAsset.exists())
            val mergedAsset = File(dstAssets, "snip_diagram_1.webp")
            assertTrue(mergedAsset.exists())
            assertArrayEquals(assetBytes, mergedAsset.readBytes())

            // REPLACE_ALL swaps assets cleanly
            dstEngine.restoreBackupFromStream(
                inputStream = ByteArrayInputStream(zipBytes),
                mode = RestoreMode.REPLACE_ALL,
            )
            assertFalse(existingLocalAsset.exists())
            assertTrue(File(dstAssets, "snip_diagram_1.webp").exists())
            assertArrayEquals(assetBytes, File(dstAssets, "snip_diagram_1.webp").readBytes())
        } finally {
            srcStorage.close()
            dstStorage.close()
        }
    }

    @Test
    fun backupRestoreRejectsAssetZipSlipAttack() = runTest {
        val maliciousZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"schemaVersion":1,"createdAt":1}""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("assets/../../evil.webp"))
                zos.write("pwn".toByteArray())
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val pages = tempFolder.newFolder("z_pages")
        val pdfs = tempFolder.newFolder("z_pdfs")
        val assets = tempFolder.newFolder("z_assets")
        val storage = PageStorageManager(pages)
        try {
            val engine = LocalBackupEngine(
                store = SimpleAdapter(storage),
                pagesDir = pages,
                internalPdfsDir = pdfs,
                stagingRootDir = tempFolder.newFolder("z_stage"),
                assetsDir = assets,
            )
            try {
                engine.inspectBackupFromStream(ByteArrayInputStream(maliciousZip))
                fail("Expected Zip-Slip IOException for malicious assets path")
            } catch (expected: IOException) {
                assertTrue(expected.message.orEmpty().contains(".."))
            }
        } finally {
            storage.close()
        }
    }
}
