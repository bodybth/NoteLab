package com.bodybth.notelab.core.model

import kotlin.math.max
import kotlin.math.min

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
    }
}

enum class ToolType(val id: Byte) {
    PEN(1),
    PENCIL(2),
    HIGHLIGHTER(3),
    ERASER(4),
    HAND(5);

    val isDrawingTool: Boolean
        get() = this == PEN || this == PENCIL || this == HIGHLIGHTER

    companion object {
        fun fromId(id: Byte): ToolType =
            entries.firstOrNull { it.id == id } ?: PEN
    }
}

/**
 * Extensible sealed hierarchy for page elements.
 * Phase 1 implements [StrokeElement]; later phases add images, text, shapes, etc. via [typeTag].
 */
sealed class Element {
    abstract val id: String
    abstract val layerId: String
    abstract val typeTag: Byte
    abstract val boundingBox: WorldBounds

    companion object {
        const val TYPE_STROKE: Byte = 1
    }
}

/**
 * Vector stroke element stored with interleaved world coordinates `[x0, y0, x1, y1, ...]`.
 */
class StrokeElement(
    override val id: String,
    override val layerId: String,
    val toolType: ToolType,
    val colorArgb: Int,
    val widthWorld: Float,
    val opacity: Float,
    val softness: Float = 0f,
    val adaptiveWidth: Boolean = false,
    val points: FloatArray,
    override val boundingBox: WorldBounds = computeBounds(points, points.size / 2, widthWorld * 0.5f),
) : Element() {
    override val typeTag: Byte = TYPE_STROKE

    val pointCount: Int get() = points.size / 2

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

data class PageSnapshot(
    val pageId: String,
    val layers: List<Layer>,
    val elements: List<Element>,
)
