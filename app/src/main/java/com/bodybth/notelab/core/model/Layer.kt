package com.bodybth.notelab.core.model

import java.util.UUID

data class Layer(
    val id: String,
    val pageId: String,
    val name: String = DEFAULT_LAYER_NAME,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val opacity: Float = 1f,
    val orderIndex: Int = 0,
) {
    val isEditable: Boolean get() = isVisible && !isLocked

    companion object {
        const val DEFAULT_LAYER_NAME = "Layer 1"
        const val DEFAULT_LAYER_ID_SUFFIX = "_default_layer"
        const val MAX_LAYERS_PER_PAGE = 10

        fun createDefault(pageId: String): Layer = Layer(
            id = "$pageId$DEFAULT_LAYER_ID_SUFFIX",
            pageId = pageId,
            name = DEFAULT_LAYER_NAME,
            isVisible = true,
            isLocked = false,
            opacity = 1f,
            orderIndex = 0,
        )
    }
}

/**
 * Result of an opacity-preserving Layer Merge Down operation.
 */
data class LayerMergeDownResult(
    val nextLayers: List<Layer>,
    val targetLayerId: String,
    val removedElements: List<Element>,
    val addedElements: List<Element>,
)

/**
 * Pure-Kotlin multi-layer management operations capped at [Layer.MAX_LAYERS_PER_PAGE].
 */
object LayerOperations {
    fun normalized(layers: List<Layer>, pageId: String): List<Layer> {
        val base = if (layers.isEmpty()) listOf(Layer.createDefault(pageId)) else layers
        return base.sortedBy { it.orderIndex }.mapIndexed { idx, l -> l.copy(orderIndex = idx) }
    }

    fun addLayer(layers: List<Layer>, pageId: String): Pair<List<Layer>, Layer?> {
        val sorted = normalized(layers, pageId)
        if (sorted.size >= Layer.MAX_LAYERS_PER_PAGE) return sorted to null
        val nextNum = sorted.size + 1
        val created = Layer(
            id = "${pageId}_layer_${UUID.randomUUID().toString().take(8)}",
            pageId = pageId,
            name = "Layer $nextNum",
            isVisible = true,
            isLocked = false,
            opacity = 1f,
            orderIndex = sorted.size,
        )
        return (sorted + created) to created
    }

    fun renameLayer(layers: List<Layer>, layerId: String, newName: String): List<Layer> {
        val cleaned = newName.trim().ifBlank { return layers }
        return layers.map { if (it.id == layerId) it.copy(name = cleaned) else it }
    }

    fun toggleVisibility(layers: List<Layer>, layerId: String): List<Layer> =
        layers.map { if (it.id == layerId) it.copy(isVisible = !it.isVisible) else it }

    fun toggleLock(layers: List<Layer>, layerId: String): List<Layer> =
        layers.map { if (it.id == layerId) it.copy(isLocked = !it.isLocked) else it }

    fun setOpacity(layers: List<Layer>, layerId: String, opacity: Float): List<Layer> =
        layers.map { if (it.id == layerId) it.copy(opacity = opacity.coerceIn(0.05f, 1f)) else it }

    fun moveLayer(layers: List<Layer>, layerId: String, delta: Int, pageId: String): List<Layer> {
        val list = normalized(layers, pageId).toMutableList()
        val idx = list.indexOfFirst { it.id == layerId }
        val target = idx + delta
        if (idx < 0 || target !in list.indices) return list
        val moved = list.removeAt(idx)
        list.add(target, moved)
        return list.mapIndexed { i, l -> l.copy(orderIndex = i) }
    }

    fun deleteLayer(layers: List<Layer>, layerId: String, pageId: String): Pair<List<Layer>, Boolean> {
        val list = normalized(layers, pageId)
        if (list.size <= 1) return list to false
        val remaining = list.filterNot { it.id == layerId }
        if (remaining.size == list.size) return list to false
        return remaining.mapIndexed { i, l -> l.copy(orderIndex = i) } to true
    }

    /**
     * Finds the layer immediately below [layerId] (lower `orderIndex`) for Merge Down.
     */
    fun mergeDownTarget(layers: List<Layer>, layerId: String, pageId: String): Layer? {
        val sorted = normalized(layers, pageId)
        val idx = sorted.indexOfFirst { it.id == layerId }
        return if (idx > 0) sorted[idx - 1] else null
    }

    /**
     * Merges [sourceLayerId] down into the layer immediately below it while baking both layers'
     * effective opacities into their elements so the visual appearance is 100% identical before
     * and after merging (including in Vector PDF Export), and fully reversible via Undo.
     */
    fun mergeDown(
        layers: List<Layer>,
        elements: Collection<Element>,
        sourceLayerId: String,
        pageId: String,
    ): LayerMergeDownResult? {
        val sorted = normalized(layers, pageId)
        val srcIdx = sorted.indexOfFirst { it.id == sourceLayerId }
        if (srcIdx <= 0) return null

        val sourceLayer = sorted[srcIdx]
        val targetLayer = sorted[srcIdx - 1]
        val sourceOpacity = sourceLayer.opacity.coerceIn(0.01f, 1f)
        val targetOpacity = targetLayer.opacity.coerceIn(0.01f, 1f)
        val bakeTargetOpacity = targetOpacity < 0.999f

        val removed = ArrayList<Element>()
        val added = ArrayList<Element>()

        for (el in elements) {
            when (el.layerId) {
                sourceLayer.id -> {
                    removed.add(el)
                    val bakedOpacity = (el.opacity * sourceOpacity).coerceIn(0.01f, 1f)
                    added.add(el.withLayer(targetLayer.id).withOpacity(bakedOpacity))
                }
                targetLayer.id -> {
                    if (bakeTargetOpacity) {
                        removed.add(el)
                        val bakedOpacity = (el.opacity * targetOpacity).coerceIn(0.01f, 1f)
                        added.add(el.withOpacity(bakedOpacity))
                    }
                }
            }
        }

        val nextLayers = sorted
            .filterNot { it.id == sourceLayer.id }
            .mapIndexed { idx, l ->
                val adjusted = if (l.id == targetLayer.id && bakeTargetOpacity) l.copy(opacity = 1f) else l
                adjusted.copy(orderIndex = idx)
            }

        return LayerMergeDownResult(
            nextLayers = nextLayers,
            targetLayerId = targetLayer.id,
            removedElements = removed,
            addedElements = added,
        )
    }
}
