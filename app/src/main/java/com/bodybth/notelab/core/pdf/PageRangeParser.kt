package com.bodybth.notelab.core.pdf

sealed class PageRangeResult {
    data class Valid(val zeroBasedIndices: List<Int>) : PageRangeResult()
    data class Invalid(val message: String) : PageRangeResult()
}

/**
 * Pure-Kotlin 1-based page range parser (e.g., `"1-3, 5, 7-8"`) returning deduplicated,
 * order-preserving 0-based page indices validated against [totalPages].
 */
object PageRangeParser {
    fun parse(rawInput: String, totalPages: Int): PageRangeResult {
        if (totalPages <= 0) {
            return PageRangeResult.Invalid("Document has no pages.")
        }
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return PageRangeResult.Invalid("Enter a page range, e.g. 1-3, 5")
        }

        val result = LinkedHashSet<Int>()
        val tokens = trimmed.split(",")
        for (token in tokens) {
            val part = token.trim()
            if (part.isEmpty()) {
                return PageRangeResult.Invalid("Empty entry near comma in \"$rawInput\"")
            }
            if (part.contains("-")) {
                val bounds = part.split("-")
                if (bounds.size != 2) {
                    return PageRangeResult.Invalid("Invalid range \"$part\"")
                }
                val start = bounds[0].trim().toIntOrNull()
                    ?: return PageRangeResult.Invalid("Invalid page number in \"$part\"")
                val end = bounds[1].trim().toIntOrNull()
                    ?: return PageRangeResult.Invalid("Invalid page number in \"$part\"")
                if (start < 1 || end < 1 || start > totalPages || end > totalPages) {
                    return PageRangeResult.Invalid("Pages must be between 1 and $totalPages")
                }
                if (start > end) {
                    return PageRangeResult.Invalid("Range start ($start) exceeds end ($end) in \"$part\"")
                }
                for (p in start..end) {
                    result.add(p - 1)
                }
            } else {
                val pageNum = part.toIntOrNull()
                    ?: return PageRangeResult.Invalid("Invalid page number \"$part\"")
                if (pageNum < 1 || pageNum > totalPages) {
                    return PageRangeResult.Invalid("Page $pageNum is outside 1..$totalPages")
                }
                result.add(pageNum - 1)
            }
        }

        if (result.isEmpty()) {
            return PageRangeResult.Invalid("No pages selected.")
        }
        return PageRangeResult.Valid(result.toList())
    }
}
