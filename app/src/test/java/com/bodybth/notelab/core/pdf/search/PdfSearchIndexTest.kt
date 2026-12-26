package com.bodybth.notelab.core.pdf.search

import com.bodybth.notelab.core.model.VirtualPage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSearchIndexTest {

    private class FakePdfSearchIndexStore : PdfSearchIndexStore {
        private val indexedSources = HashSet<String>()
        private val rows = ArrayList<PdfTextPageFtsEntity>()

        override suspend fun isIndexed(sourcePdfKey: String): Boolean = sourcePdfKey in indexedSources

        override suspend fun clearSource(sourcePdfKey: String) {
            rows.removeAll { it.sourcePdfKey == sourcePdfKey }
            indexedSources.remove(sourcePdfKey)
        }

        override suspend fun insertBatch(pages: List<PdfTextPageFtsEntity>) {
            rows.addAll(pages)
        }

        override suspend fun markIndexed(meta: PdfSearchIndexMetaEntity) {
            indexedSources.add(meta.sourcePdfKey)
        }

        override suspend fun searchRaw(sourcePdfKey: String, ftsQuery: String): List<RawPdfPageMatch> {
            val tokens = ftsQuery.split(' ').map { it.trimEnd('*').lowercase() }.filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return emptyList()
            return rows.filter { row ->
                row.sourcePdfKey == sourcePdfKey &&
                    tokens.all { tok -> row.content.lowercase().contains(tok) }
            }.sortedBy { it.pdfPageIndex }
                .map { RawPdfPageMatch(it.pdfPageIndex, it.content) }
        }
    }

    @Test
    fun ftsQuerySanitizesOperatorsAndSupportsPrefixMatching() {
        assertEquals("carnot* cycle*", PdfSearchHelper.buildFtsQuery("Carnot: cycle!"))
        assertEquals("heat* transfer*", PdfSearchHelper.buildFtsQuery("  heat \"transfer\"  "))
        assertEquals("الطاقة* الحرارية*", PdfSearchHelper.buildFtsQuery("الطاقة الحرارية"))
        assertEquals("", PdfSearchHelper.buildFtsQuery("   !!!   "))
    }

    @Test
    fun extractSnippetAndCountOccurrencesHighlightRelevantContext() {
        val pageText = "Introduction to Thermodynamics. The Carnot cycle defines the maximum efficiency of any heat engine. " +
            "In a reversible Carnot cycle, entropy change is zero."
        assertEquals(2, PdfSearchHelper.countOccurrences(pageText, "Carnot cycle"))
        val snippet = PdfSearchHelper.extractSnippet(pageText, "Carnot", maxChars = 70)
        assertTrue("Snippet should contain search term: $snippet", snippet.contains("Carnot", ignoreCase = true))
        assertTrue("Snippet should stay bounded: ${snippet.length}", snippet.length <= 74)
    }

    @Test
    fun mapsPdfHitsAccuratelyAcrossReorderedDuplicatedTemplateAndDeletedVirtualPages() = runTest {
        val store = FakePdfSearchIndexStore()
        val sourceKey = "/files/pdfs/thermo.pdf"

        store.insertBatch(
            listOf(
                PdfTextPageFtsEntity("doc1", sourceKey, pdfPageIndex = 0, content = "Chapter 1: Zeroth Law and Temperature"),
                PdfTextPageFtsEntity("doc1", sourceKey, pdfPageIndex = 1, content = "Chapter 2: Entropy and Second Law"),
                PdfTextPageFtsEntity("doc1", sourceKey, pdfPageIndex = 2, content = "Chapter 3: Deleted Slide on Entropy"),
            ),
        )
        store.markIndexed(PdfSearchIndexMetaEntity(sourceKey, "doc1", totalPdfPages = 3, indexedAt = 1L))
        assertTrue(store.isIndexed(sourceKey))

        // Virtual pages:
        // [0] inserted blank template page (pdfSourcePageIndex = null)
        // [1] pdf page 1 (reordered ahead of page 0!)
        // [2] pdf page 0
        // [3] duplicate of pdf page 1
        // [4] soft-deleted pdf page 2 (must NOT match!)
        val activePages = listOf(
            VirtualPage("vp_blank", "doc1", 0, 595f, 842f, isInfinite = false, pdfSourcePageIndex = null),
            VirtualPage("vp_p1_a", "doc1", 1, 595f, 842f, isInfinite = false, pdfSourcePageIndex = 1, pdfSourcePath = sourceKey),
            VirtualPage("vp_p0", "doc1", 2, 595f, 842f, isInfinite = false, pdfSourcePageIndex = 0, pdfSourcePath = sourceKey),
            VirtualPage("vp_p1_dup", "doc1", 3, 595f, 842f, isInfinite = false, pdfSourcePageIndex = 1, pdfSourcePath = sourceKey),
            VirtualPage("vp_p2_del", "doc1", 4, 595f, 842f, isInfinite = false, pdfSourcePageIndex = 2, pdfSourcePath = sourceKey, isDeleted = true),
        )

        val ftsQuery = PdfSearchHelper.buildFtsQuery("Entropy")
        val rawHits = store.searchRaw(sourceKey, ftsQuery)
        assertEquals(2, rawHits.size) // PDF pages 1 and 2

        val resolved = PdfSearchHelper.mapPdfPageMatchesToVirtualPages(
            rawMatches = rawHits,
            activePages = activePages,
            rawQuery = "Entropy",
            sourcePdfUri = sourceKey,
        )

        // Should resolve to virtual indices 1 and 3 (skipping blank [0], non-matching [2], and deleted [4])
        assertEquals(2, resolved.size)
        assertEquals(1, resolved[0].virtualPageIndex)
        assertEquals("vp_p1_a", resolved[0].virtualPageId)
        assertEquals(3, resolved[1].virtualPageIndex)
        assertEquals("vp_p1_dup", resolved[1].virtualPageId)
        assertFalse(resolved.any { it.virtualPageId == "vp_p2_del" })
    }
}
