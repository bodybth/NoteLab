package com.bodybth.notelab.core.engine

import kotlin.math.abs

/**
 * A single tile rasterization job queued for the dedicated background tile worker.
 */
data class TileRenderRequest(
    val key: Long,
    val lodIndex: Int,
    val tileX: Int,
    val tileY: Int,
    val priorityDistSq: Float,
    val generation: Long,
)

/**
 * Pure-Kotlin bounded priority queue for background `512×512` tile rasterization.
 *
 * Performance & 3GB RAM Guarantees:
 * - Always polls the tile closest to the viewport center (`min priorityDistSq`).
 * - Immediately cancels/prunes stale off-screen and outdated-LOD requests on every pan/zoom.
 * - Caps pending requests to [maxCapacity] (evicting the farthest tile if full).
 * - Deduplicates keys and avoids re-queueing the currently in-flight tile key.
 */
class TileRenderQueue(
    private val maxCapacity: Int = 48,
) {
    private val pending = ArrayList<TileRenderRequest>(maxCapacity)
    private var inFlightKey: Long? = null
    private var inFlightGeneration: Long = -1L
    private var activeLodIndex: Int = -1
    private var activeMinTx: Int = Int.MIN_VALUE
    private var activeMaxTx: Int = Int.MAX_VALUE
    private var activeMinTy: Int = Int.MIN_VALUE
    private var activeMaxTy: Int = Int.MAX_VALUE
    private var activeCenterTx: Float = 0f
    private var activeCenterTy: Float = 0f

    @Synchronized
    fun size(): Int = pending.size

    @Synchronized
    fun hasPendingOrInFlight(): Boolean = pending.isNotEmpty() || inFlightKey != null

    /**
     * Updates the current viewport tile bounds and LOD, immediately discarding any queued
     * requests that belong to an outdated LOD or have scrolled beyond `1` tile outside
     * the visible viewport, and recomputing center-distance priorities for remaining tiles.
     *
     * Returns the number of stale requests cancelled.
     */
    @Synchronized
    fun updateViewport(
        lodIndex: Int,
        minTx: Int,
        maxTx: Int,
        minTy: Int,
        maxTy: Int,
        centerTx: Float,
        centerTy: Float,
        marginTiles: Int = 1,
    ): Int {
        activeLodIndex = lodIndex
        activeMinTx = minTx - marginTiles
        activeMaxTx = maxTx + marginTiles
        activeMinTy = minTy - marginTiles
        activeMaxTy = maxTy + marginTiles
        activeCenterTx = centerTx
        activeCenterTy = centerTy

        var pruned = 0
        var i = pending.size - 1
        while (i >= 0) {
            val req = pending[i]
            val outOfLod = req.lodIndex != lodIndex
            val outOfBounds = req.tileX < activeMinTx || req.tileX > activeMaxTx ||
                req.tileY < activeMinTy || req.tileY > activeMaxTy
            if (outOfLod || outOfBounds) {
                pending.removeAt(i)
                pruned++
            } else {
                val dx = (req.tileX + 0.5f) - centerTx
                val dy = (req.tileY + 0.5f) - centerTy
                val distSq = dx * dx + dy * dy
                if (abs(distSq - req.priorityDistSq) > 0.01f) {
                    pending[i] = req.copy(priorityDistSq = distSq)
                }
            }
            i--
        }
        return pruned
    }

    /**
     * Enqueues a tile for background rendering if not already queued/in-flight for [generation].
     * Returns true if added or refreshed.
     */
    @Synchronized
    fun enqueue(
        key: Long,
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        centerTx: Float,
        centerTy: Float,
        generation: Long,
    ): Boolean {
        if (inFlightKey == key && inFlightGeneration == generation) {
            return false
        }

        val dx = (tileX + 0.5f) - centerTx
        val dy = (tileY + 0.5f) - centerTy
        val distSq = dx * dx + dy * dy

        for (i in 0 until pending.size) {
            val existing = pending[i]
            if (existing.key == key) {
                if (existing.generation < generation || distSq < existing.priorityDistSq - 0.01f) {
                    pending[i] = TileRenderRequest(key, lodIndex, tileX, tileY, distSq, generation)
                    return true
                }
                return false
            }
        }

        val req = TileRenderRequest(key, lodIndex, tileX, tileY, distSq, generation)
        if (pending.size < maxCapacity) {
            pending.add(req)
            return true
        }

        // Bounded eviction: replace the farthest tile if this new request is closer to viewport center
        var farthestIdx = -1
        var farthestDist = distSq
        for (i in 0 until pending.size) {
            val d = pending[i].priorityDistSq
            if (d > farthestDist) {
                farthestDist = d
                farthestIdx = i
            }
        }
        if (farthestIdx >= 0) {
            pending[farthestIdx] = req
            return true
        }
        return false
    }

    /**
     * Polls the highest-priority (closest to viewport center) pending request and marks it in-flight.
     */
    @Synchronized
    fun pollNext(): TileRenderRequest? {
        if (pending.isEmpty()) return null
        var bestIdx = 0
        var bestDist = pending[0].priorityDistSq
        for (i in 1 until pending.size) {
            val d = pending[i].priorityDistSq
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        val chosen = pending.removeAt(bestIdx)
        inFlightKey = chosen.key
        inFlightGeneration = chosen.generation
        return chosen
    }

    /** Marks the current in-flight job finished. */
    @Synchronized
    fun markCompleted(key: Long) {
        if (inFlightKey == key) {
            inFlightKey = null
            inFlightGeneration = -1L
        }
    }

    /** Checks if a request is still relevant to the active viewport & LOD before writing pixels. */
    @Synchronized
    fun isStillRelevant(request: TileRenderRequest): Boolean {
        if (activeLodIndex < 0) return true
        return request.lodIndex == activeLodIndex &&
            request.tileX in activeMinTx..activeMaxTx &&
            request.tileY in activeMinTy..activeMaxTy
    }

    @Synchronized
    fun clear() {
        pending.clear()
        inFlightKey = null
        inFlightGeneration = -1L
    }
}
