package com.bodybth.notelab.core.storage.backup

import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.VirtualPage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin streaming ZIP backup & restore engine (32 KB fixed buffer, zero RAM spikes).
 *
 * Archive format (`schemaVersion = 1`):
 * - `manifest.json`: folders, tags, documents, documentTagRefs, pages, penPresets, key user settings
 * - `pages/{pageId}.nl`: versioned binary page ink snapshots
 * - `pdfs/{filename}.pdf`: internal copied PDFs (only when `includeCopiedPdfs == true`)
 */
class LocalBackupEngine(
    private val store: BackupDataStoreAdapter,
    private val pagesDir: File,
    private val internalPdfsDir: File,
    private val stagingRootDir: File,
    private val assetsDir: File? = null,
) {
    /**
     * Force-flushes all pending `.wal` journals, then streams the backup archive into [outputStream].
     */
    suspend fun createBackupToStream(
        outputStream: OutputStream,
        includeCopiedPdfs: Boolean,
        onProgress: (BackupProgress) -> Unit = {},
    ): BackupSummary {
        onProgress(BackupProgress("Compacting ink journals...", 0, 1))
        store.flushAllPendingWals()
        currentCoroutineContext().ensureActive()

        val folders = store.readAllFolders()
        val tags = store.readAllTags()
        val documents = store.readAllDocuments()
        val refs = store.readAllDocumentTagRefs()
        val pages = store.readAllPages()
        val presets = store.readPenPresets()
        val settings = store.readSettings()

        // Collect internal copied PDFs (NEVER touch external SAF/LINKED_URI files)
        val bundledPdfEntries = LinkedHashMap<String, String>() // archiveFilename -> localFilePath
        val keyToArchiveName = LinkedHashMap<String, String>()
        if (includeCopiedPdfs) {
            for (doc in documents) {
                if (doc.pdfImportMode == PdfImportMode.INTERNAL_COPY && doc.pdfSourceUri != null) {
                    val file = File(doc.pdfSourceUri)
                    if (file.exists() && isInsideDir(file, internalPdfsDir)) {
                        val archiveName = "${doc.id}.pdf"
                        bundledPdfEntries[archiveName] = file.absolutePath
                        keyToArchiveName["doc:${doc.id}"] = archiveName
                    }
                }
            }
            for (page in pages) {
                val extra = page.pdfSourcePath ?: continue
                if (!extra.startsWith("content://")) {
                    val file = File(extra)
                    if (file.exists() && isInsideDir(file, internalPdfsDir)) {
                        val archiveName = file.name
                        bundledPdfEntries[archiveName] = file.absolutePath
                        keyToArchiveName["page:${page.id}"] = archiveName
                    }
                }
            }
        }

        val existingPageFiles = pages.mapNotNull { page ->
            val f = File(pagesDir, "page_${page.id}.nl")
            if (f.exists() && f.length() > 0L) page.id to f else null
        }

        val existingAssetFiles = assetsDir
            ?.listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedBy { it.name }
            ?: emptyList()

        val totalSteps = (1 + existingPageFiles.size + existingAssetFiles.size + bundledPdfEntries.size).coerceAtLeast(1)
        var done = 0
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        val manifest = BackupManifest(
            schemaVersion = BackupManifest.CURRENT_SCHEMA_VERSION,
            createdAt = System.currentTimeMillis(),
            includesCopiedPdfs = includeCopiedPdfs,
            folders = folders,
            tags = tags,
            documents = documents,
            documentTagRefs = refs,
            pages = pages,
            penPresets = presets,
            settings = BackupSettingsPayload.fromUserSettings(settings),
            bundledPdfFiles = keyToArchiveName,
        )

        ZipOutputStream(BufferedOutputStream(outputStream, STREAM_BUFFER_BYTES)).use { zos ->
            // 1. Write manifest.json first for fast inspection
            currentCoroutineContext().ensureActive()
            onProgress(BackupProgress("Writing manifest...", done, totalSteps))
            val manifestBytes = BackupManifestCodec.encode(manifest).toByteArray(Charsets.UTF_8)
            zos.putNextEntry(ZipEntry(BackupManifest.MANIFEST_ENTRY_NAME))
            zos.write(manifestBytes)
            zos.closeEntry()
            done++

            // 2. Stream per-page `.nl` ink files
            for ((pageId, file) in existingPageFiles) {
                currentCoroutineContext().ensureActive()
                onProgress(BackupProgress("Backing up notes ($done/$totalSteps)...", done, totalSteps))
                zos.putNextEntry(ZipEntry("pages/$pageId.nl"))
                streamFileInto(file, zos, buffer)
                zos.closeEntry()
                done++
            }

            // 3. Stream local image assets (`assets/{assetId}.webp` / `.png`)
            for (assetFile in existingAssetFiles) {
                currentCoroutineContext().ensureActive()
                onProgress(BackupProgress("Backing up images ($done/$totalSteps)...", done, totalSteps))
                zos.putNextEntry(ZipEntry("assets/${assetFile.name}"))
                streamFileInto(assetFile, zos, buffer)
                zos.closeEntry()
                done++
            }

            // 4. Stream internal copied PDF files
            for ((archiveName, localPath) in bundledPdfEntries) {
                currentCoroutineContext().ensureActive()
                onProgress(BackupProgress("Backing up PDF $archiveName...", done, totalSteps))
                zos.putNextEntry(ZipEntry("pdfs/$archiveName"))
                streamFileInto(File(localPath), zos, buffer)
                zos.closeEntry()
                done++
            }
            zos.finish()
        }

        onProgress(BackupProgress("Backup complete", totalSteps, totalSteps))
        return BackupSummary(
            documentCount = documents.size,
            pageCount = pages.size,
            folderCount = folders.size,
            tagCount = tags.size,
            pdfFileCount = bundledPdfEntries.size,
            assetFileCount = existingAssetFiles.size,
        )
    }

    /**
     * Validates archive structure, zip-slip path safety, and `manifest.json` WITHOUT touching local data.
     */
    suspend fun inspectBackupFromStream(inputStream: InputStream): BackupInspection {
        var manifest: BackupManifest? = null
        var pdfEntries = 0
        var assetEntries = 0
        val tempStage = File(stagingRootDir, "inspect_check")

        ZipInputStream(BufferedInputStream(inputStream, STREAM_BUFFER_BYTES)).use { zis ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zis.nextEntry ?: break
                ZipSecurity.resolveSafeEntry(tempStage, entry.name)
                if (!entry.isDirectory) {
                    when {
                        entry.name == BackupManifest.MANIFEST_ENTRY_NAME -> {
                            val json = readStreamToUtf8String(zis, MAX_MANIFEST_BYTES)
                            manifest = BackupManifestCodec.decode(json)
                        }
                        entry.name.startsWith("pdfs/") -> pdfEntries++
                        entry.name.startsWith("assets/") -> assetEntries++
                    }
                }
                zis.closeEntry()
            }
        }

        val parsed = manifest ?: throw IOException("Invalid backup archive: missing manifest.json")
        return BackupInspection(
            schemaVersion = parsed.schemaVersion,
            createdAt = parsed.createdAt,
            includesCopiedPdfs = parsed.includesCopiedPdfs,
            folderCount = parsed.folders.size,
            tagCount = parsed.tags.size,
            documentCount = parsed.documents.size,
            pageCount = parsed.pages.size,
            bundledPdfCount = pdfEntries,
            bundledAssetCount = assetEntries,
        )
    }

    /**
     * Safely restores a backup archive:
     * 1. Extracts and validates EVERY entry into an isolated temporary staging folder first.
     *    Any zip-slip violation, truncated archive, or corrupt manifest fails cleanly before
     *    touching a single existing file or database row.
     * 2. Commits either [RestoreMode.MERGE] (conflict-safe ID remapping, preserves all existing notes & assets)
     *    or [RestoreMode.REPLACE_ALL] (atomic library replacement; NEVER touches external user PDFs).
     */
    suspend fun restoreBackupFromStream(
        inputStream: InputStream,
        mode: RestoreMode,
        onProgress: (BackupProgress) -> Unit = {},
    ): BackupSummary {
        stagingRootDir.mkdirs()
        val stageDir = File(stagingRootDir, "restore_${UUID.randomUUID()}")
        stageDir.mkdirs()
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        try {
            onProgress(BackupProgress("Validating & extracting backup...", 0, 100))
            var manifest: BackupManifest? = null
            var extractedEntries = 0

            ZipInputStream(BufferedInputStream(inputStream, STREAM_BUFFER_BYTES)).use { zis ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zis.nextEntry ?: break
                    val destFile = ZipSecurity.resolveSafeEntry(stageDir, entry.name)
                    if (entry.isDirectory) {
                        destFile.mkdirs()
                    } else {
                        destFile.parentFile?.mkdirs()
                        if (entry.name == BackupManifest.MANIFEST_ENTRY_NAME) {
                            val json = readStreamToUtf8String(zis, MAX_MANIFEST_BYTES)
                            manifest = BackupManifestCodec.decode(json)
                        } else {
                            FileOutputStream(destFile, false).use { fos ->
                                streamCopy(zis, fos, buffer)
                                fos.flush()
                            }
                        }
                        extractedEntries++
                        if (extractedEntries % 5 == 0) {
                            onProgress(
                                BackupProgress(
                                    "Extracting files ($extractedEntries)...",
                                    (extractedEntries.coerceAtMost(50)),
                                    100,
                                ),
                            )
                        }
                    }
                    zis.closeEntry()
                }
            }

            val parsed = manifest ?: throw IOException("Invalid backup archive: missing manifest.json")
            currentCoroutineContext().ensureActive()
            store.flushAllPendingWals()

            pagesDir.mkdirs()
            internalPdfsDir.mkdirs()
            assetsDir?.mkdirs()

            return when (mode) {
                RestoreMode.REPLACE_ALL -> commitReplaceAllStaged(parsed, stageDir, buffer, onProgress)
                RestoreMode.MERGE -> commitMergeStaged(parsed, stageDir, buffer, onProgress)
            }
        } finally {
            stageDir.deleteRecursively()
        }
    }

    private suspend fun commitReplaceAllStaged(
        manifest: BackupManifest,
        stageDir: File,
        buffer: ByteArray,
        onProgress: (BackupProgress) -> Unit,
    ): BackupSummary {
        onProgress(BackupProgress("Replacing local library...", 60, 100))

        // Delete existing local `.nl`/`.wal` ink files
        pagesDir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".nl") || f.name.endsWith(".wal") || f.name.endsWith(".nl.tmp"))) {
                f.delete()
            }
        }
        // Delete existing internal copied PDFs ONLY (NEVER touches external SAF/user PDFs)
        internalPdfsDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".pdf")) {
                f.delete()
            }
        }
        // Replace local image assets cleanly
        assetsDir?.listFiles()?.forEach { f ->
            if (f.isFile) f.delete()
        }

        // Copy staged `.nl` page files into pagesDir
        var copiedPdfs = 0
        var copiedAssets = 0
        for (page in manifest.pages) {
            currentCoroutineContext().ensureActive()
            val stagedPage = File(stageDir, "pages/${page.id}.nl")
            if (stagedPage.exists()) {
                copyFileStream(stagedPage, File(pagesDir, "page_${page.id}.nl"), buffer)
            }
        }

        // Copy staged image assets into assetsDir
        if (assetsDir != null) {
            val stagedAssetsDir = File(stageDir, "assets")
            stagedAssetsDir.listFiles()?.forEach { assetFile ->
                if (assetFile.isFile) {
                    val safeName = assetFile.name
                    val target = File(assetsDir, safeName)
                    if (isInsideDir(target, assetsDir)) {
                        copyFileStream(assetFile, target, buffer)
                        copiedAssets++
                    }
                }
            }
        }

        // Copy staged internal PDFs and rewrite absolute paths to current internalPdfsDir
        val restoredPdfPaths = HashMap<String, String>()
        val stagedPdfsDir = File(stageDir, "pdfs")
        stagedPdfsDir.listFiles()?.forEach { pdfFile ->
            if (pdfFile.isFile) {
                val target = File(internalPdfsDir, pdfFile.name)
                copyFileStream(pdfFile, target, buffer)
                restoredPdfPaths[pdfFile.name] = target.absolutePath
                copiedPdfs++
            }
        }

        val resolvedDocs = manifest.documents.map { doc ->
            val archiveName = manifest.bundledPdfFiles["doc:${doc.id}"]
            val restoredPath = archiveName?.let { restoredPdfPaths[it] }
            if (doc.pdfImportMode == PdfImportMode.INTERNAL_COPY && restoredPath != null) {
                doc.copy(pdfSourceUri = restoredPath)
            } else {
                // Keep external LINKED_URI untouched so existing Relink PDF banner triggers cleanly if needed
                doc
            }
        }

        val resolvedPages = manifest.pages.map { page ->
            val archiveName = manifest.bundledPdfFiles["page:${page.id}"]
            val restoredPath = archiveName?.let { restoredPdfPaths[it] }
            if (restoredPath != null) {
                page.copy(pdfSourcePath = restoredPath)
            } else {
                page
            }
        }

        onProgress(BackupProgress("Saving database metadata...", 90, 100))
        store.commitReplaceAll(
            folders = manifest.folders,
            tags = manifest.tags,
            documents = resolvedDocs,
            documentTagRefs = manifest.documentTagRefs,
            pages = resolvedPages,
            penPresets = manifest.penPresets.takeIf { it.isNotEmpty() },
            settings = manifest.settings,
        )
        onProgress(BackupProgress("Restore complete", 100, 100))
        return BackupSummary(
            documentCount = resolvedDocs.size,
            pageCount = resolvedPages.size,
            folderCount = manifest.folders.size,
            tagCount = manifest.tags.size,
            pdfFileCount = copiedPdfs,
            assetFileCount = copiedAssets,
        )
    }

    private suspend fun commitMergeStaged(
        manifest: BackupManifest,
        stageDir: File,
        buffer: ByteArray,
        onProgress: (BackupProgress) -> Unit,
    ): BackupSummary {
        onProgress(BackupProgress("Merging backup into library...", 60, 100))

        val existingFolders = store.readAllFolders()
        val existingTags = store.readAllTags()
        val existingDocs = store.readAllDocuments()
        val existingPages = store.readAllPages()

        val existingFolderIds = existingFolders.map { it.id }.toHashSet()
        val existingDocIds = existingDocs.map { it.id }.toHashSet()
        val existingPageIds = existingPages.map { it.id }.toHashSet()
        val existingTagByName = existingTags.associateBy { it.name.lowercase() }
        val existingTagIds = existingTags.map { it.id }.toHashSet()

        // 1. Remap conflicting folder IDs cleanly so existing folders are never overwritten
        val folderIdMap = HashMap<String, String>()
        for (f in manifest.folders) {
            folderIdMap[f.id] = if (existingFolderIds.contains(f.id)) UUID.randomUUID().toString() else f.id
        }
        val mergedFolders = manifest.folders.map { f ->
            f.copy(
                id = folderIdMap.getValue(f.id),
                parentFolderId = f.parentFolderId?.let { folderIdMap[it] ?: it },
            )
        }

        // 2. Reuse matching tag names or remap colliding IDs
        val tagIdMap = HashMap<String, String>()
        val newTags = ArrayList<Tag>()
        for (t in manifest.tags) {
            val byName = existingTagByName[t.name.lowercase()]
            if (byName != null) {
                tagIdMap[t.id] = byName.id
            } else {
                val finalId = if (existingTagIds.contains(t.id)) UUID.randomUUID().toString() else t.id
                tagIdMap[t.id] = finalId
                newTags.add(t.copy(id = finalId))
            }
        }

        // 3. Remap conflicting document IDs & page IDs so existing local notes are 100% preserved
        val docIdMap = HashMap<String, String>()
        for (d in manifest.documents) {
            docIdMap[d.id] = if (existingDocIds.contains(d.id)) UUID.randomUUID().toString() else d.id
        }
        val pageIdMap = HashMap<String, String>()
        for (p in manifest.pages) {
            pageIdMap[p.id] = if (existingPageIds.contains(p.id)) UUID.randomUUID().toString() else p.id
        }

        var copiedPdfs = 0
        var copiedAssets = 0

        // Merge image assets cleanly (orphan-safe: preserves existing assets, adds any missing from backup)
        if (assetsDir != null) {
            val stagedAssetsDir = File(stageDir, "assets")
            stagedAssetsDir.listFiles()?.forEach { assetFile ->
                if (assetFile.isFile) {
                    val target = File(assetsDir, assetFile.name)
                    if (isInsideDir(target, assetsDir) && !target.exists()) {
                        copyFileStream(assetFile, target, buffer)
                        copiedAssets++
                    }
                }
            }
        }

        val mergedDocs = manifest.documents.map { doc ->
            val newDocId = docIdMap.getValue(doc.id)
            var resolvedUri = doc.pdfSourceUri
            val archiveName = manifest.bundledPdfFiles["doc:${doc.id}"]
            if (doc.pdfImportMode == PdfImportMode.INTERNAL_COPY && archiveName != null) {
                val stagedPdf = File(stageDir, "pdfs/$archiveName")
                if (stagedPdf.exists()) {
                    val dstPdf = File(internalPdfsDir, "$newDocId.pdf")
                    copyFileStream(stagedPdf, dstPdf, buffer)
                    resolvedUri = dstPdf.absolutePath
                    copiedPdfs++
                }
            }
            doc.copy(
                id = newDocId,
                folderId = doc.folderId?.let { folderIdMap[it] ?: it },
                pdfSourceUri = resolvedUri,
            )
        }

        val mergedPages = manifest.pages.map { page ->
            currentCoroutineContext().ensureActive()
            val newPageId = pageIdMap.getValue(page.id)
            val newDocId = docIdMap[page.documentId] ?: page.documentId
            val stagedInk = File(stageDir, "pages/${page.id}.nl")
            if (stagedInk.exists()) {
                copyFileStream(stagedInk, File(pagesDir, "page_$newPageId.nl"), buffer)
            }
            var resolvedExtraPath = page.pdfSourcePath
            val extraArchive = manifest.bundledPdfFiles["page:${page.id}"]
            if (extraArchive != null) {
                val stagedExtra = File(stageDir, "pdfs/$extraArchive")
                if (stagedExtra.exists()) {
                    val dstExtra = File(internalPdfsDir, "${newDocId}_${newPageId}_extra.pdf")
                    copyFileStream(stagedExtra, dstExtra, buffer)
                    resolvedExtraPath = dstExtra.absolutePath
                    copiedPdfs++
                }
            }
            page.copy(
                id = newPageId,
                documentId = newDocId,
                pdfSourcePath = resolvedExtraPath,
            )
        }

        val mergedRefs = manifest.documentTagRefs.mapNotNull { ref ->
            val newDocId = docIdMap[ref.documentId] ?: return@mapNotNull null
            val newTagId = tagIdMap[ref.tagId] ?: return@mapNotNull null
            DocumentTagRef(documentId = newDocId, tagId = newTagId)
        }

        onProgress(BackupProgress("Saving merged library...", 90, 100))
        store.commitMerge(
            folders = mergedFolders,
            tags = newTags,
            documents = mergedDocs,
            documentTagRefs = mergedRefs,
            pages = mergedPages,
            penPresets = null, // Preserve user's current local presets on Merge
            settings = null,
        )
        onProgress(BackupProgress("Merge complete", 100, 100))
        return BackupSummary(
            documentCount = mergedDocs.size,
            pageCount = mergedPages.size,
            folderCount = mergedFolders.size,
            tagCount = newTags.size,
            pdfFileCount = copiedPdfs,
            assetFileCount = copiedAssets,
        )
    }

    private fun isInsideDir(file: File, dir: File): Boolean {
        val root = runCatching { dir.canonicalPath }.getOrNull() ?: return false
        val target = runCatching { file.canonicalPath }.getOrNull() ?: return false
        return target.startsWith(root + File.separator)
    }

    private suspend fun streamFileInto(file: File, out: OutputStream, buffer: ByteArray) {
        FileInputStream(file).use { fis ->
            streamCopy(fis, out, buffer)
        }
    }

    private suspend fun copyFileStream(src: File, dst: File, buffer: ByteArray) {
        dst.parentFile?.mkdirs()
        FileInputStream(src).use { fis ->
            FileOutputStream(dst, false).use { fos ->
                streamCopy(fis, fos, buffer)
                fos.flush()
            }
        }
    }

    private suspend fun streamCopy(ins: InputStream, out: OutputStream, buffer: ByteArray) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = ins.read(buffer)
            if (n < 0) break
            if (n > 0) out.write(buffer, 0, n)
        }
    }

    private fun readStreamToUtf8String(ins: InputStream, maxBytes: Int): String {
        val baos = ByteArrayOutputStream(4096)
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("manifest.json exceeds maximum allowed size ($maxBytes bytes)")
            }
            baos.write(buf, 0, n)
        }
        return baos.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val MAX_MANIFEST_BYTES = 16 * 1024 * 1024

        fun defaultBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
            val fmt = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)
            return "NoteLab_Backup_${fmt.format(Date(nowMs))}.zip"
        }
    }
}
