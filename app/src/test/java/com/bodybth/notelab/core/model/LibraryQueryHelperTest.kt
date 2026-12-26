package com.bodybth.notelab.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryQueryHelperTest {

    private val fRoot = Folder(id = "f_root", name = "Level 2", parentFolderId = null, createdAt = 1, updatedAt = 1)
    private val fSub = Folder(id = "f_sub", name = "Thermal Physics", parentFolderId = "f_root", createdAt = 2, updatedAt = 2)
    private val fLeaf = Folder(id = "f_leaf", name = "Lab Reports", parentFolderId = "f_sub", createdAt = 3, updatedAt = 3)
    private val fOther = Folder(id = "f_other", name = "Math", parentFolderId = null, createdAt = 4, updatedAt = 4)
    private val allFolders = listOf(fRoot, fSub, fLeaf, fOther)

    private val tExam = Tag(id = "t_exam", name = "Exam")
    private val tImportant = Tag(id = "t_imp", name = "Important")
    private val allTags = listOf(tExam, tImportant)

    private val d1 = Document(
        id = "d1",
        title = "Carnot Cycle",
        mode = DocumentMode.NOTEBOOK,
        folderId = "f_sub",
        createdAt = 100,
        updatedAt = 500,
        isFavorite = true,
    )
    private val d2 = Document(
        id = "d2",
        title = "Entropy Lecture Slides",
        mode = DocumentMode.PDF,
        folderId = "f_leaf",
        createdAt = 200,
        updatedAt = 300,
        isFavorite = false,
    )
    private val d3 = Document(
        id = "d3",
        title = "Algebra Scratchpad",
        mode = DocumentMode.INFINITE_CANVAS,
        folderId = "f_other",
        createdAt = 300,
        updatedAt = 400,
        isFavorite = false,
    )
    private val allDocs = listOf(d1, d2, d3)
    private val refs = listOf(
        DocumentTagRef("d1", "t_exam"),
        DocumentTagRef("d2", "t_exam"),
        DocumentTagRef("d2", "t_imp"),
    )

    @Test
    fun breadcrumbsBuildRootToLeafOrderAndPreventCycles() {
        val crumbs = LibraryQueryHelper.buildBreadcrumbs(allFolders, "f_leaf")
        assertEquals(listOf("f_root", "f_sub", "f_leaf"), crumbs.map { it.id })

        assertFalse(LibraryQueryHelper.canMoveFolder(allFolders, "f_root", "f_leaf"))
        assertFalse(LibraryQueryHelper.canMoveFolder(allFolders, "f_root", "f_root"))
        assertTrue(LibraryQueryHelper.canMoveFolder(allFolders, "f_leaf", "f_other"))
        assertTrue(LibraryQueryHelper.canMoveFolder(allFolders, "f_leaf", null))
    }

    @Test
    fun filterByFavoritesTagFolderAndSearchAcrossTitleFolderAndTag() {
        val favs = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.Favorites, "", LibrarySortOrder.LAST_MODIFIED,
        )
        assertEquals(listOf("d1"), favs.map { it.id })

        val byTag = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.ByTag("t_exam"), "", LibrarySortOrder.NAME_ASC,
        )
        assertEquals(listOf("d1", "d2"), byTag.map { it.id })

        // Search by folder name ("thermal")
        val searchFolder = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.AllNotes, "thermal", LibrarySortOrder.LAST_MODIFIED,
        )
        assertEquals(listOf("d1"), searchFolder.map { it.id })

        // Search by tag name ("important")
        val searchTag = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.AllNotes, "important", LibrarySortOrder.LAST_MODIFIED,
        )
        assertEquals(listOf("d2"), searchTag.map { it.id })

        // Searching inside a parent folder includes documents in nested subfolders
        val searchSubtree = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.ByFolder("f_root"), "entropy", LibrarySortOrder.LAST_MODIFIED,
        )
        assertEquals(listOf("d2"), searchSubtree.map { it.id })
    }

    @Test
    fun folderAndTagCountsAggregateNestedSubtreesAccurately() {
        val folderCounts = LibraryQueryHelper.folderDocumentCounts(allDocs, allFolders)
        assertEquals(2, folderCounts["f_root"]) // d1 in f_sub + d2 in f_leaf
        assertEquals(2, folderCounts["f_sub"])
        assertEquals(1, folderCounts["f_leaf"])
        assertEquals(1, folderCounts["f_other"])

        val tagCounts = LibraryQueryHelper.tagDocumentCounts(refs)
        assertEquals(2, tagCounts["t_exam"])
        assertEquals(1, tagCounts["t_imp"])
    }

    @Test
    fun sortOrdersRespectLastModifiedNameCreatedAndType() {
        val byMod = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.AllNotes, "", LibrarySortOrder.LAST_MODIFIED,
        )
        assertEquals(listOf("d1", "d3", "d2"), byMod.map { it.id })

        val byName = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.AllNotes, "", LibrarySortOrder.NAME_ASC,
        )
        assertEquals(listOf("d3", "d1", "d2"), byName.map { it.id })

        val byCreated = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.AllNotes, "", LibrarySortOrder.DATE_CREATED,
        )
        assertEquals(listOf("d3", "d2", "d1"), byCreated.map { it.id })

        val byType = LibraryQueryHelper.filterAndSortDocuments(
            allDocs, allFolders, allTags, refs, LibraryFilter.AllNotes, "", LibrarySortOrder.TYPE,
        )
        assertEquals(listOf("d3", "d1", "d2"), byType.map { it.id }) // INFINITE(0), NOTEBOOK(1), PDF(2)
    }
}
