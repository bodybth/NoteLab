package com.bodybth.notelab.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageRangeParserTest {

    @Test
    fun parsesValidRangesSinglePagesAndDeduplicatesInOrder() {
        val result = PageRangeParser.parse("1-3, 5, 7-8, 2", totalPages = 10)
        assertTrue(result is PageRangeResult.Valid)
        val indices = (result as PageRangeResult.Valid).zeroBasedIndices
        assertEquals(listOf(0, 1, 2, 4, 6, 7), indices)
    }

    @Test
    fun rejectsMalformedOutOfBoundsAndReversedRanges() {
        assertTrue(PageRangeParser.parse("", totalPages = 5) is PageRangeResult.Invalid)
        assertTrue(PageRangeParser.parse("0-2", totalPages = 5) is PageRangeResult.Invalid)
        assertTrue(PageRangeParser.parse("1-6", totalPages = 5) is PageRangeResult.Invalid)
        assertTrue(PageRangeParser.parse("4-2", totalPages = 5) is PageRangeResult.Invalid)
        assertTrue(PageRangeParser.parse("1, , 3", totalPages = 5) is PageRangeResult.Invalid)
        assertTrue(PageRangeParser.parse("abc", totalPages = 5) is PageRangeResult.Invalid)
        assertTrue(PageRangeParser.parse("1-2-3", totalPages = 5) is PageRangeResult.Invalid)
    }
}
