package com.bodybth.notelab.core.storage.backup

import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.storage.PageStorageManager
import com.bodybth.notelab.core.storage.WalRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

class LocalBackupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryBackupStore(
        private val pageStorage: PageStorageManager,
        var folders: MutableList<Folder> = mutableListOf(),
        var tags: MutableList<Tag> = mutableListOf(),
        var documents: MutableList<Document> = mutableListOf(),
        var refs: MutableList<DocumentTagRef> = mutableListOf(),
        var pages: MutableList<VirtualPage> = mutableListOf(),
        var presets: MutableList<PenPreset> = PenPreset.defaults().toMutableList(),
        var settings: UserSettings = UserSettings(),
    ) : BackupDataStoreAdapter {
        override suspend fun flushAllPendingWals() {
            pageStorage.flushAllPendingWals()
        }

        override suspend fun readAllFolders(): List<Folder> = folders.toList()
        override suspend fun readAllTags(): List<Tag> = tags.toList()
        override suspend fun readAllDocuments(): List<Document> = documents.toList()
        override suspend fun readAllDocumentTagRefs(): List<DocumentTagRef> = refs.toList()
        override suspend fun readAllPages(): List<VirtualPage> = pages.toList()
        override suspend fun readPenPresets(): List<PenPreset> = presets.toList()
        override suspend fun readSettings(): UserSettings = settings

        override suspend fun commitReplaceAll(
            folders: List<Folder>,
            tags: List<Tag>,
            documents: List<Document>,
            documentTagRefs: List<DocumentTagRef>,
            pages: List<VirtualPage>,
            penPresets: List<PenPreset>?,
            settings: BackupSettingsPayload?,
        ) {
            this.folders = folders.toMutableList()
            this.tags = tags.toMutableList()
            this.documents = documents.toMutableList()
            this.refs = documentTagRefs.toMutableList()
            this.pages = pages.toMutableList()
            if (penPresets != null) this.presets = penPresets.toMutableList()
            if (settings != null) this.settings = settings.applyTo(this.settings)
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
            this.folders.addAll(folders)
            this.tags.addAll(tags)
            this.documents.addAll(documents)
            this.refs.addAll(documentTagRefs)
            this.pages.addAll(pages)
        }
    }

    @Test
    fun backupAndRestoreRoundTripPreservesFoldersTagsNotebooksAndUncompactedWalStrokes() = runTest {
        val srcPagesDir = tempFolder.newFolder("src_pages")
        val srcPdfsDir = tempFolder.newFolder("src_pdfs")
        val srcStorage = PageStorageManager(srcPagesDir, compactionDebounceMs = 60_000L)

        val dstPagesDir = tempFolder.newFolder("dst_pages")
        val dstPdfsDir = tempFolder.newFolder("dst_pdfs")
        val dstStorage = PageStorageManager(dstPagesDir, compactionDebounceMs = 60_000L)

        try {
            val folder = Folder("f1", "Physics", null, 0xFF3B82F6.toInt(), 10L, 20L)
            val tag = Tag("t1", "Midterm", 0xFF10B981.toInt())
            val doc = Document(
                id = "doc_nb_1",
                title = "Thermodynamics Notebook",
                mode = DocumentMode.NOTEBOOK,
                folderId = "f1",
                createdAt = 100L,
                updatedAt = 200L,
                isFavorite = true,
                defaultTemplateType = PageTemplateType.CORNELL,
                defaultPaperTint = PaperTint.WARM_CREAM,
                defaultTemplateSpacing = TemplateSpacing.NARROW,
            )
            val page = VirtualPage(
                id = "page_nb_1",
                documentId = "doc_nb_1",
                orderIndex = 0,
                width = 595f,
                height = 842f,
                isInfinite = false,
                templateType = PageTemplateType.ISOMETRIC,
                paperTint = PaperTint.SOFT_DARK,
                templateSpacing = TemplateSpacing.MEDIUM,
                isBookmarked = true,
            )
            val stroke1 = StrokeElement(
                id = "s1",
                layerId = Layer.createDefault("page_nb_1").id,
                toolType = ToolType.PEN,
                colorArgb = 0xFFFFFFFF.toInt(),
                widthWorld = 3.5f,
                opacity = 1f,
                points = floatArrayOf(10f, 20f, 30f, 40f, 80f, 95f),
            )
            val strokeWalOnly = StrokeElement(
                id = "s_wal",
                layerId = Layer.createDefault("page_nb_1").id,
                toolType = ToolType.PENCIL,
                colorArgb = 0xFF60A5FA.toInt(),
                widthWorld = 5.0f,
                opacity = 0.85f,
                softness = 0.7f,
                points = floatArrayOf(100f, 120f, 150f, 180f),
            )

            // Write initial snapshot + append a second stroke ONLY to .wal (must be flushed by backup!)
            srcStorage.compactNow(
                PageSnapshot("page_nb_1", listOf(Layer.createDefault("page_nb_1")), listOf(stroke1)),
            )
            srcStorage.appendWalSync("page_nb_1", WalRecord.AddStroke(strokeWalOnly))

            val srcStore = InMemoryBackupStore(
                pageStorage = srcStorage,
                folders = mutableListOf(folder),
                tags = mutableListOf(tag),
                documents = mutableListOf(doc),
                refs = mutableListOf(DocumentTagRef("doc_nb_1", "t1")),
                pages = mutableListOf(page),
            )
            val srcEngine = LocalBackupEngine(srcStore, srcPagesDir, srcPdfsDir, tempFolder.newFolder("stage1"))

            // 1. Create streaming ZIP backup
            val zipBytesOut = ByteArrayOutputStream()
            val backupSummary = srcEngine.createBackupToStream(zipBytesOut, includeCopiedPdfs = true)
            assertEquals(1, backupSummary.documentCount)
            assertEquals(1, backupSummary.pageCount)
            val zipBytes = zipBytesOut.toByteArray()
            assertTrue(zipBytes.size > 100)

            // 2. Inspect archive cleanly before restoring
            val dstStore = InMemoryBackupStore(pageStorage = dstStorage)
            val dstEngine = LocalBackupEngine(dstStore, dstPagesDir, dstPdfsDir, tempFolder.newFolder("stage2"))
            val inspection = dstEngine.inspectBackupFromStream(ByteArrayInputStream(zipBytes))
            assertEquals(BackupManifest.CURRENT_SCHEMA_VERSION, inspection.schemaVersion)
            assertEquals(1, inspection.documentCount)
            assertEquals(1, inspection.folderCount)
            assertEquals(1, inspection.tagCount)

            // 3. Restore (REPLACE_ALL) into clean destination store
            val restoreSummary = dstEngine.restoreBackupFromStream(
                ByteArrayInputStream(zipBytes),
                RestoreMode.REPLACE_ALL,
            )
            assertEquals(1, restoreSummary.documentCount)
            assertEquals(1, dstStore.folders.size)
            assertEquals("Thermodynamics Notebook", dstStore.documents.single().title)
            assertTrue(dstStore.documents.single().isFavorite)
            assertEquals(PageTemplateType.ISOMETRIC, dstStore.pages.single().templateType)
            assertEquals(PaperTint.SOFT_DARK, dstStore.pages.single().paperTint)

            // Verify 100% stroke fidelity including the uncompacted WAL stroke!
            val reloadedSnapshot = dstStorage.loadPage("page_nb_1")
            assertEquals(2, reloadedSnapshot.elements.size)
            val ids = reloadedSnapshot.elements.map { it.id }.toSet()
            assertEquals(setOf("s1", "s_wal"), ids)

            // 4. Restore again in MERGE mode: existing note preserved + merged copy added safely
            dstEngine.restoreBackupFromStream(ByteArrayInputStream(zipBytes), RestoreMode.MERGE)
            assertEquals(2, dstStore.documents.size)
            assertEquals(2, dstStore.pages.size)
            assertEquals(1, dstStore.tags.size) // Matching tag name reused without duplication!
        } finally {
            srcStorage.close()
            dstStorage.close()
        }
    }

    @Test
    fun zipSlipPathTraversalArchiveIsRejectedBeforeTouchingLocalData() = runTest {
        val pagesDir = tempFolder.newFolder("safe_pages")
        val pdfsDir = tempFolder.newFolder("safe_pdfs")
        val storage = PageStorageManager(pagesDir)
        try {
            val maliciousZip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("../../evil.txt"))
                    zos.write("pwned".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()

            val store = InMemoryBackupStore(pageStorage = storage)
            val engine = LocalBackupEngine(store, pagesDir, pdfsDir, tempFolder.newFolder("safe_stage"))

            try {
                engine.inspectBackupFromStream(ByteArrayInputStream(maliciousZip))
                fail("Expected IOException for zip-slip path traversal")
            } catch (expected: IOException) {
                assertTrue(expected.message.orEmpty().contains(".."))
            }

            try {
                engine.restoreBackupFromStream(ByteArrayInputStream(maliciousZip), RestoreMode.REPLACE_ALL)
                fail("Expected IOException during restore for zip-slip entry")
            } catch (expected: IOException) {
                assertTrue(expected.message.orEmpty().contains(".."))
            }
            assertTrue(File(tempFolder.root, "evil.txt").exists().not())
        } finally {
            storage.close()
        }
    }
}
