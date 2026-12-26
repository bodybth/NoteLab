package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.WorldBounds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * App-wide cross-page and cross-document vector clipboard.
 *
 * Stores deep-cloned [Element]s normalized around their union bounding-box center `(0, 0)`,
 * remapping copied `groupId`s to fresh independent group IDs on paste, and tracking
 * [lastCopiedAtMs] to coordinate cleanly with Android's system text clipboard.
 */
object NoteLabClipboard {

    private var normalizedElements: List<Element> = emptyList()

    private val _hasContent = MutableStateFlow(false)
    val hasContent: StateFlow<Boolean> = _hasContent.asStateFlow()

    var lastCopiedAtMs: Long = 0L
        private set

    val itemCount: Int
        get() = normalizedElements.size

    fun copy(elements: List<Element>) {
        if (elements.isEmpty()) return
        val union = WorldBounds.unionAll(elements.map { it.boundingBox })
        val cx = union.centerX
        val cy = union.centerY
        normalizedElements = elements.map { el ->
            el.cloneWithNewId(newId = "clip_${el.id}", targetLayerId = el.layerId)
                .transformed(
                    dx = -cx,
                    dy = -cy,
                    scale = 1f,
                    rotationRad = 0f,
                    pivotX = 0f,
                    pivotY = 0f,
                )
        }
        lastCopiedAtMs = System.currentTimeMillis()
        _hasContent.value = normalizedElements.isNotEmpty()
    }

    fun clear() {
        normalizedElements = emptyList()
        lastCopiedAtMs = 0L
        _hasContent.value = false
    }

    /**
     * Instantiates fresh clones positioned around `(targetCenterX, targetCenterY)` on [targetLayerId],
     * assigning fresh independent group IDs to any grouped items.
     */
    fun createPastedElements(
        targetCenterX: Float,
        targetCenterY: Float,
        targetLayerId: String,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): List<Element> {
        if (normalizedElements.isEmpty()) return emptyList()
        val groupRemap = HashMap<String, String>()
        return normalizedElements.map { el ->
            val remappedGroup = el.groupId?.let { oldGid ->
                groupRemap.getOrPut(oldGid) { "grp_${UUID.randomUUID().toString().take(8)}" }
            }
            el.cloneWithNewId(newId = idGenerator(), targetLayerId = targetLayerId)
                .withGroup(remappedGroup)
                .transformed(
                    dx = targetCenterX,
                    dy = targetCenterY,
                    scale = 1f,
                    rotationRad = 0f,
                    pivotX = 0f,
                    pivotY = 0f,
                )
        }
    }
}
