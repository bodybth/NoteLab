package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * Pure-Kotlin Lasso freehand selection & transform controller.
 *
 * Manages:
 * - Freehand polygon capture & ray-casting hit-testing against unlocked visible elements
 * - Selection bounding box + 4 corner scale handles + top rotation handle
 * - Smooth 60 FPS live preview transform (`translateX`, `translateY`, `scale`, `rotationRad`)
 *   without touching static tiles until commit
 */
class LassoController {

    enum class DragHandle {
        NONE,
        MOVE_BODY,
        SCALE_TL,
        SCALE_TR,
        SCALE_BL,
        SCALE_BR,
        ROTATE_TOP,
    }

    // Active freehand loop points in page/world coordinates (pre-allocated growable array)
    var loopPoints = FloatArray(512)
        private set
    var loopPointCount: Int = 0
        private set
    var isDrawingLoop: Boolean = false
        private set

    // Active selection state
    var selectedPageId: String? = null
        private set
    val selectedIds = LinkedHashSet<String>()
    var originalElements: List<Element> = emptyList()
        private set
    var baseBounds: WorldBounds = WorldBounds.EMPTY
        private set

    // Live transform deltas relative to baseBounds center
    var translateX: Float = 0f
        private set
    var translateY: Float = 0f
        private set
    var scale: Float = 1f
        private set
    var rotationRad: Float = 0f
        private set

    var activeHandle: DragHandle = DragHandle.NONE
        private set

    private var dragStartWorldX: Float = 0f
    private var dragStartWorldY: Float = 0f
    private var initialDistFromPivot: Float = 1f
    private var initialAngleFromPivot: Float = 0f

    val hasSelection: Boolean
        get() = selectedIds.isNotEmpty()

    val isTransforming: Boolean
        get() = activeHandle != DragHandle.NONE

    val currentBounds: WorldBounds
        get() {
            if (!hasSelection) return WorldBounds.EMPTY
            val halfW = baseBounds.width * 0.5f * scale
            val halfH = baseBounds.height * 0.5f * scale
            val cx = baseBounds.centerX + translateX
            val cy = baseBounds.centerY + translateY
            return WorldBounds(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        }

    fun beginLoop(worldX: Float, worldY: Float, pageId: String) {
        clearSelection()
        selectedPageId = pageId
        isDrawingLoop = true
        loopPointCount = 0
        appendLoopPoint(worldX, worldY)
    }

    fun appendLoopPoint(worldX: Float, worldY: Float) {
        if (!isDrawingLoop) return
        if (loopPointCount > 0) {
            val lx = loopPoints[(loopPointCount - 1) * 2]
            val ly = loopPoints[(loopPointCount - 1) * 2 + 1]
            val dx = worldX - lx
            val dy = worldY - ly
            if (dx * dx + dy * dy < 4f) return
        }
        val needed = (loopPointCount + 1) * 2
        if (needed > loopPoints.size) {
            loopPoints = loopPoints.copyOf(loopPoints.size * 2)
        }
        loopPoints[loopPointCount * 2] = worldX
        loopPoints[loopPointCount * 2 + 1] = worldY
        loopPointCount++
    }

    /**
     * Closes the freehand loop and selects all [candidates] on [allowedLayerIds] that intersect
     * or lie inside the polygon.
     */
    fun finishLoopAndSelect(
        pageId: String,
        candidates: List<Element>,
        allowedLayerIds: Set<String>,
    ): List<Element> {
        isDrawingLoop = false
        if (loopPointCount < 3) {
            loopPointCount = 0
            clearSelection()
            return emptyList()
        }
        val selected = selectElementsInPolygon(
            polygonPoints = loopPoints,
            polygonPointCount = loopPointCount,
            candidates = candidates,
            allowedLayerIds = allowedLayerIds,
        )
        loopPointCount = 0
        if (selected.isEmpty()) {
            clearSelection()
        } else {
            setSelection(pageId, selected)
        }
        return selected
    }

    fun setSelection(pageId: String, elements: List<Element>) {
        selectedPageId = pageId
        selectedIds.clear()
        for (el in elements) selectedIds.add(el.id)
        originalElements = elements
        baseBounds = if (elements.isEmpty()) WorldBounds.EMPTY else WorldBounds.unionAll(elements.map { it.boundingBox })
        resetTransform()
    }

    fun clearSelection() {
        isDrawingLoop = false
        loopPointCount = 0
        selectedPageId = null
        selectedIds.clear()
        originalElements = emptyList()
        baseBounds = WorldBounds.EMPTY
        resetTransform()
    }

    fun resetTransform() {
        translateX = 0f
        translateY = 0f
        scale = 1f
        rotationRad = 0f
        activeHandle = DragHandle.NONE
    }

    /**
     * Hit-tests the current selection box and its 5 handles (4 corners + top rotation knob).
     */
    fun hitTestHandle(worldX: Float, worldY: Float, handleRadiusWorld: Float): DragHandle {
        if (!hasSelection) return DragHandle.NONE
        val b = currentBounds
        val rotHandleY = b.top - handleRadiusWorld * 2.2f
        val rotHandleX = b.centerX

        if (dist(worldX, worldY, rotHandleX, rotHandleY) <= handleRadiusWorld * 1.45f) {
            return DragHandle.ROTATE_TOP
        }
        if (dist(worldX, worldY, b.left, b.top) <= handleRadiusWorld * 1.35f) return DragHandle.SCALE_TL
        if (dist(worldX, worldY, b.right, b.top) <= handleRadiusWorld * 1.35f) return DragHandle.SCALE_TR
        if (dist(worldX, worldY, b.left, b.bottom) <= handleRadiusWorld * 1.35f) return DragHandle.SCALE_BL
        if (dist(worldX, worldY, b.right, b.bottom) <= handleRadiusWorld * 1.35f) return DragHandle.SCALE_BR

        val pad = handleRadiusWorld * 0.4f
        if (worldX in (b.left - pad)..(b.right + pad) && worldY in (b.top - pad)..(b.bottom + pad)) {
            return DragHandle.MOVE_BODY
        }
        return DragHandle.NONE
    }

    fun beginTransform(handle: DragHandle, worldX: Float, worldY: Float) {
        activeHandle = handle
        dragStartWorldX = worldX
        dragStartWorldY = worldY
        val pivotX = baseBounds.centerX + translateX
        val pivotY = baseBounds.centerY + translateY
        initialDistFromPivot = dist(worldX, worldY, pivotX, pivotY).coerceAtLeast(8f)
        initialAngleFromPivot = atan2((worldY - pivotY).toDouble(), (worldX - pivotX).toDouble()).toFloat()
    }

    fun updateTransform(worldX: Float, worldY: Float) {
        val pivotX = baseBounds.centerX + translateX
        val pivotY = baseBounds.centerY + translateY
        when (activeHandle) {
            DragHandle.MOVE_BODY -> {
                translateX = worldX - dragStartWorldX
                translateY = worldY - dragStartWorldY
            }
            DragHandle.SCALE_TL, DragHandle.SCALE_TR, DragHandle.SCALE_BL, DragHandle.SCALE_BR -> {
                val curDist = dist(worldX, worldY, pivotX, pivotY).coerceAtLeast(4f)
                scale = (curDist / initialDistFromPivot).coerceIn(0.2f, 6.0f)
            }
            DragHandle.ROTATE_TOP -> {
                val curAngle = atan2((worldY - pivotY).toDouble(), (worldX - pivotX).toDouble()).toFloat()
                val rawDelta = curAngle - initialAngleFromPivot
                // Gentle +/- 6 degree snap at 0 / 90 / 180 / 270 degrees
                val deg = Math.toDegrees(rawDelta.toDouble()).toFloat()
                val nearest90 = round(deg / 90f) * 90f
                val snappedDeg = if (abs(deg - nearest90) <= 6f) nearest90 else deg
                rotationRad = Math.toRadians(snappedDeg.toDouble()).toFloat()
            }
            DragHandle.NONE -> Unit
        }
    }

    fun hasPendingTransform(): Boolean =
        abs(translateX) > 0.25f || abs(translateY) > 0.25f || abs(scale - 1f) > 0.005f || abs(rotationRad) > 0.005f

    /**
     * Bakes the current live transform into a new list of transformed [Element]s.
     */
    fun commitTransformedElements(): List<Element> {
        val pivotX = baseBounds.centerX
        val pivotY = baseBounds.centerY
        val result = originalElements.map { el ->
            el.transformed(
                dx = translateX,
                dy = translateY,
                scale = scale,
                rotationRad = rotationRad,
                pivotX = pivotX,
                pivotY = pivotY,
            )
        }
        originalElements = result
        baseBounds = if (result.isEmpty()) WorldBounds.EMPTY else WorldBounds.unionAll(result.map { it.boundingBox })
        resetTransform()
        return result
    }

    companion object {
        fun selectElementsInPolygon(
            polygonPoints: FloatArray,
            polygonPointCount: Int,
            candidates: List<Element>,
            allowedLayerIds: Set<String>,
        ): List<Element> {
            if (polygonPointCount < 3 || candidates.isEmpty()) return emptyList()

            var pMinX = Float.POSITIVE_INFINITY
            var pMinY = Float.POSITIVE_INFINITY
            var pMaxX = Float.NEGATIVE_INFINITY
            var pMaxY = Float.NEGATIVE_INFINITY
            for (i in 0 until polygonPointCount) {
                val x = polygonPoints[i * 2]
                val y = polygonPoints[i * 2 + 1]
                if (x < pMinX) pMinX = x
                if (x > pMaxX) pMaxX = x
                if (y < pMinY) pMinY = y
                if (y > pMaxY) pMaxY = y
            }

            val hits = ArrayList<Element>()
            for (el in candidates) {
                if (el.layerId !in allowedLayerIds) continue
                if (!el.boundingBox.intersects(pMinX, pMinY, pMaxX, pMaxY)) continue
                if (elementIntersectsPolygon(el, polygonPoints, polygonPointCount)) {
                    hits.add(el)
                }
            }
            return hits
        }

        private fun elementIntersectsPolygon(
            element: Element,
            poly: FloatArray,
            polyCount: Int,
        ): Boolean {
            return when (element) {
                is StrokeElement -> polylineIntersectsPolygon(element.points, poly, polyCount)
                is ShapeElement -> {
                    if (pointInPolygon(element.boundingBox.centerX, element.boundingBox.centerY, poly, polyCount)) {
                        return true
                    }
                    element.toPolylineSubpaths(ellipseSegments = 24).any { sub ->
                        polylineIntersectsPolygon(sub, poly, polyCount)
                    }
                }
            }
        }

        private fun polylineIntersectsPolygon(
            pts: FloatArray,
            poly: FloatArray,
            polyCount: Int,
        ): Boolean {
            val n = pts.size / 2
            if (n <= 0) return false
            // Check vertices inside polygon
            for (i in 0 until n) {
                if (pointInPolygon(pts[i * 2], pts[i * 2 + 1], poly, polyCount)) {
                    return true
                }
            }
            // Check segment intersections with polygon edges
            for (i in 0 until n - 1) {
                val ax = pts[i * 2]
                val ay = pts[i * 2 + 1]
                val bx = pts[(i + 1) * 2]
                val by = pts[(i + 1) * 2 + 1]
                for (j in 0 until polyCount) {
                    val nextJ = (j + 1) % polyCount
                    val cx = poly[j * 2]
                    val cy = poly[j * 2 + 1]
                    val dx = poly[nextJ * 2]
                    val dy = poly[nextJ * 2 + 1]
                    if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return true
                }
            }
            return false
        }

        /**
         * Standard ray-casting point-in-polygon test.
         */
        fun pointInPolygon(px: Float, py: Float, poly: FloatArray, polyCount: Int): Boolean {
            var inside = false
            var j = polyCount - 1
            for (i in 0 until polyCount) {
                val xi = poly[i * 2]
                val yi = poly[i * 2 + 1]
                val xj = poly[j * 2]
                val yj = poly[j * 2 + 1]
                val intersects = ((yi > py) != (yj > py)) &&
                    (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-7f) 1e-7f else it }) + xi)
                if (intersects) inside = !inside
                j = i
            }
            return inside
        }

        private fun segmentsIntersect(
            ax: Float, ay: Float, bx: Float, by: Float,
            cx: Float, cy: Float, dx: Float, dy: Float,
        ): Boolean {
            if (max(ax, bx) < min(cx, dx) || max(cx, dx) < min(ax, bx) ||
                max(ay, by) < min(cy, dy) || max(cy, dy) < min(ay, by)
            ) return false
            val o1 = orient(ax, ay, bx, by, cx, cy)
            val o2 = orient(ax, ay, bx, by, dx, dy)
            val o3 = orient(cx, cy, dx, dy, ax, ay)
            val o4 = orient(cx, cy, dx, dy, bx, by)
            return ((o1 > 0f && o2 < 0f) || (o1 < 0f && o2 > 0f)) &&
                ((o3 > 0f && o4 < 0f) || (o3 < 0f && o4 > 0f))
        }

        private fun orient(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
            (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

        private fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float =
            hypot((bx - ax).toDouble(), (by - ay).toDouble()).toFloat()
    }
}
