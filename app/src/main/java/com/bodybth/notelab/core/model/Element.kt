package com.bodybth.notelab.core.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure Kotlin axis-aligned bounding box in world coordinates so SpatialGrid and
 * serialization can run on JVM unit tests without Android dependencies.
 */
data class WorldBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun intersects(otherLeft: Float, otherTop: Float, otherRight: Float, otherBottom: Float): Boolean {
        return left <= otherRight && right >= otherLeft && top <= otherBottom && bottom >= otherTop
    }

    fun intersects(other: WorldBounds): Boolean =
        intersects(other.left, other.top, other.right, other.bottom)

    fun expandedBy(margin: Float): WorldBounds = WorldBounds(
        left = left - margin,
        top = top - margin,
        right = right + margin,
        bottom = bottom + margin,
    )

    companion object {
        val EMPTY = WorldBounds(0f, 0f, 0f, 0f)

        fun unionAll(bounds: List<WorldBounds>): WorldBounds {
            if (bounds.isEmpty()) return EMPTY
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (b in bounds) {
                if (b.left < minX) minX = b.left
                if (b.top < minY) minY = b.top
                if (b.right > maxX) maxX = b.right
                if (b.bottom > maxY) maxY = b.bottom
            }
            return WorldBounds(minX, minY, maxX, maxY)
        }
    }
}

enum class ToolType(val id: Byte) {
    PEN(1),
    PENCIL(2),
    HIGHLIGHTER(3),
    ERASER(4),
    HAND(5),
    SHAPES(6),
    LASSO(7),
    LASER(8),
    TEXT(9),
    PDF_SELECT(10);

    val isDrawingTool: Boolean
        get() = this == PEN || this == PENCIL || this == HIGHLIGHTER

    companion object {
        fun fromId(id: Byte): ToolType =
            entries.firstOrNull { it.id == id } ?: PEN
    }
}

enum class TextAlignment(val id: Byte) {
    LEFT(0),
    CENTER(1),
    RIGHT(2);

    companion object {
        fun fromId(id: Byte): TextAlignment =
            entries.firstOrNull { it.id == id } ?: LEFT
    }
}

/**
 * Normalized crop rectangle in `[0f..1f]` source image coordinates so cropping an inserted
 * [ImageElement] is non-destructive and resolution-independent.
 */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    fun clamped(): NormalizedCropRect {
        val l = left.coerceIn(0f, 0.95f)
        val t = top.coerceIn(0f, 0.95f)
        val r = right.coerceIn(l + 0.05f, 1f)
        val b = bottom.coerceIn(t + 0.05f, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    val isFullImage: Boolean
        get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f

    companion object {
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
    }
}

enum class EraserMode {
    STROKE,
    PARTIAL,
}

enum class LaserMode {
    TRAIL,
    DOT,
}

enum class ShapeType(val id: Byte, val displayName: String) {
    LINE(1, "Line"),
    ARROW(2, "Arrow"),
    DOUBLE_ARROW(3, "Double Arrow"),
    RECTANGLE(4, "Rectangle"),
    CIRCLE_ELLIPSE(5, "Circle"),
    TRIANGLE(6, "Triangle"),
    AXES(7, "XY Axes"),
    SEMICIRCLE(8, "Semicircle"),
    ARC(9, "Arc"),
    DIAMOND(10, "Diamond"),
    PARALLELOGRAM(11, "Parallelogram");

    val supportsFill: Boolean
        get() = this == RECTANGLE ||
            this == CIRCLE_ELLIPSE ||
            this == TRIANGLE ||
            this == SEMICIRCLE ||
            this == DIAMOND ||
            this == PARALLELOGRAM

    companion object {
        fun fromId(id: Byte): ShapeType =
            entries.firstOrNull { it.id == id } ?: LINE
    }
}

/**
 * Extensible sealed hierarchy for page elements.
 * - Phase 1: [StrokeElement] (`typeTag = 1`)
 * - Phase 4: [ShapeElement] (`typeTag = 2`)
 * - Phase 4.1 / 5: [TextElement] (`typeTag = 3`) + optional persistent [groupId] + rich text styling
 * - Phase 5: [ImageElement] (`typeTag = 4`) referencing external asset file via `assetId`
 * - Phase 5: [StickyNoteElement] (`typeTag = 5`) collapsible sticky notes
 */
sealed class Element {
    abstract val id: String
    abstract val layerId: String
    abstract val groupId: String?
    abstract val typeTag: Byte
    abstract val boundingBox: WorldBounds
    abstract val colorArgb: Int
    abstract val widthWorld: Float
    abstract val opacity: Float

    abstract fun cloneWithNewId(newId: String, targetLayerId: String = layerId): Element
    abstract fun withLayer(targetLayerId: String): Element
    abstract fun withGroup(newGroupId: String?): Element
    abstract fun withOpacity(newOpacity: Float): Element
    abstract fun withStyle(newColorArgb: Int? = null, newWidthWorld: Float? = null): Element
    abstract fun transformed(
        dx: Float,
        dy: Float,
        scale: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): Element

    companion object {
        const val TYPE_STROKE: Byte = 1
        const val TYPE_SHAPE: Byte = 2
        const val TYPE_TEXT: Byte = 3
        const val TYPE_IMAGE: Byte = 4
        const val TYPE_STICKY_NOTE: Byte = 5
    }
}

/**
 * Vector stroke element stored with interleaved world coordinates `[x0, y0, x1, y1, ...]`.
 */
class StrokeElement(
    override val id: String,
    override val layerId: String,
    val toolType: ToolType,
    override val colorArgb: Int,
    override val widthWorld: Float,
    override val opacity: Float,
    val softness: Float = 0f,
    val adaptiveWidth: Boolean = false,
    val points: FloatArray,
    override val boundingBox: WorldBounds = computeBounds(points, points.size / 2, widthWorld * 0.5f),
    override val groupId: String? = null,
) : Element() {
    override val typeTag: Byte = TYPE_STROKE

    val pointCount: Int get() = points.size / 2

    override fun cloneWithNewId(newId: String, targetLayerId: String): StrokeElement = StrokeElement(
        id = newId,
        layerId = targetLayerId,
        toolType = toolType,
        colorArgb = colorArgb,
        widthWorld = widthWorld,
        opacity = opacity,
        softness = softness,
        adaptiveWidth = adaptiveWidth,
        points = points.copyOf(),
        boundingBox = boundingBox,
        groupId = groupId,
    )

    override fun withLayer(targetLayerId: String): StrokeElement = StrokeElement(
        id = id,
        layerId = targetLayerId,
        toolType = toolType,
        colorArgb = colorArgb,
        widthWorld = widthWorld,
        opacity = opacity,
        softness = softness,
        adaptiveWidth = adaptiveWidth,
        points = points,
        boundingBox = boundingBox,
        groupId = groupId,
    )

    override fun withGroup(newGroupId: String?): StrokeElement = StrokeElement(
        id = id,
        layerId = layerId,
        toolType = toolType,
        colorArgb = colorArgb,
        widthWorld = widthWorld,
        opacity = opacity,
        softness = softness,
        adaptiveWidth = adaptiveWidth,
        points = points,
        boundingBox = boundingBox,
        groupId = newGroupId,
    )

    override fun withOpacity(newOpacity: Float): StrokeElement = StrokeElement(
        id = id,
        layerId = layerId,
        toolType = toolType,
        colorArgb = colorArgb,
        widthWorld = widthWorld,
        opacity = newOpacity.coerceIn(0.01f, 1f),
        softness = softness,
        adaptiveWidth = adaptiveWidth,
        points = points,
        boundingBox = boundingBox,
        groupId = groupId,
    )

    override fun withStyle(newColorArgb: Int?, newWidthWorld: Float?): StrokeElement {
        val c = newColorArgb ?: colorArgb
        val w = (newWidthWorld ?: widthWorld).coerceAtLeast(0.5f)
        val pad = if (toolType == ToolType.PENCIL) w * (0.6f + softness * 0.55f) else w * 0.55f
        return StrokeElement(
            id = id,
            layerId = layerId,
            toolType = toolType,
            colorArgb = c,
            widthWorld = w,
            opacity = opacity,
            softness = softness,
            adaptiveWidth = adaptiveWidth,
            points = points,
            boundingBox = computeBounds(points, pointCount, pad),
            groupId = groupId,
        )
    }

    override fun transformed(
        dx: Float,
        dy: Float,
        scale: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): StrokeElement {
        val safeScale = scale.coerceIn(0.1f, 20f)
        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)
        val out = FloatArray(points.size)
        var i = 0
        while (i + 1 < points.size) {
            val rx = (points[i] - pivotX) * safeScale
            val ry = (points[i + 1] - pivotY) * safeScale
            out[i] = pivotX + (rx * cosR - ry * sinR) + dx
            out[i + 1] = pivotY + (rx * sinR + ry * cosR) + dy
            i += 2
        }
        val newWidth = (widthWorld * safeScale).coerceIn(0.5f, 200f)
        val pad = if (toolType == ToolType.PENCIL) newWidth * (0.6f + softness * 0.55f) else newWidth * 0.55f
        return StrokeElement(
            id = id,
            layerId = layerId,
            toolType = toolType,
            colorArgb = colorArgb,
            widthWorld = newWidth,
            opacity = opacity,
            softness = softness,
            adaptiveWidth = adaptiveWidth,
            points = out,
            boundingBox = computeBounds(out, out.size / 2, pad),
            groupId = groupId,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StrokeElement) return false
        return id == other.id &&
            layerId == other.layerId &&
            groupId == other.groupId &&
            toolType == other.toolType &&
            colorArgb == other.colorArgb &&
            widthWorld == other.widthWorld &&
            opacity == other.opacity &&
            softness == other.softness &&
            adaptiveWidth == other.adaptiveWidth &&
            boundingBox == other.boundingBox &&
            points.contentEquals(other.points)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + layerId.hashCode()
        result = 31 * result + (groupId?.hashCode() ?: 0)
        result = 31 * result + toolType.hashCode()
        result = 31 * result + colorArgb
        result = 31 * result + widthWorld.hashCode()
        result = 31 * result + opacity.hashCode()
        result = 31 * result + softness.hashCode()
        result = 31 * result + adaptiveWidth.hashCode()
        result = 31 * result + boundingBox.hashCode()
        result = 31 * result + points.contentHashCode()
        return result
    }

    companion object {
        fun computeBounds(
            points: FloatArray,
            pointCount: Int,
            padWorld: Float,
        ): WorldBounds {
            if (pointCount <= 0) return WorldBounds.EMPTY
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            val limit = min(pointCount * 2, points.size)
            var i = 0
            while (i + 1 < limit) {
                val x = points[i]
                val y = points[i + 1]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                i += 2
            }
            val safePad = max(padWorld, 0.5f)
            return WorldBounds(
                left = minX - safePad,
                top = minY - safePad,
                right = maxX + safePad,
                bottom = maxY + safePad,
            )
        }
    }
}

/**
 * Pure-vector geometric shape element (`typeTag = 2`).
 */
data class ShapeElement(
    override val id: String,
    override val layerId: String,
    val shapeType: ShapeType,
    override val colorArgb: Int,
    override val widthWorld: Float,
    override val opacity: Float = 1f,
    val fillEnabled: Boolean = false,
    val fillColorArgb: Int = colorArgb,
    val fillOpacity: Float = 0.18f,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val rotationDeg: Float = 0f,
    override val boundingBox: WorldBounds = computeShapeBounds(
        shapeType, startX, startY, endX, endY, widthWorld, rotationDeg,
    ),
    override val groupId: String? = null,
) : Element() {
    override val typeTag: Byte = TYPE_SHAPE

    override fun cloneWithNewId(newId: String, targetLayerId: String): ShapeElement =
        copy(id = newId, layerId = targetLayerId)

    override fun withLayer(targetLayerId: String): ShapeElement =
        copy(layerId = targetLayerId)

    override fun withGroup(newGroupId: String?): ShapeElement =
        copy(groupId = newGroupId)

    override fun withOpacity(newOpacity: Float): ShapeElement =
        copy(opacity = newOpacity.coerceIn(0.01f, 1f))

    override fun withStyle(newColorArgb: Int?, newWidthWorld: Float?): ShapeElement {
        val c = newColorArgb ?: colorArgb
        val w = (newWidthWorld ?: widthWorld).coerceAtLeast(0.5f)
        return copy(
            colorArgb = c,
            fillColorArgb = if (newColorArgb != null) c else fillColorArgb,
            widthWorld = w,
            boundingBox = computeShapeBounds(shapeType, startX, startY, endX, endY, w, rotationDeg),
        )
    }

    override fun transformed(
        dx: Float,
        dy: Float,
        scale: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): ShapeElement {
        val safeScale = scale.coerceIn(0.1f, 20f)
        val newWidth = (widthWorld * safeScale).coerceIn(0.5f, 200f)

        return if (shapeType == ShapeType.LINE || shapeType == ShapeType.ARROW || shapeType == ShapeType.DOUBLE_ARROW) {
            val cosR = cos(rotationRad)
            val sinR = sin(rotationRad)
            val rx1 = (startX - pivotX) * safeScale
            val ry1 = (startY - pivotY) * safeScale
            val nx1 = pivotX + (rx1 * cosR - ry1 * sinR) + dx
            val ny1 = pivotY + (rx1 * sinR + ry1 * cosR) + dy

            val rx2 = (endX - pivotX) * safeScale
            val ry2 = (endY - pivotY) * safeScale
            val nx2 = pivotX + (rx2 * cosR - ry2 * sinR) + dx
            val ny2 = pivotY + (rx2 * sinR + ry2 * cosR) + dy

            copy(
                startX = nx1,
                startY = ny1,
                endX = nx2,
                endY = ny2,
                widthWorld = newWidth,
                boundingBox = computeShapeBounds(shapeType, nx1, ny1, nx2, ny2, newWidth, rotationDeg),
            )
        } else {
            val cx = (startX + endX) * 0.5f
            val cy = (startY + endY) * 0.5f
            val cosR = cos(rotationRad)
            val sinR = sin(rotationRad)
            val rcx = (cx - pivotX) * safeScale
            val rcy = (cy - pivotY) * safeScale
            val ncx = pivotX + (rcx * cosR - rcy * sinR) + dx
            val ncy = pivotY + (rcx * sinR + rcy * cosR) + dy

            val halfW = ((endX - startX) * 0.5f) * safeScale
            val halfH = ((endY - startY) * 0.5f) * safeScale
            val nx1 = ncx - halfW
            val ny1 = ncy - halfH
            val nx2 = ncx + halfW
            val ny2 = ncy + halfH
            val nRot = rotationDeg + Math.toDegrees(rotationRad.toDouble()).toFloat()

            copy(
                startX = nx1,
                startY = ny1,
                endX = nx2,
                endY = ny2,
                rotationDeg = nRot,
                widthWorld = newWidth,
                boundingBox = computeShapeBounds(shapeType, nx1, ny1, nx2, ny2, newWidth, nRot),
            )
        }
    }

    /**
     * Generates exact world-space polyline subpaths for hit-testing, Lasso selection,
     * Partial Eraser conversion, and rendering.
     */
    fun toPolylineSubpaths(ellipseSegments: Int = 36): List<FloatArray> {
        val raw = buildUnrotatedSubpaths(shapeType, startX, startY, endX, endY, widthWorld, ellipseSegments)
        if (abs(rotationDeg) < 0.01f) return raw
        val cx = (startX + endX) * 0.5f
        val cy = (startY + endY) * 0.5f
        val rad = Math.toRadians(rotationDeg.toDouble()).toFloat()
        val cosR = cos(rad)
        val sinR = sin(rad)
        return raw.map { arr ->
            val rotated = FloatArray(arr.size)
            var i = 0
            while (i + 1 < arr.size) {
                val rx = arr[i] - cx
                val ry = arr[i + 1] - cy
                rotated[i] = cx + rx * cosR - ry * sinR
                rotated[i + 1] = cy + rx * sinR + ry * cosR
                i += 2
            }
            rotated
        }
    }

    companion object {
        fun buildUnrotatedSubpaths(
            shapeType: ShapeType,
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
            widthWorld: Float,
            ellipseSegments: Int = 36,
        ): List<FloatArray> {
            val minX = min(startX, endX)
            val maxX = max(startX, endX)
            val minY = min(startY, endY)
            val maxY = max(startY, endY)

            return when (shapeType) {
                ShapeType.LINE -> listOf(floatArrayOf(startX, startY, endX, endY))

                ShapeType.ARROW -> {
                    val shaft = floatArrayOf(startX, startY, endX, endY)
                    val head = arrowHeadPolyline(startX, startY, endX, endY, widthWorld)
                    listOf(shaft, head)
                }

                ShapeType.DOUBLE_ARROW -> {
                    val shaft = floatArrayOf(startX, startY, endX, endY)
                    val head1 = arrowHeadPolyline(startX, startY, endX, endY, widthWorld)
                    val head2 = arrowHeadPolyline(endX, endY, startX, startY, widthWorld)
                    listOf(shaft, head1, head2)
                }

                ShapeType.RECTANGLE -> listOf(
                    floatArrayOf(
                        minX, minY,
                        maxX, minY,
                        maxX, maxY,
                        minX, maxY,
                        minX, minY,
                    ),
                )

                ShapeType.TRIANGLE -> {
                    val apexX = (minX + maxX) * 0.5f
                    listOf(
                        floatArrayOf(
                            apexX, minY,
                            maxX, maxY,
                            minX, maxY,
                            apexX, minY,
                        ),
                    )
                }

                ShapeType.CIRCLE_ELLIPSE -> {
                    val cx = (minX + maxX) * 0.5f
                    val cy = (minY + maxY) * 0.5f
                    val rx = ((maxX - minX) * 0.5f).coerceAtLeast(1f)
                    val ry = ((maxY - minY) * 0.5f).coerceAtLeast(1f)
                    val segs = ellipseSegments.coerceAtLeast(16)
                    val pts = FloatArray((segs + 1) * 2)
                    for (i in 0..segs) {
                        val theta = (2.0 * PI * i / segs).toFloat()
                        pts[i * 2] = cx + rx * cos(theta)
                        pts[i * 2 + 1] = cy + ry * sin(theta)
                    }
                    listOf(pts)
                }

                ShapeType.AXES -> {
                    val originX = minX + (maxX - minX) * 0.14f
                    val originY = maxY - (maxY - minY) * 0.14f
                    val yAxis = floatArrayOf(originX, maxY, originX, minY)
                    val xAxis = floatArrayOf(minX, originY, maxX, originY)
                    val yHead = arrowHeadPolyline(originX, maxY, originX, minY, widthWorld)
                    val xHead = arrowHeadPolyline(minX, originY, maxX, originY, widthWorld)
                    listOf(yAxis, xAxis, yHead, xHead)
                }

                ShapeType.SEMICIRCLE -> {
                    // Half-ellipse dome over top [minY..maxY] closed with flat diameter chord along bottom maxY
                    val cx = (minX + maxX) * 0.5f
                    val rx = ((maxX - minX) * 0.5f).coerceAtLeast(1f)
                    val ry = (maxY - minY).coerceAtLeast(1f)
                    val segs = (ellipseSegments / 2).coerceAtLeast(14)
                    val pts = FloatArray((segs + 2) * 2)
                    for (i in 0..segs) {
                        // Sweep from PI (left, maxY) through 1.5*PI (top, minY) to 2*PI (right, maxY)
                        val theta = (PI + PI * i / segs).toFloat()
                        pts[i * 2] = cx + rx * cos(theta)
                        pts[i * 2 + 1] = maxY + ry * sin(theta)
                    }
                    // Close diameter chord back to left corner
                    pts[(segs + 1) * 2] = minX
                    pts[(segs + 1) * 2 + 1] = maxY
                    listOf(pts)
                }

                ShapeType.ARC -> {
                    // Open smooth circular/elliptical arc arching across the top from (minX, maxY) to (maxX, maxY)
                    val cx = (minX + maxX) * 0.5f
                    val rx = ((maxX - minX) * 0.5f).coerceAtLeast(1f)
                    val ry = (maxY - minY).coerceAtLeast(1f)
                    val segs = (ellipseSegments / 2).coerceAtLeast(14)
                    val pts = FloatArray((segs + 1) * 2)
                    for (i in 0..segs) {
                        val theta = (PI + PI * i / segs).toFloat()
                        pts[i * 2] = cx + rx * cos(theta)
                        pts[i * 2 + 1] = maxY + ry * sin(theta)
                    }
                    listOf(pts)
                }

                ShapeType.DIAMOND -> {
                    val cx = (minX + maxX) * 0.5f
                    val cy = (minY + maxY) * 0.5f
                    listOf(
                        floatArrayOf(
                            cx, minY,
                            maxX, cy,
                            cx, maxY,
                            minX, cy,
                            cx, minY,
                        ),
                    )
                }

                ShapeType.PARALLELOGRAM -> {
                    val skew = (maxX - minX) * 0.22f
                    listOf(
                        floatArrayOf(
                            minX + skew, minY,
                            maxX, minY,
                            maxX - skew, maxY,
                            minX, maxY,
                            minX + skew, minY,
                        ),
                    )
                }
            }
        }

        private fun arrowHeadPolyline(
            fromX: Float,
            fromY: Float,
            tipX: Float,
            tipY: Float,
            widthWorld: Float,
        ): FloatArray {
            val len = hypot((tipX - fromX).toDouble(), (tipY - fromY).toDouble()).toFloat()
            val headLen = (widthWorld * 4.2f).coerceIn(10f, max(12f, len * 0.35f))
            val angle = atan2((tipY - fromY).toDouble(), (tipX - fromX).toDouble())
            val spread = Math.toRadians(28.0)
            val lx = tipX - headLen * cos(angle - spread).toFloat()
            val ly = tipY - headLen * sin(angle - spread).toFloat()
            val rx = tipX - headLen * cos(angle + spread).toFloat()
            val ry = tipY - headLen * sin(angle + spread).toFloat()
            return floatArrayOf(lx, ly, tipX, tipY, rx, ry)
        }

        fun computeShapeBounds(
            shapeType: ShapeType,
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
            widthWorld: Float,
            rotationDeg: Float,
        ): WorldBounds {
            val pad = max(widthWorld * 1.5f, 4f)
            val subpaths = buildUnrotatedSubpaths(shapeType, startX, startY, endX, endY, widthWorld, 24)
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            val hasRot = abs(rotationDeg) >= 0.01f
            val cx = (startX + endX) * 0.5f
            val cy = (startY + endY) * 0.5f
            val rad = if (hasRot) Math.toRadians(rotationDeg.toDouble()).toFloat() else 0f
            val cosR = if (hasRot) cos(rad) else 1f
            val sinR = if (hasRot) sin(rad) else 0f

            for (arr in subpaths) {
                var i = 0
                while (i + 1 < arr.size) {
                    val x = if (hasRot) cx + (arr[i] - cx) * cosR - (arr[i + 1] - cy) * sinR else arr[i]
                    val y = if (hasRot) cy + (arr[i] - cx) * sinR + (arr[i + 1] - cy) * cosR else arr[i + 1]
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    i += 2
                }
            }
            if (!minX.isFinite()) return WorldBounds.EMPTY
            return WorldBounds(minX - pad, minY - pad, maxX + pad, maxY + pad)
        }
    }
}

/**
 * Rich vector text box element (`typeTag = 3`) supporting Arabic (RTL) & English (LTR) wrapping,
 * formatting (size, bold, italic, alignment, text color, optional background box tint), Lasso transforms,
 * `.nl`/`.wal` persistence, and searchable vector PDF export.
 */
data class TextElement(
    override val id: String,
    override val layerId: String,
    val text: String,
    val x: Float,
    val y: Float,
    override val widthWorld: Float = 260f,
    val fontSizeWorld: Float = 18f,
    override val colorArgb: Int = 0xFF1A1C1E.toInt(),
    override val opacity: Float = 1f,
    val rotationDeg: Float = 0f,
    override val boundingBox: WorldBounds = computeTextBounds(
        text = text,
        x = x,
        y = y,
        boxWidthWorld = widthWorld,
        fontSizeWorld = fontSizeWorld,
        rotationDeg = rotationDeg,
    ),
    override val groupId: String? = null,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val alignment: TextAlignment = TextAlignment.LEFT,
    /** 0 = transparent/no fill; non-zero ARGB = translucent tinted background box behind text. */
    val backgroundColorArgb: Int = 0,
) : Element() {
    override val typeTag: Byte = TYPE_TEXT

    fun withText(newText: String): TextElement = copy(
        text = newText,
        boundingBox = computeTextBounds(newText, x, y, widthWorld, fontSizeWorld, rotationDeg),
    )

    fun withFormatting(
        text: String = this.text,
        fontSizeWorld: Float = this.fontSizeWorld,
        widthWorld: Float = this.widthWorld,
        colorArgb: Int = this.colorArgb,
        isBold: Boolean = this.isBold,
        isItalic: Boolean = this.isItalic,
        alignment: TextAlignment = this.alignment,
        backgroundColorArgb: Int = this.backgroundColorArgb,
    ): TextElement {
        val safeFs = fontSizeWorld.coerceIn(10f, 72f)
        val safeW = widthWorld.coerceIn(60f, 1600f)
        return copy(
            text = text,
            fontSizeWorld = safeFs,
            widthWorld = safeW,
            colorArgb = colorArgb,
            isBold = isBold,
            isItalic = isItalic,
            alignment = alignment,
            backgroundColorArgb = backgroundColorArgb,
            boundingBox = computeTextBounds(text, x, y, safeW, safeFs, rotationDeg),
        )
    }

    override fun cloneWithNewId(newId: String, targetLayerId: String): TextElement =
        copy(id = newId, layerId = targetLayerId)

    override fun withLayer(targetLayerId: String): TextElement =
        copy(layerId = targetLayerId)

    override fun withGroup(newGroupId: String?): TextElement =
        copy(groupId = newGroupId)

    override fun withOpacity(newOpacity: Float): TextElement =
        copy(opacity = newOpacity.coerceIn(0.01f, 1f))

    override fun withStyle(newColorArgb: Int?, newWidthWorld: Float?): TextElement {
        val c = newColorArgb ?: colorArgb
        // Map stroke width slider (when recoloring/resizing selection) smoothly to font size
        val fs = if (newWidthWorld != null) {
            (newWidthWorld * 4.5f).coerceIn(10f, 96f)
        } else {
            fontSizeWorld
        }
        return copy(
            colorArgb = c,
            fontSizeWorld = fs,
            boundingBox = computeTextBounds(text, x, y, widthWorld, fs, rotationDeg),
        )
    }

    override fun transformed(
        dx: Float,
        dy: Float,
        scale: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): TextElement {
        val safeScale = scale.coerceIn(0.25f, 8f)
        val unrotH = computeUnrotatedHeight(text, widthWorld, fontSizeWorld)
        val cx = x + widthWorld * 0.5f
        val cy = y + unrotH * 0.5f

        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)
        val rcx = (cx - pivotX) * safeScale
        val rcy = (cy - pivotY) * safeScale
        val ncx = pivotX + (rcx * cosR - rcy * sinR) + dx
        val ncy = pivotY + (rcx * sinR + rcy * cosR) + dy

        val newFontSize = (fontSizeWorld * safeScale).coerceIn(8f, 120f)
        val newBoxW = (widthWorld * safeScale).coerceIn(60f, 1600f)
        val newH = computeUnrotatedHeight(text, newBoxW, newFontSize)
        val nx = ncx - newBoxW * 0.5f
        val ny = ncy - newH * 0.5f
        val nRot = rotationDeg + Math.toDegrees(rotationRad.toDouble()).toFloat()

        return copy(
            x = nx,
            y = ny,
            widthWorld = newBoxW,
            fontSizeWorld = newFontSize,
            rotationDeg = nRot,
            boundingBox = computeTextBounds(text, nx, ny, newBoxW, newFontSize, nRot),
        )
    }

    companion object {
        const val LINE_HEIGHT_MULTIPLIER = 1.32f

        /**
         * Pure-Kotlin greedy word wrapper shared between bounds calculation, canvas rendering,
         * and vector PDF export so line breaks stay consistent everywhere.
         */
        fun wrapLines(text: String, boxWidthWorld: Float, fontSizeWorld: Float): List<String> {
            val safeFont = fontSizeWorld.coerceAtLeast(6f)
            val approxCharW = safeFont * 0.56f
            val maxCharsPerLine = (boxWidthWorld / approxCharW).toInt().coerceAtLeast(4)
            val result = ArrayList<String>()
            val paragraphs = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

            for (para in paragraphs) {
                if (para.isEmpty()) {
                    result.add("")
                    continue
                }
                val words = para.split(' ')
                val line = StringBuilder()
                for (word in words) {
                    if (line.isEmpty()) {
                        if (word.length <= maxCharsPerLine) {
                            line.append(word)
                        } else {
                            var start = 0
                            while (start < word.length) {
                                val end = min(start + maxCharsPerLine, word.length)
                                val chunk = word.substring(start, end)
                                if (end < word.length) result.add(chunk) else line.append(chunk)
                                start = end
                            }
                        }
                    } else if (line.length + 1 + word.length <= maxCharsPerLine) {
                        line.append(' ').append(word)
                    } else {
                        result.add(line.toString())
                        line.clear()
                        if (word.length <= maxCharsPerLine) {
                            line.append(word)
                        } else {
                            var start = 0
                            while (start < word.length) {
                                val end = min(start + maxCharsPerLine, word.length)
                                val chunk = word.substring(start, end)
                                if (end < word.length) result.add(chunk) else line.append(chunk)
                                start = end
                            }
                        }
                    }
                }
                if (line.isNotEmpty()) result.add(line.toString())
            }
            return if (result.isEmpty()) listOf("") else result
        }

        fun computeUnrotatedHeight(text: String, boxWidthWorld: Float, fontSizeWorld: Float): Float {
            val lines = wrapLines(text, boxWidthWorld, fontSizeWorld)
            val lineH = fontSizeWorld.coerceAtLeast(6f) * LINE_HEIGHT_MULTIPLIER
            return (lines.size * lineH + fontSizeWorld * 0.4f).coerceAtLeast(lineH)
        }

        fun computeTextBounds(
            text: String,
            x: Float,
            y: Float,
            boxWidthWorld: Float,
            fontSizeWorld: Float,
            rotationDeg: Float,
        ): WorldBounds {
            val w = boxWidthWorld.coerceAtLeast(40f)
            val h = computeUnrotatedHeight(text, w, fontSizeWorld)
            val pad = 8f
            return computeRotatedRectBounds(x, y, w, h, rotationDeg, pad)
        }
    }
}

/**
 * External-asset image element (`typeTag = 4`).
 * NEVER embeds raw image bytes in `.nl`/`.wal` — references a local compressed asset file
 * (`filesDir/assets/{assetId}.webp`) decoded on-demand via [ImageBitmapCache].
 */
data class ImageElement(
    override val id: String,
    override val layerId: String,
    val assetId: String,
    val x: Float,
    val y: Float,
    override val widthWorld: Float,
    val heightWorld: Float,
    val rotationDeg: Float = 0f,
    override val opacity: Float = 1f,
    val cropRect: NormalizedCropRect? = null,
    override val boundingBox: WorldBounds = computeImageBounds(x, y, widthWorld, heightWorld, rotationDeg),
    override val groupId: String? = null,
) : Element() {
    override val typeTag: Byte = TYPE_IMAGE
    override val colorArgb: Int = 0xFFFFFFFF.toInt()

    fun withCropRect(newCrop: NormalizedCropRect?, newWidthWorld: Float = widthWorld, newHeightWorld: Float = heightWorld): ImageElement {
        val cleanCrop = newCrop?.clamped()?.takeUnless { it.isFullImage }
        val w = newWidthWorld.coerceIn(24f, 4000f)
        val h = newHeightWorld.coerceIn(24f, 4000f)
        return copy(
            widthWorld = w,
            heightWorld = h,
            cropRect = cleanCrop,
            boundingBox = computeImageBounds(x, y, w, h, rotationDeg),
        )
    }

    override fun cloneWithNewId(newId: String, targetLayerId: String): ImageElement =
        copy(id = newId, layerId = targetLayerId)

    override fun withLayer(targetLayerId: String): ImageElement =
        copy(layerId = targetLayerId)

    override fun withGroup(newGroupId: String?): ImageElement =
        copy(groupId = newGroupId)

    override fun withOpacity(newOpacity: Float): ImageElement =
        copy(opacity = newOpacity.coerceIn(0.01f, 1f))

    override fun withStyle(newColorArgb: Int?, newWidthWorld: Float?): ImageElement = this

    override fun transformed(
        dx: Float,
        dy: Float,
        scale: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): ImageElement {
        val safeScale = scale.coerceIn(0.15f, 12f)
        val cx = x + widthWorld * 0.5f
        val cy = y + heightWorld * 0.5f

        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)
        val rcx = (cx - pivotX) * safeScale
        val rcy = (cy - pivotY) * safeScale
        val ncx = pivotX + (rcx * cosR - rcy * sinR) + dx
        val ncy = pivotY + (rcx * sinR + rcy * cosR) + dy

        val nw = (widthWorld * safeScale).coerceIn(24f, 4000f)
        val nh = (heightWorld * safeScale).coerceIn(24f, 4000f)
        val nx = ncx - nw * 0.5f
        val ny = ncy - nh * 0.5f
        val nRot = rotationDeg + Math.toDegrees(rotationRad.toDouble()).toFloat()

        return copy(
            x = nx,
            y = ny,
            widthWorld = nw,
            heightWorld = nh,
            rotationDeg = nRot,
            boundingBox = computeImageBounds(nx, ny, nw, nh, nRot),
        )
    }

    companion object {
        fun computeImageBounds(
            x: Float,
            y: Float,
            widthWorld: Float,
            heightWorld: Float,
            rotationDeg: Float,
        ): WorldBounds = computeRotatedRectBounds(
            x = x,
            y = y,
            w = widthWorld.coerceAtLeast(16f),
            h = heightWorld.coerceAtLeast(16f),
            rotationDeg = rotationDeg,
            pad = 2f,
        )
    }
}

/**
 * Collapsible study sticky note (`typeTag = 5`).
 * Renders as a neat compact pin/badge with an expand (`+`) affordance at `(x, y)` when [isCollapsed]
 * is `true`, or an expanded pastel note card anchored at the exact same `(x, y)` with direct on-canvas
 * Collapse (`−`) and Edit (`✎`) buttons.
 */
data class StickyNoteElement(
    override val id: String,
    override val layerId: String,
    val x: Float,
    val y: Float,
    override val widthWorld: Float = DEFAULT_WIDTH_WORLD,
    val heightWorld: Float = DEFAULT_HEIGHT_WORLD,
    val title: String = "Note",
    val body: String = "",
    val noteColorArgb: Int = COLOR_YELLOW,
    val textColorArgb: Int = DEFAULT_TEXT_COLOR,
    val isCollapsed: Boolean = true,
    override val opacity: Float = 1f,
    override val boundingBox: WorldBounds = computeStickyBounds(x, y, widthWorld, heightWorld, isCollapsed),
    override val groupId: String? = null,
) : Element() {
    override val typeTag: Byte = TYPE_STICKY_NOTE
    override val colorArgb: Int get() = noteColorArgb

    fun withContent(
        title: String = this.title,
        body: String = this.body,
        noteColorArgb: Int = this.noteColorArgb,
        textColorArgb: Int = this.textColorArgb,
        isCollapsed: Boolean = this.isCollapsed,
    ): StickyNoteElement = copy(
        title = title,
        body = body,
        noteColorArgb = noteColorArgb,
        textColorArgb = textColorArgb,
        isCollapsed = isCollapsed,
        boundingBox = computeStickyBounds(x, y, widthWorld, heightWorld, isCollapsed),
    )

    /**
     * Toggles [isCollapsed] in place while strictly preserving the exact `(x, y)` anchor origin.
     */
    fun toggleCollapsed(): StickyNoteElement {
        val next = !isCollapsed
        return copy(
            isCollapsed = next,
            boundingBox = computeStickyBounds(x, y, widthWorld, heightWorld, next),
        )
    }

    /** World bounds of the collapsed badge at `(x, y)`. */
    fun collapsedBadgeBounds(): WorldBounds =
        WorldBounds(x, y, x + COLLAPSED_BADGE_SIZE, y + COLLAPSED_BADGE_SIZE)

    /** World bounds of the Collapse (`−`) button in the top-right header of an expanded note. */
    fun collapseButtonBounds(): WorldBounds {
        val w = widthWorld.coerceAtLeast(120f)
        return WorldBounds(
            left = x + w - HEADER_BUTTON_SIZE - 4f,
            top = y + 2f,
            right = x + w - 4f,
            bottom = y + HEADER_HEIGHT - 2f,
        )
    }

    /** World bounds of the Edit (`✎`) button beside Collapse in the top-right header. */
    fun editButtonBounds(): WorldBounds {
        val w = widthWorld.coerceAtLeast(120f)
        val right = x + w - HEADER_BUTTON_SIZE - 8f
        return WorldBounds(
            left = right - HEADER_BUTTON_SIZE,
            top = y + 2f,
            right = right,
            bottom = y + HEADER_HEIGHT - 2f,
        )
    }

    override fun cloneWithNewId(newId: String, targetLayerId: String): StickyNoteElement =
        copy(id = newId, layerId = targetLayerId)

    override fun withLayer(targetLayerId: String): StickyNoteElement =
        copy(layerId = targetLayerId)

    override fun withGroup(newGroupId: String?): StickyNoteElement =
        copy(groupId = newGroupId)

    override fun withOpacity(newOpacity: Float): StickyNoteElement =
        copy(opacity = newOpacity.coerceIn(0.01f, 1f))

    override fun withStyle(newColorArgb: Int?, newWidthWorld: Float?): StickyNoteElement {
        val nextColor = newColorArgb ?: noteColorArgb
        return copy(noteColorArgb = nextColor)
    }

    override fun transformed(
        dx: Float,
        dy: Float,
        scale: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): StickyNoteElement {
        val safeScale = scale.coerceIn(0.4f, 4f)
        val activeW = if (isCollapsed) COLLAPSED_BADGE_SIZE else widthWorld
        val activeH = if (isCollapsed) COLLAPSED_BADGE_SIZE else heightWorld
        val cx = x + activeW * 0.5f
        val cy = y + activeH * 0.5f

        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)
        val rcx = (cx - pivotX) * safeScale
        val rcy = (cy - pivotY) * safeScale
        val ncx = pivotX + (rcx * cosR - rcy * sinR) + dx
        val ncy = pivotY + (rcx * sinR + rcy * cosR) + dy

        val nw = if (isCollapsed) widthWorld else (widthWorld * safeScale).coerceIn(130f, 640f)
        val nh = if (isCollapsed) heightWorld else (heightWorld * safeScale).coerceIn(100f, 640f)
        val finalActiveW = if (isCollapsed) COLLAPSED_BADGE_SIZE else nw
        val finalActiveH = if (isCollapsed) COLLAPSED_BADGE_SIZE else nh
        val nx = ncx - finalActiveW * 0.5f
        val ny = ncy - finalActiveH * 0.5f

        return copy(
            x = nx,
            y = ny,
            widthWorld = nw,
            heightWorld = nh,
            boundingBox = computeStickyBounds(nx, ny, nw, nh, isCollapsed),
        )
    }

    companion object {
        const val COLLAPSED_BADGE_SIZE = 42f
        const val DEFAULT_WIDTH_WORLD = 220f
        const val DEFAULT_HEIGHT_WORLD = 168f
        const val HEADER_HEIGHT = 28f
        const val HEADER_BUTTON_SIZE = 24f

        const val DEFAULT_TEXT_COLOR: Int = 0xFF1F2328.toInt()
        const val TEXT_COLOR_NAVY: Int = 0xFF1E3A8A.toInt()
        const val TEXT_COLOR_BROWN: Int = 0xFF4E342E.toInt()
        const val TEXT_COLOR_WHITE: Int = 0xFFFFFFFF.toInt()

        val QUICK_TEXT_COLORS: List<Pair<String, Int>> = listOf(
            "Charcoal" to DEFAULT_TEXT_COLOR,
            "Dark Navy" to TEXT_COLOR_NAVY,
            "Dark Brown" to TEXT_COLOR_BROWN,
            "White" to TEXT_COLOR_WHITE,
        )

        const val COLOR_YELLOW: Int = 0xFFFFF59D.toInt()
        const val COLOR_MINT: Int = 0xFFC8E6C9.toInt()
        const val COLOR_SKY: Int = 0xFFBBDEFB.toInt()
        const val COLOR_PEACH: Int = 0xFFFFCCBC.toInt()
        const val COLOR_LAVENDER: Int = 0xFFE1BEE7.toInt()

        val PRESET_COLORS: List<Pair<String, Int>> = listOf(
            "Yellow" to COLOR_YELLOW,
            "Mint" to COLOR_MINT,
            "Sky Blue" to COLOR_SKY,
            "Peach" to COLOR_PEACH,
            "Lavender" to COLOR_LAVENDER,
        )

        fun computeStickyBounds(
            x: Float,
            y: Float,
            widthWorld: Float,
            heightWorld: Float,
            isCollapsed: Boolean,
        ): WorldBounds {
            val w = if (isCollapsed) COLLAPSED_BADGE_SIZE else widthWorld.coerceAtLeast(120f)
            val h = if (isCollapsed) COLLAPSED_BADGE_SIZE else heightWorld.coerceAtLeast(90f)
            val pad = 4f
            return WorldBounds(x - pad, y - pad, x + w + pad, y + h + pad)
        }
    }
}

private fun computeRotatedRectBounds(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    rotationDeg: Float,
    pad: Float,
): WorldBounds {
    if (abs(rotationDeg) < 0.01f) {
        return WorldBounds(x - pad, y - pad, x + w + pad, y + h + pad)
    }
    val cx = x + w * 0.5f
    val cy = y + h * 0.5f
    val rad = Math.toRadians(rotationDeg.toDouble()).toFloat()
    val cosR = cos(rad)
    val sinR = sin(rad)
    val cornersX = floatArrayOf(x, x + w, x + w, x)
    val cornersY = floatArrayOf(y, y, y + h, y + h)
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (i in 0..3) {
        val rx = cx + (cornersX[i] - cx) * cosR - (cornersY[i] - cy) * sinR
        val ry = cy + (cornersX[i] - cx) * sinR + (cornersY[i] - cy) * cosR
        if (rx < minX) minX = rx
        if (rx > maxX) maxX = rx
        if (ry < minY) minY = ry
        if (ry > maxY) maxY = ry
    }
    return WorldBounds(minX - pad, minY - pad, maxX + pad, maxY + pad)
}

data class PageSnapshot(
    val pageId: String,
    val layers: List<Layer>,
    val elements: List<Element>,
)
