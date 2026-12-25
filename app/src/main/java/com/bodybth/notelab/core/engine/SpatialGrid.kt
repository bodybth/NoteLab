package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StrokeElement
import kotlin.math.floor

/**
 * Uniform spatial hash grid indexing [StrokeElement]s by their world [StrokeElement.boundingBox].
 *
 * Uses packed 64-bit `(cx, cy)` cell keys and integer query stamps to avoid object allocations
 * during viewport culling and stroke-eraser hit-testing.
 * Pure Kotlin (no Android framework dependencies) so it can be thoroughly unit tested on JVM.
 */
class SpatialGrid(
    val cellSize: Float = 256f,
) {
    private class Entry(
        val stroke: StrokeElement,
        val zOrder: Int,
        var lastQueryStamp: Int = 0,
    )

    private val invCellSize: Float = 1f / cellSize
    private val cells = HashMap<Long, ArrayList<Entry>>(256)
    private val entriesById = HashMap<String, Entry>(256)
    private var nextZOrder: Int = 0
    private var queryStamp: Int = 0

    val size: Int
        get() = entriesById.size

    fun insert(stroke: StrokeElement) {
        if (entriesById.containsKey(stroke.id)) {
            remove(stroke.id)
        }
        val entry = Entry(stroke = stroke, zOrder = nextZOrder++)
        entriesById[stroke.id] = entry

        val bounds = stroke.boundingBox
        val minCx = cellCoord(bounds.left)
        val maxCx = cellCoord(bounds.right)
        val minCy = cellCoord(bounds.top)
        val maxCy = cellCoord(bounds.bottom)

        for (cx in minCx..maxCx) {
            for (cy in minCy..maxCy) {
                val key = packCellKey(cx, cy)
                val bucket = cells.getOrPut(key) { ArrayList(4) }
                bucket.add(entry)
            }
        }
    }

    fun remove(strokeId: String): Boolean {
        val entry = entriesById.remove(strokeId) ?: return false
        val bounds = entry.stroke.boundingBox
        val minCx = cellCoord(bounds.left)
        val maxCx = cellCoord(bounds.right)
        val minCy = cellCoord(bounds.top)
        val maxCy = cellCoord(bounds.bottom)

        for (cx in minCx..maxCx) {
            for (cy in minCy..maxCy) {
                val key = packCellKey(cx, cy)
                val bucket = cells[key] ?: continue
                bucket.remove(entry)
                if (bucket.isEmpty()) {
                    cells.remove(key)
                }
            }
        }
        return true
    }

    fun clear() {
        cells.clear()
        entriesById.clear()
        nextZOrder = 0
        queryStamp = 0
    }

    fun rebuild(strokes: List<StrokeElement>) {
        clear()
        for (i in strokes.indices) {
            insert(strokes[i])
        }
    }

    /**
     * Populates [outStrokes] with all strokes whose world bounding box intersects the given rect,
     * sorted in ascending insertion (z) order so overlapping strokes render deterministically.
     */
    fun queryRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        outStrokes: MutableList<StrokeElement>,
    ) {
        outStrokes.clear()
        if (entriesById.isEmpty()) return

        val stamp = nextStamp()
        val minCx = cellCoord(left)
        val maxCx = cellCoord(right)
        val minCy = cellCoord(top)
        val maxCy = cellCoord(bottom)

        // Reuse scratch list to sort by zOrder
        scratchEntries.clear()

        for (cx in minCx..maxCx) {
            for (cy in minCy..maxCy) {
                val bucket = cells[packCellKey(cx, cy)] ?: continue
                for (i in 0 until bucket.size) {
                    val entry = bucket[i]
                    if (entry.lastQueryStamp == stamp) continue
                    entry.lastQueryStamp = stamp
                    if (entry.stroke.boundingBox.intersects(left, top, right, bottom)) {
                        scratchEntries.add(entry)
                    }
                }
            }
        }

        if (scratchEntries.size > 1) {
            scratchEntries.sortWith(Z_ORDER_COMPARATOR)
        }
        for (i in 0 until scratchEntries.size) {
            outStrokes.add(scratchEntries[i].stroke)
        }
    }

    /**
     * Finds all strokes intersected by a circular eraser brush at `(worldX, worldY)` with
     * radius [hitRadiusWorld]. Performs coarse cell + AABB lookup followed by exact
     * point-to-segment squared distance checks.
     */
    fun hitTestStrokes(
        worldX: Float,
        worldY: Float,
        hitRadiusWorld: Float,
        outHits: MutableList<StrokeElement>,
    ) {
        outHits.clear()
        if (entriesById.isEmpty()) return

        val r = hitRadiusWorld.coerceAtLeast(0.5f)
        val qLeft = worldX - r
        val qTop = worldY - r
        val qRight = worldX + r
        val qBottom = worldY + r

        val stamp = nextStamp()
        val minCx = cellCoord(qLeft)
        val maxCx = cellCoord(qRight)
        val minCy = cellCoord(qTop)
        val maxCy = cellCoord(qBottom)

        for (cx in minCx..maxCx) {
            for (cy in minCy..maxCy) {
                val bucket = cells[packCellKey(cx, cy)] ?: continue
                for (i in 0 until bucket.size) {
                    val entry = bucket[i]
                    if (entry.lastQueryStamp == stamp) continue
                    entry.lastQueryStamp = stamp
                    val stroke = entry.stroke
                    if (!stroke.boundingBox.intersects(qLeft, qTop, qRight, qBottom)) continue

                    val threshold = r + stroke.widthWorld * 0.5f
                    if (isPointNearStroke(worldX, worldY, stroke.points, threshold * threshold)) {
                        outHits.add(stroke)
                    }
                }
            }
        }
    }

    private val scratchEntries = ArrayList<Entry>(128)

    private fun cellCoord(worldCoord: Float): Int =
        floor(worldCoord * invCellSize).toInt()

    private fun nextStamp(): Int {
        queryStamp++
        if (queryStamp == Int.MAX_VALUE) {
            for (entry in entriesById.values) {
                entry.lastQueryStamp = 0
            }
            queryStamp = 1
        }
        return queryStamp
    }

    companion object {
        private val Z_ORDER_COMPARATOR = Comparator<Entry> { a, b ->
            a.zOrder.compareTo(b.zOrder)
        }

        private fun packCellKey(cx: Int, cy: Int): Long =
            (cx.toLong() shl 32) or (cy.toLong() and 0xFFFFFFFFL)

        internal fun isPointNearStroke(
            px: Float,
            py: Float,
            points: FloatArray,
            thresholdSq: Float,
        ): Boolean {
            val pointCount = points.size / 2
            if (pointCount <= 0) return false
            if (pointCount == 1) {
                val dx = px - points[0]
                val dy = py - points[1]
                return dx * dx + dy * dy <= thresholdSq
            }
            var ax = points[0]
            var ay = points[1]
            for (i in 1 until pointCount) {
                val bx = points[i * 2]
                val by = points[i * 2 + 1]
                if (pointToSegmentDistanceSq(px, py, ax, ay, bx, by) <= thresholdSq) {
                    return true
                }
                ax = bx
                ay = by
            }
            return false
        }

        internal fun pointToSegmentDistanceSq(
            px: Float,
            py: Float,
            ax: Float,
            ay: Float,
            bx: Float,
            by: Float,
        ): Float {
            val abx = bx - ax
            val aby = by - ay
            val abLenSq = abx * abx + aby * aby
            if (abLenSq <= 1e-6f) {
                val dx = px - ax
                val dy = py - ay
                return dx * dx + dy * dy
            }
            val t = (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0f, 1f)
            val projX = ax + t * abx
            val projY = ay + t * aby
            val dx = px - projX
            val dy = py - projY
            return dx * dx + dy * dy
        }
    }
}
