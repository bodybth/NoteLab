package com.bodybth.notelab.core.model

enum class WorkspacePane {
    PRIMARY,
    SECONDARY,
}

/**
 * Lightweight metadata-only handle for an open document tab.
 * Inactive tabs hold ZERO Bitmaps, TileCaches, or PdfRenderer handles (strict tab virtualization).
 */
data class OpenTab(
    val documentId: String,
    val title: String,
    val mode: DocumentMode,
    val lastAccessedAt: Long = System.currentTimeMillis(),
)

data class TabWorkspaceState(
    val tabs: List<OpenTab> = emptyList(),
    val primaryDocId: String? = null,
    val splitEnabled: Boolean = false,
    val secondaryDocId: String? = null,
    val splitRatio: Float = 0.5f,
    val activePane: WorkspacePane = WorkspacePane.PRIMARY,
    val primarySlotId: String = "slot_left",
    val secondarySlotId: String = "slot_right",
    val swapGeneration: Int = 0,
) {
    val activePaneCount: Int
        get() = if (splitEnabled && primaryDocId != null && secondaryDocId != null) 2 else 1

    val focusedDocId: String?
        get() = if (splitEnabled && activePane == WorkspacePane.SECONDARY && secondaryDocId != null) {
            secondaryDocId
        } else {
            primaryDocId
        }
}

data class TabOpenOutcome(
    val state: TabWorkspaceState,
    val evictedDocIds: List<String> = emptyList(),
    val deactivatedDocIds: List<String> = emptyList(),
)

/**
 * Pure-Kotlin Tab Virtualization & Split-Screen state controller (capped at [MAX_OPEN_TABS] tabs).
 */
object TabWorkspaceController {
    const val MAX_OPEN_TABS = 8
    const val MIN_SPLIT_RATIO = 0.30f
    const val MAX_SPLIT_RATIO = 0.70f

    fun openOrFocusTab(
        current: TabWorkspaceState,
        tab: OpenTab,
        nowMs: Long = System.currentTimeMillis(),
        maxTabs: Int = MAX_OPEN_TABS,
    ): TabOpenOutcome {
        val updatedTab = tab.copy(lastAccessedAt = nowMs)
        val existingIdx = current.tabs.indexOfFirst { it.documentId == tab.documentId }
        val mutableTabs = current.tabs.toMutableList()
        if (existingIdx >= 0) {
            mutableTabs[existingIdx] = updatedTab
        } else {
            mutableTabs.add(updatedTab)
        }

        // Enforce cap by evicting least-recently-used INACTIVE tabs (never evict active primary/secondary)
        val evicted = ArrayList<String>()
        val protectedIds = buildSet {
            add(tab.documentId)
            if (current.splitEnabled && current.secondaryDocId != null) add(current.secondaryDocId)
        }
        while (mutableTabs.size > maxTabs) {
            val lruCandidate = mutableTabs
                .filter { it.documentId !in protectedIds }
                .minByOrNull { it.lastAccessedAt }
                ?: break
            mutableTabs.remove(lruCandidate)
            evicted.add(lruCandidate.documentId)
        }

        val deactivated = ArrayList<String>()
        val prevPrimary = current.primaryDocId
        if (prevPrimary != null && prevPrimary != tab.documentId && (!current.splitEnabled || prevPrimary != current.secondaryDocId)) {
            deactivated.add(prevPrimary)
        }

        return TabOpenOutcome(
            state = current.copy(
                tabs = mutableTabs,
                primaryDocId = tab.documentId,
                activePane = WorkspacePane.PRIMARY,
            ),
            evictedDocIds = evicted,
            deactivatedDocIds = deactivated,
        )
    }

    fun closeTab(
        current: TabWorkspaceState,
        documentId: String,
    ): TabOpenOutcome {
        val remaining = current.tabs.filterNot { it.documentId == documentId }
        val deactivated = mutableListOf(documentId)

        var nextPrimary = current.primaryDocId
        var nextSecondary = current.secondaryDocId
        var nextSplit = current.splitEnabled
        var nextActivePane = current.activePane

        if (nextSecondary == documentId) {
            nextSecondary = null
            nextSplit = false
            nextActivePane = WorkspacePane.PRIMARY
        }

        if (nextPrimary == documentId) {
            val replacement = remaining.maxByOrNull { it.lastAccessedAt }
            nextPrimary = replacement?.documentId
            if (nextPrimary == null) {
                nextSplit = false
                nextSecondary = null
            }
        }

        return TabOpenOutcome(
            state = current.copy(
                tabs = remaining,
                primaryDocId = nextPrimary,
                splitEnabled = nextSplit,
                secondaryDocId = nextSecondary,
                activePane = nextActivePane,
            ),
            deactivatedDocIds = deactivated,
        )
    }

    fun enableSplit(
        current: TabWorkspaceState,
        secondaryTab: OpenTab,
        nowMs: Long = System.currentTimeMillis(),
    ): TabWorkspaceState {
        val updatedTabs = if (current.tabs.any { it.documentId == secondaryTab.documentId }) {
            current.tabs.map {
                if (it.documentId == secondaryTab.documentId) secondaryTab.copy(lastAccessedAt = nowMs) else it
            }
        } else {
            (current.tabs + secondaryTab.copy(lastAccessedAt = nowMs)).takeLast(MAX_OPEN_TABS)
        }
        return current.copy(
            tabs = updatedTabs,
            splitEnabled = true,
            secondaryDocId = secondaryTab.documentId,
            activePane = WorkspacePane.SECONDARY,
        )
    }

    fun swapPanes(current: TabWorkspaceState): TabWorkspaceState {
        if (!current.splitEnabled || current.primaryDocId == null || current.secondaryDocId == null) return current
        return current.copy(
            primaryDocId = current.secondaryDocId,
            secondaryDocId = current.primaryDocId,
            primarySlotId = current.secondarySlotId,
            secondarySlotId = current.primarySlotId,
            activePane = if (current.activePane == WorkspacePane.PRIMARY) WorkspacePane.SECONDARY else WorkspacePane.PRIMARY,
            swapGeneration = current.swapGeneration + 1,
        )
    }

    fun closeSplit(current: TabWorkspaceState): TabOpenOutcome {
        val closedSecondary = current.secondaryDocId
        val deactivated = if (closedSecondary != null && closedSecondary != current.primaryDocId) {
            listOf(closedSecondary)
        } else {
            emptyList()
        }
        return TabOpenOutcome(
            state = current.copy(
                splitEnabled = false,
                secondaryDocId = null,
                activePane = WorkspacePane.PRIMARY,
            ),
            deactivatedDocIds = deactivated,
        )
    }

    fun updateSplitRatio(current: TabWorkspaceState, ratio: Float): TabWorkspaceState =
        current.copy(splitRatio = ratio.coerceIn(MIN_SPLIT_RATIO, MAX_SPLIT_RATIO))

    fun updateTabTitle(current: TabWorkspaceState, documentId: String, newTitle: String): TabWorkspaceState =
        current.copy(
            tabs = current.tabs.map { if (it.documentId == documentId) it.copy(title = newTitle) else it },
        )

    fun serializeTabs(tabs: List<OpenTab>): String =
        tabs.joinToString("\n") { t ->
            val safeTitle = t.title.replace("\n", " ").replace("|", "/")
            "${t.documentId}|${t.mode.code}|${t.lastAccessedAt}|$safeTitle"
        }

    fun deserializeTabs(raw: String): List<OpenTab> {
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split('|', limit = 4)
            if (parts.size < 4) return@mapNotNull null
            val id = parts[0].trim()
            val modeCode = parts[1].toIntOrNull() ?: return@mapNotNull null
            val accessed = parts[2].toLongOrNull() ?: 0L
            val title = parts[3]
            if (id.isEmpty()) return@mapNotNull null
            OpenTab(
                documentId = id,
                title = title,
                mode = DocumentMode.fromCode(modeCode),
                lastAccessedAt = accessed,
            )
        }.take(MAX_OPEN_TABS)
    }
}
