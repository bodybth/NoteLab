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

    fun rotatePages(
        activePages: List<VirtualPage>,
        pageIds: Set<String>,
        deltaDegrees: Int = 90,
    ): List<VirtualPage> {
        if (pageIds.isEmpty()) return activeSorted(activePages)
        return activeSorted(activePages).map { page ->
            if (pageIds.contains(page.id)) {
                page.copy(rotation = PageGeometry.normalizeRotation(page.rotation + deltaDegrees))
            } else {
                page
            }
        }
    }

    /**
     * Duplicates every selected page in order (inserting each clone immediately after its source)
     * and returns `(updatedActivePages, listOf(sourcePageId to clonedPageId))`.
     */
    fun duplicatePages(
        activePages: List<VirtualPage>,
        sourcePageIds: Set<String>,
        idGenerator: () -> String,
    ): Pair<List<VirtualPage>, List<Pair<String, String>>> {
        val sorted = activeSorted(activePages)
        if (sourcePageIds.isEmpty()) return reindex(sorted) to emptyList()

        val out = ArrayList<VirtualPage>(sorted.size + sourcePageIds.size)
        val clonePairs = ArrayList<Pair<String, String>>(sourcePageIds.size)
        for (page in sorted) {
            out.add(page)
            if (sourcePageIds.contains(page.id)) {
                val newId = idGenerator()
                val clone = page.copy(
                    id = newId,
                    isBookmarked = false,
                    isDeleted = false,
                    deletedAt = null,
                )
                out.add(clone)
                clonePairs.add(page.id to newId)
            }
        }
        return reindex(out) to clonePairs
    }

    /**
     * Batch soft-delete preserving original `orderIndex` and recording [deletedAtMs].
     * Always enforces that at least 1 active page remains:
     * - If [pageIds] covers every active page and [keepFirstIfAllSelected] is `false`,
     *   returns `blockedAllPages = true` with zero mutations so the UI can prompt clearly.
     * - If [keepFirstIfAllSelected] is `true`, keeps the first active page and soft-deletes the rest.
     */
    fun softDeletePages(
        allPages: List<VirtualPage>,
        pageIds: Set<String>,
        keepFirstIfAllSelected: Boolean = false,
        deletedAtMs: Long = System.currentTimeMillis(),
    ): BatchSoftDeleteResult {
        val active = activeSorted(allPages)
        if (active.size <= 1 || pageIds.isEmpty()) {
            return BatchSoftDeleteResult(
                updatedPages = allPages,
                deletedPageIds = emptyList(),
                blockedAllPages = active.size <= 1 && pageIds.isNotEmpty(),
            )
        }

        val activeIds = active.map { it.id }.toSet()
        val matchingActive = pageIds.intersect(activeIds)
        if (matchingActive.isEmpty()) {
            return BatchSoftDeleteResult(allPages, emptyList(), blockedAllPages = false)
        }

        val effectiveToDelete = if (matchingActive.size >= active.size) {
            if (!keepFirstIfAllSelected) {
                return BatchSoftDeleteResult(allPages, emptyList(), blockedAllPages = true)
            }
            matchingActive - active.first().id
        } else {
            matchingActive
        }

        if (effectiveToDelete.isEmpty()) {
            return BatchSoftDeleteResult(allPages, emptyList(), blockedAllPages = true)
        }

        val updated = allPages.map { p ->
            if (effectiveToDelete.contains(p.id)) {
                p.copy(isDeleted = true, deletedAt = deletedAtMs)
            } else {
                p
            }
        }
        val reindexedActive = reindex(updated.filterNot { it.isDeleted }.sortedBy { it.orderIndex })
        val deleted = updated.filter { it.isDeleted }
        val deletedOrdered = active.filter { effectiveToDelete.contains(it.id) }.map { it.id }
        return BatchSoftDeleteResult(
            updatedPages = reindexedActive + deleted,
            deletedPageIds = deletedOrdered,
            blockedAllPages = false,
        )
    }

    fun restoreSoftDeletedPages(
        allPages: List<VirtualPage>,
        pageIds: List<String>,
    ): List<VirtualPage> {
        if (pageIds.isEmpty()) return allPages
        val targetSet = pageIds.toSet()
        val targetsSorted = allPages
            .filter { it.isDeleted && targetSet.contains(it.id) }
            .sortedBy { it.orderIndex }
        var current = allPages
        for (target in targetsSorted) {
            current = restoreSoftDeletedPage(current, target.id)
        }
        return current
    }

    /**
     * Formats selected page IDs into a compact 1-based range expression (e.g. `"1-3, 5, 7-8"`)
     * suitable for pre-filling the Export dialog's range input.
     */
    fun formatSelectedPageRange(
        activePages: List<VirtualPage>,
        selectedPageIds: Set<String>,
    ): String {
        val sorted = activeSorted(activePages)
        val selectedNumbers = sorted.mapIndexedNotNull { idx, page ->
            if (selectedPageIds.contains(page.id)) idx + 1 else null
        }
        if (selectedNumbers.isEmpty()) return ""

        val ranges = ArrayList<String>()
        var start = selectedNumbers[0]
        var prev = start
        for (i in 1 until selectedNumbers.size) {
            val n = selectedNumbers[i]
            if (n == prev + 1) {
                prev = n
            } else {
                ranges.add(if (start == prev) "$start" else "$start-$prev")
                start = n
                prev = n
            }
        }
        ranges.add(if (start == prev) "$start" else "$start-$prev")
        return ranges.joinToString(", ")
    }
}

data class BatchSoftDeleteResult(
    val updatedPages: List<VirtualPage>,
    val deletedPageIds: List<String>,
    val blockedAllPages: Boolean,
)

/**
 * Pure-Kotlin Document Overview multi-select state (JVM unit-testable).
 */
data class OverviewSelectionState(
    val selectedPageIds: Set<String> = emptySet(),
) {
    val isSelecting: Boolean get() = selectedPageIds.isNotEmpty()
    val count: Int get() = selectedPageIds.size

    fun isAllSelected(visiblePageIds: List<String>): Boolean =
        visiblePageIds.isNotEmpty() && visiblePageIds.all { selectedPageIds.contains(it) }

    fun toggle(pageId: String): OverviewSelectionState =
        if (selectedPageIds.contains(pageId)) {
            copy(selectedPageIds = selectedPageIds - pageId)
        } else {
            copy(selectedPageIds = selectedPageIds + pageId)
        }

    fun selectAll(visiblePageIds: List<String>): OverviewSelectionState =
        copy(selectedPageIds = visiblePageIds.toSet())

    fun deselectAll(): OverviewSelectionState =
        copy(selectedPageIds = emptySet())

    fun toggleSelectAll(visiblePageIds: List<String>): OverviewSelectionState =
        if (isAllSelected(visiblePageIds)) deselectAll() else selectAll(visiblePageIds)

    fun prune(validPageIds: Set<String>): OverviewSelectionState =
        copy(selectedPageIds = selectedPageIds.intersect(validPageIds))
}
