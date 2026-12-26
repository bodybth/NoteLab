package com.bodybth.notelab.core.model

data class Folder(
    val id: String,
    val name: String,
    val parentFolderId: String? = null,
    val colorArgb: Int = 0xFF3B82F6.toInt(),
    val createdAt: Long,
    val updatedAt: Long,
)

data class Tag(
    val id: String,
    val name: String,
    val colorArgb: Int = 0xFF10B981.toInt(),
)

data class DocumentTagRef(
    val documentId: String,
    val tagId: String,
)

enum class LibrarySortOrder {
    LAST_MODIFIED,
    NAME_ASC,
    DATE_CREATED,
    TYPE,
}

enum class LibraryViewMode {
    GRID,
    LIST,
}

sealed class LibraryFilter {
    data object AllNotes : LibraryFilter()
    data object Favorites : LibraryFilter()
    data class ByTag(val tagId: String) : LibraryFilter()
    data class ByFolder(val folderId: String) : LibraryFilter()
}

/**
 * Pure-Kotlin folder tree, breadcrumb, tag-filter, search, and sort helper (JVM unit-testable).
 */
object LibraryQueryHelper {

    fun buildBreadcrumbs(folders: List<Folder>, folderId: String?): List<Folder> {
        if (folderId == null) return emptyList()
        val byId = folders.associateBy { it.id }
        val chain = ArrayList<Folder>()
        val visited = HashSet<String>()
        var current = byId[folderId]
        while (current != null && visited.add(current.id)) {
            chain.add(current)
            current = current.parentFolderId?.let { byId[it] }
        }
        chain.reverse()
        return chain
    }

    fun childFolders(folders: List<Folder>, parentFolderId: String?): List<Folder> =
        folders
            .filter { it.parentFolderId == parentFolderId }
            .sortedBy { it.name.lowercase() }

    fun descendantFolderIds(folders: List<Folder>, rootFolderId: String): Set<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootFolderId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (result.add(id)) {
                for (f in folders) {
                    if (f.parentFolderId == id && !result.contains(f.id)) {
                        queue.addLast(f.id)
                    }
                }
            }
        }
        return result
    }

    fun canMoveFolder(folders: List<Folder>, folderId: String, targetParentId: String?): Boolean {
        if (targetParentId == null) return true
        if (targetParentId == folderId) return false
        return !descendantFolderIds(folders, folderId).contains(targetParentId)
    }

    fun filterAndSortDocuments(
        documents: List<Document>,
        folders: List<Folder>,
        tags: List<Tag>,
        docTagRefs: List<DocumentTagRef>,
        filter: LibraryFilter,
        searchQuery: String,
        sortOrder: LibrarySortOrder,
    ): List<Document> {
        val folderById = folders.associateBy { it.id }
        val tagById = tags.associateBy { it.id }
        val tagIdsByDoc = docTagRefs.groupBy({ it.documentId }, { it.tagId })

        val q = searchQuery.trim().lowercase()

        val filtered = documents.filter { doc ->
            val matchesSection = when (filter) {
                LibraryFilter.AllNotes -> true
                LibraryFilter.Favorites -> doc.isFavorite
                is LibraryFilter.ByTag -> tagIdsByDoc[doc.id]?.contains(filter.tagId) == true
                is LibraryFilter.ByFolder -> {
                    if (q.isNotEmpty()) {
                        // When searching inside a folder, include documents inside nested subfolders too
                        val subtree = descendantFolderIds(folders, filter.folderId)
                        doc.folderId != null && subtree.contains(doc.folderId)
                    } else {
                        doc.folderId == filter.folderId
                    }
                }
            }
            if (!matchesSection) return@filter false

            if (q.isEmpty()) return@filter true

            if (doc.title.lowercase().contains(q)) return@filter true
            val folderName = doc.folderId?.let { folderById[it]?.name?.lowercase() }
            if (folderName != null && folderName.contains(q)) return@filter true
            val docTags = tagIdsByDoc[doc.id].orEmpty().mapNotNull { tagById[it]?.name?.lowercase() }
            docTags.any { it.contains(q) }
        }

        return when (sortOrder) {
            LibrarySortOrder.LAST_MODIFIED -> filtered.sortedByDescending { it.updatedAt }
            LibrarySortOrder.NAME_ASC -> filtered.sortedBy { it.title.lowercase() }
            LibrarySortOrder.DATE_CREATED -> filtered.sortedByDescending { it.createdAt }
            LibrarySortOrder.TYPE -> filtered.sortedWith(
                compareBy<Document> { it.mode.code }.thenByDescending { it.updatedAt },
            )
        }
    }

    fun tagDocumentCounts(docTagRefs: List<DocumentTagRef>): Map<String, Int> =
        docTagRefs.groupingBy { it.tagId }.eachCount()

    fun folderDocumentCounts(documents: List<Document>, folders: List<Folder>): Map<String, Int> {
        val result = HashMap<String, Int>()
        for (folder in folders) {
            val subtree = descendantFolderIds(folders, folder.id)
            result[folder.id] = documents.count { it.folderId != null && subtree.contains(it.folderId) }
        }
        return result
    }
}
