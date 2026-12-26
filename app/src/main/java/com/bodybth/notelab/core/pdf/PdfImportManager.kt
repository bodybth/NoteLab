package com.bodybth.notelab.core.pdf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.storage.NoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

data class PendingPdfImport(
    val uri: Uri,
    val displayName: String,
    val canPersistUriPermission: Boolean,
    val fromExternalIntent: Boolean = false,
)

/**
 * Handles safe, non-destructive PDF importing, relinking, and multi-source page insertion.
 *
 * STRICT SAFETY RULE: NEVER modifies or deletes the user's original external PDF file.
 */
class PdfImportManager(
    context: Context,
    private val noteRepository: NoteRepository,
    private val pdfController: PdfDocumentController,
    private val internalPdfsDir: File,
) {
    private val appContext = context.applicationContext

    init {
        internalPdfsDir.mkdirs()
    }

    fun inspectIncomingUri(uri: Uri, fromExternalIntent: Boolean): PendingPdfImport {
        val displayName = resolveDisplayName(uri)
            ?.removeSuffix(".pdf")
            ?.removeSuffix(".PDF")
            ?.ifBlank { "Imported PDF" }
            ?: "Imported PDF"

        // ACTION_VIEW / ACTION_SEND URIs generally carry temporary read grants only;
        // check whether takePersistableUriPermission would be supported.
        val canPersist = !fromExternalIntent && uri.scheme == "content"
        return PendingPdfImport(
            uri = uri,
            displayName = displayName,
            canPersistUriPermission = canPersist,
            fromExternalIntent = fromExternalIntent,
        )
    }

    suspend fun importNewPdfDocument(
        uri: Uri,
        title: String,
        requestedMode: PdfImportMode,
        folderId: String? = null,
    ): Result<Document> = withContext(Dispatchers.IO) {
        runCatching {
            val docId = UUID.randomUUID().toString()
            val (sourcePathOrUri, actualMode) = resolveOrCopySource(
                uri = uri,
                requestedMode = requestedMode,
                targetFileName = "$docId.pdf",
            )

            val pageDims = pdfController.inspectPdfPages(sourcePathOrUri)
                ?: throw IOException("Unable to open PDF. The file may be encrypted or corrupted.")
            if (pageDims.isEmpty()) {
                throw IOException("PDF contains zero pages.")
            }

            val virtualPages = pageDims.mapIndexed { idx, (w, h) ->
                VirtualPage(
                    id = UUID.randomUUID().toString(),
                    documentId = docId,
                    orderIndex = idx,
                    width = w.coerceAtLeast(100f),
                    height = h.coerceAtLeast(100f),
                    isInfinite = false,
                    originX = 0f,
                    originY = 0f,
                    rotation = 0,
                    pdfSourcePageIndex = idx,
                    pdfSourcePath = null, // uses Document's primary pdfSourceUri
                )
            }

            noteRepository.createPdfDocument(
                docId = docId,
                title = title.trim().ifBlank { "Imported PDF" },
                pdfSourceUri = sourcePathOrUri,
                importMode = actualMode,
                pages = virtualPages,
                folderId = folderId,
            )
        }
    }

    suspend fun relinkDocumentPdf(
        documentId: String,
        uri: Uri,
        requestedMode: PdfImportMode,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (sourcePathOrUri, actualMode) = resolveOrCopySource(
                uri = uri,
                requestedMode = requestedMode,
                targetFileName = "${documentId}_relinked_${System.currentTimeMillis()}.pdf",
            )
            val accessible = pdfController.verifySourceAccessible(sourcePathOrUri)
            if (!accessible) {
                throw IOException("Selected PDF could not be opened.")
            }
            noteRepository.relinkPdfSource(documentId, sourcePathOrUri, actualMode)
            sourcePathOrUri
        }
    }

    /**
     * Copies an external PDF into internal app storage and builds [VirtualPage] entries for the
     * selected 0-based [selectedIndices] (or all pages if null).
     */
    suspend fun prepareImportedPagesFromAnotherPdf(
        documentId: String,
        uri: Uri,
        pageRangeInput: String?,
    ): Result<List<VirtualPage>> = withContext(Dispatchers.IO) {
        runCatching {
            val extraId = "extra_${UUID.randomUUID()}.pdf"
            val destFile = copyUriToInternalPdf(uri, extraId)
            val dims = pdfController.inspectPdfPages(destFile.absolutePath)
                ?: run {
                    destFile.delete()
                    throw IOException("Could not read selected PDF.")
                }
            if (dims.isEmpty()) {
                destFile.delete()
                throw IOException("Selected PDF has no pages.")
            }

            val indices = if (pageRangeInput.isNullOrBlank()) {
                dims.indices.toList()
            } else {
                when (val parsed = PageRangeParser.parse(pageRangeInput, dims.size)) {
                    is PageRangeResult.Valid -> parsed.zeroBasedIndices
                    is PageRangeResult.Invalid -> {
                        destFile.delete()
                        throw IllegalArgumentException(parsed.message)
                    }
                }
            }

            indices.map { pdfPageIdx ->
                val (w, h) = dims[pdfPageIdx]
                VirtualPage(
                    id = UUID.randomUUID().toString(),
                    documentId = documentId,
                    orderIndex = 0, // caller reindexes via PageOperations.insertPages
                    width = w.coerceAtLeast(100f),
                    height = h.coerceAtLeast(100f),
                    isInfinite = false,
                    pdfSourcePageIndex = pdfPageIdx,
                    pdfSourcePath = destFile.absolutePath,
                )
            }
        }
    }

    suspend fun inspectPageCount(uri: Uri): Int = withContext(Dispatchers.IO) {
        val tempFile = File(appContext.cacheDir, "inspect_${System.currentTimeMillis()}.pdf")
        try {
            copyStreamToFile(uri, tempFile)
            pdfController.inspectPdfPages(tempFile.absolutePath)?.size ?: 0
        } catch (_: Exception) {
            0
        } finally {
            pdfController.closeSource(tempFile.absolutePath)
            tempFile.delete()
        }
    }

    private fun resolveOrCopySource(
        uri: Uri,
        requestedMode: PdfImportMode,
        targetFileName: String,
    ): Pair<String, PdfImportMode> {
        if (requestedMode == PdfImportMode.LINKED_URI && uri.scheme == "content") {
            val persisted = tryTakePersistablePermission(uri)
            if (persisted) {
                return uri.toString() to PdfImportMode.LINKED_URI
            }
        }
        val copied = copyUriToInternalPdf(uri, targetFileName)
        return copied.absolutePath to PdfImportMode.INTERNAL_COPY
    }

    private fun tryTakePersistablePermission(uri: Uri): Boolean {
        return try {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun copyUriToInternalPdf(uri: Uri, targetFileName: String): File {
        internalPdfsDir.mkdirs()
        val destFile = File(internalPdfsDir, targetFileName)
        copyStreamToFile(uri, destFile)
        return destFile
    }

    private fun copyStreamToFile(uri: Uri, destFile: File) {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot read PDF stream from URI")
        input.use { ins ->
            FileOutputStream(destFile, false).use { fos ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = ins.read(buffer)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                }
                fos.flush()
                fos.fd.sync()
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            runCatching {
                appContext.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
