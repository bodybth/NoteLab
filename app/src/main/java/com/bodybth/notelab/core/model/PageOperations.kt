package com.bodybth.notelab.core.model

enum class PageInsertPosition {
    BEFORE,
    AFTER,
    LAST,
}

/**
 * Pure-Kotlin non-destructive page list operations.
 * All mutations reindex `orderIndex` cleanly and never touch underlying PDF files.
 */
object PageOperations {

    fun activeSorted(pages: List<VirtualPage>): List<VirtualPage> =
        pages.filterNot { it.isDeleted }.sortedBy { it.orderIndex }

    fun deletedSorted(pages: List<VirtualPage>): List<VirtualPage> =
        pages.filter { it.isDeleted }.sortedByDescending { it.deletedAt ?: 0L }

    fun insertPages(
        activePages: List<VirtualPage>,
        newPages: List<VirtualPage>,
        position: PageInsertPosition,
        anchorPageId: String?,
    ): List<VirtualPage> {
        if (newPages.isEmpty()) return reindex(activePages)
        val sorted = activeSorted(activePages).toMutableList()
        val anchorIdx = anchorPageId?.let { id -> sorted.indexOfFirst { it.id == id } } ?: -1

        val insertIdx = when (position) {
            PageInsertPosition.BEFORE -> if (anchorIdx >= 0) anchorIdx else 0
            PageInsertPosition.AFTER -> if (anchorIdx >= 0) anchorIdx + 1 else sorted.size
            PageInsertPosition.LAST -> sorted.size
        }.coerceIn(0, sorted.size)

        sorted.addAll(insertIdx, newPages)
        return reindex(sorted)
    }

    fun reorderPage(
        activePages: List<VirtualPage>,
        fromIndex: Int,
        toIndex: Int,
    ): List<VirtualPage> {
        val sorted = activeSorted(activePages).toMutableList()
        if (fromIndex !in sorted.indices || toIndex !in sorted.indices || fromIndex == toIndex) {
            return reindex(sorted)
        }
        val moved = sorted.removeAt(fromIndex)
        sorted.add(toIndex, moved)
        return reindex(sorted)
    }

    fun rotatePage(
        activePages: List<VirtualPage>,
        pageId: String,
        deltaDegrees: Int = 90,
    ): List<VirtualPage> = activeSorted(activePages).map { page ->
        if (page.id == pageId) {
            page.copy(rotation = PageGeometry.normalizeRotation(page.rotation + deltaDegrees))
        } else {
            page
        }
    }

    fun duplicatePage(
        activePages: List<VirtualPage>,
        sourcePageId: String,
        newPageId: String,
    ): Pair<List<VirtualPage>, VirtualPage?> {
        val sorted = activeSorted(activePages).toMutableList()
        val idx = sorted.indexOfFirst { it.id == sourcePageId }
        if (idx < 0) return reindex(sorted) to null

        val source = sorted[idx]
        val clone = source.copy(
            id = newPageId,
            isBookmarked = false,
            isDeleted = false,
            deletedAt = null,
        )
        sorted.add(idx + 1, clone)
        val reindexed = reindex(sorted)
        val savedClone = reindexed.firstOrNull { it.id == newPageId }
        return reindexed to savedClone
    }

    /**
     * Soft-deletes [pageId], recording [deletedAtMs] and preserving its original `orderIndex`
     * so restoring from Trash returns it cleanly to its original/nearest valid index.
     * Refuses to delete the last remaining active page in a document.
     */
    fun softDeletePage(
        allPages: List<VirtualPage>,
        pageId: String,
        deletedAtMs: Long = System.currentTimeMillis(),
    ): Pair<List<VirtualPage>, Boolean> {
        val active = activeSorted(allPages)
        if (active.size <= 1) return allPages to false
        if (active.none { it.id == pageId }) return allPages to false

        val updated = allPages.map { p ->
            if (p.id == pageId) p.copy(isDeleted = true, deletedAt = deletedAtMs) else p
        }
        val reindexedActive = reindex(updated.filterNot { it.isDeleted }.sortedBy { it.orderIndex })
        val deleted = updated.filter { it.isDeleted }
        return (reindexedActive + deleted) to true
    }

    /**
     * Restores a soft-deleted page cleanly to its original (or nearest valid) index.
     */
    fun restoreSoftDeletedPage(
        allPages: List<VirtualPage>,
        pageId: String,
    ): List<VirtualPage> {
        val target = allPages.firstOrNull { it.id == pageId } ?: return allPages
        if (!target.isDeleted) return allPages

        val currentActive = activeSorted(allPages).toMutableList()
        val insertIdx = target.orderIndex.coerceIn(0, currentActive.size)
        currentActive.add(insertIdx, target.copy(isDeleted = false, deletedAt = null))

        val reindexedActive = reindex(currentActive)
        val remainingDeleted = allPages.filter { it.isDeleted && it.id != pageId }
        return reindexedActive + remainingDeleted
    }

    fun permanentlyRemovePage(
        allPages: List<VirtualPage>,
        pageId: String,
    ): List<VirtualPage> {
        val remaining = allPages.filterNot { it.id == pageId }
        val active = reindex(remaining.filterNot { it.isDeleted }.sortedBy { it.orderIndex })
        val deleted = remaining.filter { it.isDeleted }
        return active + deleted
    }

    fun toggleBookmark(
        activePages: List<VirtualPage>,
        pageId: String,
    ): List<VirtualPage> = activeSorted(activePages).map { page ->
        if (page.id == pageId) page.copy(isBookmarked = !page.isBookmarked) else page
    }

    fun updateMargins(
        activePages: List<VirtualPage>,
        pageId: String,
        margins: PageMargins,
        applyToAll: Boolean,
    ): List<VirtualPage> = activeSorted(activePages).map { page ->
        if (applyToAll || page.id == pageId) {
            page.copy(margins = margins)
        } else {
            page
        }
    }

    fun updatePageTemplate(
        activePages: List<VirtualPage>,
        pageId: String,
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
    ): List<VirtualPage> = activeSorted(activePages).map { page ->
        if (page.id == pageId && !page.isPdfPage) {
            page.copy(
                templateType = templateType,
                paperTint = paperTint,
                templateSpacing = spacing,
            )
        } else {
            page
        }
    }

    fun reindex(pages: List<VirtualPage>): List<VirtualPage> =
        pages.mapIndexed { idx, page -> page.copy(orderIndex = idx) }
}
