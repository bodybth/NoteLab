package com.bodybth.notelab.core.model

import kotlin.math.PI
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
    LASER(8);

    val isDrawingTool: Boolean
        get() = this == PEN || this == PENCIL || this == HIGHLIGHTER

    companion object {
        fun fromId(id: Byte): ToolType =
            entries.firstOrNull { it.id == id } ?: PEN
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
    AXES(7, "XY Axes");

    val supportsFill: Boolean
        get() = this == RECTANGLE || this == CIRCLE_ELLIPSE || this == TRIANGLE

    companion object {
        fun fromId(id: Byte): ShapeType =
            entries.firstOrNull { it.id == id } ?: LINE
    }
}

/**
 * Extensible sealed hierarchy for pure-vector page elements.
 * - Phase 1: [StrokeElement] (`typeTag = 1`)
 * - Phase 4: [ShapeElement] (`typeTag = 2`)
 */
sealed class Element {
    abstract val id: String
    abstract val layerId: String
    abstract val typeTag: Byte
    abstract val boundingBox: WorldBounds
    abstract val colorArgb: Int
    abstract val widthWorld: Float
    abstract val opacity: Float

    abstract fun cloneWithNewId(newId: String, targetLayerId: String = layerId): Element
    abstract fun withLayer(targetLayerId: String): Element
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
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StrokeElement) return false
        return id == other.id &&
            layerId == other.layerId &&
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
 * Defined by `(startX, startY) -> (endX, endY)` in page-local world coordinates + optional [rotationDeg].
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
) : Element() {
    override val typeTag: Byte = TYPE_SHAPE

    override fun cloneWithNewId(newId: String, targetLayerId: String): ShapeElement =
        copy(id = newId, layerId = targetLayerId)

    override fun withLayer(targetLayerId: String): ShapeElement =
        copy(layerId = targetLayerId)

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
            // Rotate box center around pivot, scale box half-extents, accumulate rotationDeg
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
        if (kotlin.math.abs(rotationDeg) < 0.01f) return raw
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
                    // Clean perpendicular X-Y coordinate axes with arrowheads at +Y (top) and +X (right)
                    val originX = minX + (maxX - minX) * 0.14f
                    val originY = maxY - (maxY - minY) * 0.14f
                    val yAxis = floatArrayOf(originX, maxY, originX, minY)
                    val xAxis = floatArrayOf(minX, originY, maxX, originY)
                    val yHead = arrowHeadPolyline(originX, maxY, originX, minY, widthWorld)
                    val xHead = arrowHeadPolyline(minX, originY, maxX, originY, widthWorld)
                    listOf(yAxis, xAxis, yHead, xHead)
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
            val hasRot = kotlin.math.abs(rotationDeg) >= 0.01f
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

data class PageSnapshot(
    val pageId: String,
    val layers: List<Layer>,
    val elements: List<Element>,
)
