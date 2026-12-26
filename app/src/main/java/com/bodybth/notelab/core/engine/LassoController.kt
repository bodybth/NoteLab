package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * Pure-Kotlin Lasso freehand & 1-tap object/group selection and transform controller.
 *
 * Manages:
 * - Freehand polygon capture & ray-casting hit-testing against unlocked visible elements
 *   (automatically expanding to full persistent groups via [Element.groupId]).
 * - 1-tap selection of grouped objects, individual [ShapeElement]s, and [TextElement]s.
 * - Selection bounding box + 4 corner scale handles + top rotation handle.
 * - Smooth 60 FPS live preview transform (`translateX`, `translateY`, `scale`, `rotationRad`).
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

    var loopPoints = FloatArray(512)
        private set
    var loopPointCount: Int = 0
        private set
    var isDrawingLoop: Boolean = false
        private set

    var selectedPageId: String? = null
        private set
    val selectedIds = LinkedHashSet<String>()
    var originalElements: List<Element> = emptyList()
        private set
    var baseBounds: WorldBounds = WorldBounds.EMPTY
        private set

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

    val isGroupedSelection: Boolean
        get() {
            if (originalElements.isEmpty()) return false
            val firstGroup = originalElements.first().groupId ?: return false
            return originalElements.all { it.groupId == firstGroup }
        }

    val singleSelectedTextElement: TextElement?
        get() = originalElements.singleOrNull() as? TextElement

    val singleSelectedImageElement: com.bodybth.notelab.core.model.ImageElement?
        get() = originalElements.singleOrNull() as? com.bodybth.notelab.core.model.ImageElement

    val singleSelectedStickyNoteElement: com.bodybth.notelab.core.model.StickyNoteElement?
        get() = originalElements.singleOrNull() as? com.bodybth.notelab.core.model.StickyNoteElement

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
     * Completes a Lasso gesture:
     * - If the user performed a short tap (small loop extent < [tapMaxWorldExtent]), performs
     *   **1-Tap Object/Group Selection** (immediately selecting any tapped group, `ShapeElement`,
     *   or `TextElement`).
     * - Otherwise closes the freehand polygon, selects intersecting elements on [allowedLayerIds],
     *   and automatically expands any partially touched group to include all its members.
     */
    fun finishLoopAndSelect(
        pageId: String,
        candidates: List<Element>,
        allowedLayerIds: Set<String>,
        tapMaxWorldExtent: Float = 16f,
    ): List<Element> {
        isDrawingLoop = false
        if (loopPointCount <= 0) {
            clearSelection()
            return emptyList()
        }

        val tapX = loopPoints[0]
        val tapY = loopPoints[1]
        val isTap = loopPointCount < 3 || computeLoopExtent(loopPoints, loopPointCount) <= tapMaxWorldExtent

        val selected = if (isTap) {
            selectBySingleTap(
                worldX = tapX,
                worldY = tapY,
                hitRadiusWorld = max(tapMaxWorldExtent, 14f),
                candidates = candidates,
                allowedLayerIds = allowedLayerIds,
            )
        } else {
            val direct = selectElementsInPolygon(
                polygonPoints = loopPoints,
                polygonPointCount = loopPointCount,
                candidates = candidates,
                allowedLayerIds = allowedLayerIds,
            )
            expandSelectionToWholeGroups(direct, candidates, allowedLayerIds)
        }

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
        /**
         * 1-Tap selection in Lasso mode:
         * - Tapping any element belonging to a persistent group (`groupId != null`) selects the entire group.
         * - Tapping any individual [ShapeElement] or [TextElement] selects that object immediately.
         */
        fun selectBySingleTap(
            worldX: Float,
            worldY: Float,
            hitRadiusWorld: Float,
            candidates: List<Element>,
            allowedLayerIds: Set<String>,
        ): List<Element> {
            val r = hitRadiusWorld.coerceAtLeast(6f)
            // Iterate top-most first (reverse insertion order)
            for (i in candidates.indices.reversed()) {
                val el = candidates[i]
                if (el.layerId !in allowedLayerIds) continue
                if (!el.boundingBox.expandedBy(r).intersects(worldX, worldY, worldX, worldY)) continue

                val isDirectHit = when (el) {
                    is TextElement,
                    is com.bodybth.notelab.core.model.ImageElement,
                    is com.bodybth.notelab.core.model.StickyNoteElement -> true
                    is ShapeElement -> {
                        val thresh = r + el.widthWorld * 0.5f
                        SpatialGrid.isPointNearShape(worldX, worldY, el, thresh * thresh) ||
                            (el.shapeType.supportsFill && el.boundingBox.intersects(worldX, worldY, worldX, worldY))
                    }
                    is StrokeElement -> {
                        if (el.groupId == null) {
                            false
                        } else {
                            val thresh = r + el.widthWorld * 0.5f
                            SpatialGrid.isPointNearStroke(worldX, worldY, el.points, thresh * thresh)
                        }
                    }
                }
                if (isDirectHit) {
                    val gid = el.groupId
                    return if (gid != null) {
                        candidates.filter { it.groupId == gid && it.layerId in allowedLayerIds }
                    } else {
                        listOf(el)
                    }
                }
            }
            return emptyList()
        }

        fun expandSelectionToWholeGroups(
            directSelected: List<Element>,
            allCandidates: List<Element>,
            allowedLayerIds: Set<String>,
        ): List<Element> {
            if (directSelected.isEmpty()) return emptyList()
            val touchedGroupIds = directSelected.mapNotNullTo(HashSet()) { it.groupId }
            if (touchedGroupIds.isEmpty()) return directSelected
            val selectedIds = directSelected.mapTo(HashSet()) { it.id }
            val result = ArrayList<Element>(directSelected)
            for (el in allCandidates) {
                if (el.id !in selectedIds && el.layerId in allowedLayerIds && el.groupId in touchedGroupIds) {
                    selectedIds.add(el.id)
                    result.add(el)
                }
            }
            return result
        }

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
                is TextElement,
                is com.bodybth.notelab.core.model.ImageElement,
                is com.bodybth.notelab.core.model.StickyNoteElement -> {
                    val b = element.boundingBox
                    val rectPoly = floatArrayOf(
                        b.left, b.top,
                        b.right, b.top,
                        b.right, b.bottom,
                        b.left, b.bottom,
                        b.left, b.top,
                    )
                    pointInPolygon(b.centerX, b.centerY, poly, polyCount) ||
                        polylineIntersectsPolygon(rectPoly, poly, polyCount)
                }
            }
        }

        private fun computeLoopExtent(pts: FloatArray, count: Int): Float {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (i in 0 until count) {
                val x = pts[i * 2]
                val y = pts[i * 2 + 1]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            return hypot((maxX - minX).toDouble(), (maxY - minY).toDouble()).toFloat()
        }

        private fun polylineIntersectsPolygon(
            pts: FloatArray,
            poly: FloatArray,
            polyCount: Int,
        ): Boolean {
            val n = pts.size / 2
            if (n <= 0) return false
            for (i in 0 until n) {
                if (pointInPolygon(pts[i * 2], pts[i * 2 + 1], poly, polyCount)) {
                    return true
                }
            }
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
