package com.bodybth.notelab.core.pdf.search

import android.content.Context
import android.net.Uri
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException

data class PdfSearchProgress(
    val indexedPages: Int,
    val totalPages: Int,
) {
    val fraction: Float
        get() = if (totalPages <= 0) 0f else (indexedPages.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
}

data class RawPdfPageMatch(
    val pdfPageIndex: Int,
    val content: String,
)

data class PdfSearchMatch(
    val virtualPageIndex: Int,
    val virtualPageId: String,
    val pdfSourcePageIndex: Int,
    val snippet: String,
    val matchCountOnPage: Int,
)

/**
 * Pure-Kotlin FTS query builder, snippet extractor, and virtual-page mapper (unit-testable on JVM).
 */
object PdfSearchHelper {

    /**
     * Converts freeform user input into a safe SQLite FTS4 MATCH expression with prefix matching.
     * Strips FTS control characters so malformed user input never crashes SQLite MATCH queries.
     */
    fun buildFtsQuery(rawInput: String): String {
        val cleaned = rawInput
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" ") { rawToken ->
            val token = rawToken.lowercase()
            if (token.length >= 2) "$token*" else token
        }
    }

    /**
     * Extracts a compact centered snippet around the first occurrence of any query term in [content].
     */
    fun extractSnippet(content: String, rawQuery: String, maxChars: Int = 110): String {
        val normalized = content.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return ""
        val terms = rawQuery.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (terms.isEmpty()) return normalized.take(maxChars)

        val lower = normalized.lowercase()
        var firstIdx = Int.MAX_VALUE
        for (term in terms) {
            val idx = lower.indexOf(term.lowercase())
            if (idx in 0 until firstIdx) {
                firstIdx = idx
            }
        }
        if (firstIdx == Int.MAX_VALUE) {
            return if (normalized.length > maxChars) normalized.take(maxChars - 1) + "…" else normalized
        }

        val lead = (maxChars / 3).coerceAtLeast(16)
        val start = (firstIdx - lead).coerceAtLeast(0)
        val end = (start + maxChars).coerceAtMost(normalized.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < normalized.length) "…" else ""
        return prefix + normalized.substring(start, end).trim() + suffix
    }

    fun countOccurrences(content: String, rawQuery: String): Int {
        val term = rawQuery.trim().lowercase()
        if (term.isEmpty()) return 0
        val lower = content.lowercase()
        var count = 0
        var from = 0
        while (true) {
            val idx = lower.indexOf(term, from)
            if (idx < 0) break
            count++
            from = idx + term.length
        }
        if (count > 0) return count
        // Fallback: count matching individual tokens for multi-word queries
        val tokens = term.split(Regex("\\s+")).filter { it.isNotBlank() }
        var tokenHits = 0
        for (t in tokens) {
            if (lower.contains(t)) tokenHits++
        }
        return tokenHits.coerceAtLeast(1)
    }

    /**
     * Maps raw PDF page hits (indexed by original `pdfPageIndex`) onto the document's live
     * non-deleted [activePages] order, accurately honoring page reordering, duplicates, inserted
     * blank/template pages, and soft-deleted pages.
     */
    fun mapPdfPageMatchesToVirtualPages(
        rawMatches: List<RawPdfPageMatch>,
        activePages: List<VirtualPage>,
        rawQuery: String,
        sourcePdfUri: String? = null,
    ): List<PdfSearchMatch> {
        if (rawMatches.isEmpty() || activePages.isEmpty()) return emptyList()
        val byPdfIndex = rawMatches.associateBy { it.pdfPageIndex }
        val resolved = ArrayList<PdfSearchMatch>(rawMatches.size)

        activePages.forEachIndexed { virtualIdx, page ->
            if (page.isDeleted) return@forEachIndexed
            val pdfIdx = page.pdfSourcePageIndex ?: return@forEachIndexed
            // Only match pages backed by this primary PDF source (skip pages imported from a different PDF)
            if (sourcePdfUri != null && page.pdfSourcePath != null && page.pdfSourcePath != sourcePdfUri) {
                return@forEachIndexed
            }
            val hit = byPdfIndex[pdfIdx] ?: return@forEachIndexed
            resolved.add(
                PdfSearchMatch(
                    virtualPageIndex = virtualIdx,
                    virtualPageId = page.id,
                    pdfSourcePageIndex = pdfIdx,
                    snippet = extractSnippet(hit.content, rawQuery),
                    matchCountOnPage = countOccurrences(hit.content, rawQuery),
                ),
            )
        }
        return resolved
    }
}

/**
 * Storage adapter so FTS indexing & search can be tested cleanly on JVM without Android SQLite.
 */
interface PdfSearchIndexStore {
    suspend fun isIndexed(sourcePdfKey: String): Boolean
    suspend fun clearSource(sourcePdfKey: String)
    suspend fun insertBatch(pages: List<PdfTextPageFtsEntity>)
    suspend fun markIndexed(meta: PdfSearchIndexMetaEntity)
    suspend fun searchRaw(sourcePdfKey: String, ftsQuery: String): List<RawPdfPageMatch>
}

class RoomPdfSearchIndexStore(
    private val dao: PdfSearchDao,
) : PdfSearchIndexStore {
    override suspend fun isIndexed(sourcePdfKey: String): Boolean =
        dao.getMeta(sourcePdfKey) != null

    override suspend fun clearSource(sourcePdfKey: String) {
        dao.deleteFtsBySourceKey(sourcePdfKey)
        dao.deleteMetaBySourceKey(sourcePdfKey)
    }

    override suspend fun insertBatch(pages: List<PdfTextPageFtsEntity>) {
        if (pages.isNotEmpty()) dao.insertPages(pages)
    }

    override suspend fun markIndexed(meta: PdfSearchIndexMetaEntity) {
        dao.upsertMeta(meta)
    }

    override suspend fun searchRaw(sourcePdfKey: String, ftsQuery: String): List<RawPdfPageMatch> =
        dao.searchBySourceKey(sourcePdfKey, ftsQuery).map { RawPdfPageMatch(it.pdfPageIndex, it.content) }
}

/**
 * On-demand, cancellable, low-RAM PDF text search engine.
 * - NEVER loads PDFBox on PDF import or normal viewing.
 * - On first search: streams pages via `MemoryUsageSetting.setupTempFileOnly()` on `Dispatchers.IO`,
 *   writes batches to Room FTS4, and closes `PDDocument` immediately in `finally`.
 * - Subsequent searches query Room FTS4 directly (<30ms, zero PDFBox load).
 */
class PdfSearchEngine(
    context: Context,
    private val store: PdfSearchIndexStore,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInitialized() {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(appContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    suspend fun ensureIndexed(
        documentId: String,
        pdfSourceUri: String,
        onProgress: (PdfSearchProgress) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        if (store.isIndexed(pdfSourceUri)) return@withContext
        ensurePdfBoxInitialized()

        store.clearSource(pdfSourceUri)
        val pdDoc = openSourcePdDocument(pdfSourceUri)
        try {
            val total = pdDoc.numberOfPages
            val stripper = PDFTextStripper()
            val batch = ArrayList<PdfTextPageFtsEntity>(BATCH_SIZE)

            for (pageIdx in 0 until total) {
                currentCoroutineContext().ensureActive()
                stripper.startPage = pageIdx + 1
                stripper.endPage = pageIdx + 1
                val text = runCatching { stripper.getText(pdDoc) }.getOrDefault("").trim()
                if (text.isNotEmpty()) {
                    batch.add(
                        PdfTextPageFtsEntity(
                            documentId = documentId,
                            sourcePdfKey = pdfSourceUri,
                            pdfPageIndex = pageIdx,
                            content = text,
                        ),
                    )
                }
                if (batch.size >= BATCH_SIZE) {
                    store.insertBatch(batch.toList())
                    batch.clear()
                }
                onProgress(PdfSearchProgress(indexedPages = pageIdx + 1, totalPages = total))
            }
            if (batch.isNotEmpty()) {
                store.insertBatch(batch.toList())
                batch.clear()
            }
            store.markIndexed(
                PdfSearchIndexMetaEntity(
                    sourcePdfKey = pdfSourceUri,
                    documentId = documentId,
                    totalPdfPages = total,
                    indexedAt = System.currentTimeMillis(),
                ),
            )
        } finally {
            runCatching { pdDoc.close() }
        }
    }

    suspend fun search(
        documentId: String,
        pdfSourceUri: String,
        rawQuery: String,
        activePages: List<VirtualPage>,
        onIndexProgress: (PdfSearchProgress) -> Unit = {},
    ): List<PdfSearchMatch> = withContext(Dispatchers.IO) {
        val ftsQuery = PdfSearchHelper.buildFtsQuery(rawQuery)
        if (ftsQuery.isEmpty()) return@withContext emptyList()

        ensureIndexed(documentId, pdfSourceUri, onIndexProgress)
        currentCoroutineContext().ensureActive()
        val rawMatches = store.searchRaw(pdfSourceUri, ftsQuery)
        PdfSearchHelper.mapPdfPageMatchesToVirtualPages(
            rawMatches = rawMatches,
            activePages = activePages,
            rawQuery = rawQuery,
            sourcePdfUri = pdfSourceUri,
        )
    }

    private fun openSourcePdDocument(sourceUriOrPath: String): PDDocument {
        val memSetting = MemoryUsageSetting.setupTempFileOnly()
        return if (sourceUriOrPath.startsWith("content://")) {
            val ins = appContext.contentResolver.openInputStream(Uri.parse(sourceUriOrPath))
                ?: throw IOException("Cannot open linked PDF for search.")
            ins.use { PDDocument.load(it, memSetting) }
        } else {
            val file = File(sourceUriOrPath)
            if (!file.exists()) throw IOException("PDF file missing: $sourceUriOrPath")
            FileInputStream(file).use { PDDocument.load(it, memSetting) }
        }
    }

    companion object {
        private const val BATCH_SIZE = 10
    }
}
