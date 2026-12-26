package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.floor

/**
 * Uniform spatial hash grid indexing [Element]s ([StrokeElement] and [ShapeElement]) by
 * their world [Element.boundingBox].
 *
 * Uses packed 64-bit `(cx, cy)` cell keys and integer query stamps to avoid object allocations
 * during viewport culling and eraser hit-testing.
 * Pure Kotlin (no Android framework dependencies) so it can be thoroughly unit tested on JVM.
 */
class SpatialGrid(
    val cellSize: Float = 256f,
) {
    private class Entry(
        val element: Element,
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
        insertElement(stroke)
    }

    fun insertElement(element: Element) {
        if (entriesById.containsKey(element.id)) {
            remove(element.id)
        }
        val entry = Entry(element = element, zOrder = nextZOrder++)
        entriesById[element.id] = entry

        val bounds = element.boundingBox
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

    fun remove(elementId: String): Boolean {
        val entry = entriesById.remove(elementId) ?: return false
        val bounds = entry.element.boundingBox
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
            insertElement(strokes[i])
        }
    }

    fun rebuildElements(elements: Collection<Element>) {
        clear()
        for (el in elements) {
            insertElement(el)
        }
    }

    /**
     * Populates [outStrokes] with all [StrokeElement]s whose world bounding box intersects
     * the given rect, sorted in ascending insertion (z) order.
     */
    fun queryRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        outStrokes: MutableList<StrokeElement>,
    ) {
        outStrokes.clear()
        queryEntries(left, top, right, bottom)
        for (i in 0 until scratchEntries.size) {
            val el = scratchEntries[i].element
            if (el is StrokeElement) {
                outStrokes.add(el)
            }
        }
    }

    /**
     * Populates [outElements] with all [Element]s ([StrokeElement] & [ShapeElement]) whose
     * world bounding box intersects the given rect, sorted in ascending insertion (z) order.
     */
    fun queryRectElements(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        outElements: MutableList<Element>,
    ) {
        outElements.clear()
        queryEntries(left, top, right, bottom)
        for (i in 0 until scratchEntries.size) {
            outElements.add(scratchEntries[i].element)
        }
    }

    private fun queryEntries(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) {
        scratchEntries.clear()
        if (entriesById.isEmpty()) return

        val stamp = nextStamp()
        val minCx = cellCoord(left)
        val maxCx = cellCoord(right)
        val minCy = cellCoord(top)
        val maxCy = cellCoord(bottom)

        for (cx in minCx..maxCx) {
            for (cy in minCy..maxCy) {
                val bucket = cells[packCellKey(cx, cy)] ?: continue
                for (i in 0 until bucket.size) {
                    val entry = bucket[i]
                    if (entry.lastQueryStamp == stamp) continue
                    entry.lastQueryStamp = stamp
                    if (entry.element.boundingBox.intersects(left, top, right, bottom)) {
                        scratchEntries.add(entry)
                    }
                }
            }
        }

        if (scratchEntries.size > 1) {
            scratchEntries.sortWith(Z_ORDER_COMPARATOR)
        }
    }

    /**
     * Backwards-compatible hit-test for [StrokeElement]s only.
     */
    fun hitTestStrokes(
        worldX: Float,
        worldY: Float,
        hitRadiusWorld: Float,
        outHits: MutableList<StrokeElement>,
    ) {
        outHits.clear()
        scratchHitElements.clear()
        hitTestElements(
            worldX = worldX,
            worldY = worldY,
            hitRadiusWorld = hitRadiusWorld,
            allowedLayerIds = null,
            highlighterOnly = false,
            outHits = scratchHitElements,
        )
        for (i in 0 until scratchHitElements.size) {
            val el = scratchHitElements[i]
            if (el is StrokeElement) outHits.add(el)
        }
    }

    /**
     * Finds all [Element]s intersected by a circular eraser brush at `(worldX, worldY)` with
     * radius [hitRadiusWorld]. Supports optional [allowedLayerIds] filter (for locked/hidden layers)
     * and [highlighterOnly] filter.
     */
    fun hitTestElements(
        worldX: Float,
        worldY: Float,
        hitRadiusWorld: Float,
        allowedLayerIds: Set<String>? = null,
        highlighterOnly: Boolean = false,
        outHits: MutableList<Element>,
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
                    val element = entry.element
                    if (allowedLayerIds != null && element.layerId !in allowedLayerIds) continue
                    if (highlighterOnly) {
                        if (element !is StrokeElement || element.toolType != ToolType.HIGHLIGHTER) continue
                    }
                    if (!element.boundingBox.intersects(qLeft, qTop, qRight, qBottom)) continue

                    val threshold = r + element.widthWorld * 0.5f
                    val thresholdSq = threshold * threshold
                    val hit = when (element) {
                        is StrokeElement -> isPointNearStroke(worldX, worldY, element.points, thresholdSq)
                        is ShapeElement -> isPointNearShape(worldX, worldY, element, thresholdSq)
                        is com.bodybth.notelab.core.model.TextElement -> element.boundingBox.intersects(qLeft, qTop, qRight, qBottom)
                        // Images and Sticky Notes are protected from accidental eraser sweeps (delete via Lasso or note card)
                        is com.bodybth.notelab.core.model.ImageElement,
                        is com.bodybth.notelab.core.model.StickyNoteElement -> false
                    }
                    if (hit) {
                        outHits.add(element)
                    }
                }
            }
        }
    }

    private val scratchEntries = ArrayList<Entry>(128)
    private val scratchHitElements = ArrayList<Element>(32)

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

        internal fun isPointNearShape(
            px: Float,
            py: Float,
            shape: ShapeElement,
            thresholdSq: Float,
        ): Boolean {
            val subpaths = shape.toPolylineSubpaths(ellipseSegments = 28)
            for (i in subpaths.indices) {
                if (isPointNearStroke(px, py, subpaths[i], thresholdSq)) return true
            }
            return false
        }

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
