package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import java.util.UUID
import kotlin.math.sqrt

/**
 * Pure-vector geometric stroke splitter for Partial Eraser.
 *
 * Computes exact analytical line-segment vs circle intersections along a [StrokeElement]'s
 * polyline, discarding portions inside the eraser circle and splitting the surviving runs
 * into `0, 1, or N` new pure-vector [StrokeElement]s preserving exact brush properties.
 *
 * Never uses `BlendMode.CLEAR` masking so Lasso, Layers, and Vector PDF Export remain 100% pure vector.
 */
object GeometricStrokeSplitter {

    data class SplitResult(
        val wasModified: Boolean,
        val replacements: List<Element>,
    )

    /**
     * Splits a single [Element] against a circular eraser at `(cx, cy)` with world [radius].
     * - If the element is untouched, returns `SplitResult(wasModified = false, replacements = listOf(element))`.
     * - If fully erased, returns `SplitResult(wasModified = true, replacements = emptyList())`.
     * - If partially erased, returns `SplitResult(wasModified = true, replacements = newElements)`.
     */
    fun splitElementByCircle(
        element: Element,
        cx: Float,
        cy: Float,
        radius: Float,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): SplitResult {
        val effectiveRadius = radius.coerceAtLeast(0.5f)
        if (!element.boundingBox.intersects(
                cx - effectiveRadius,
                cy - effectiveRadius,
                cx + effectiveRadius,
                cy + effectiveRadius,
            )
        ) {
            return SplitResult(wasModified = false, replacements = listOf(element))
        }

        return when (element) {
            is StrokeElement -> splitStrokeByCircle(element, cx, cy, effectiveRadius, idGenerator)
            is ShapeElement -> splitShapeByCircle(element, cx, cy, effectiveRadius, idGenerator)
            is com.bodybth.notelab.core.model.TextElement -> SplitResult(wasModified = true, replacements = emptyList())
            is com.bodybth.notelab.core.model.ImageElement,
            is com.bodybth.notelab.core.model.StickyNoteElement -> SplitResult(wasModified = false, replacements = listOf(element))
        }
    }

    /**
     * Splits a [StrokeElement] against a single circle `(cx, cy, radius)`.
     */
    fun splitStrokeByCircle(
        stroke: StrokeElement,
        cx: Float,
        cy: Float,
        radius: Float,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): SplitResult {
        val pts = stroke.points
        val count = pts.size / 2
        if (count <= 0) return SplitResult(false, listOf(stroke))

        val r = radius.coerceAtLeast(0.5f)
        val rSq = r * r

        if (count == 1) {
            val dx = pts[0] - cx
            val dy = pts[1] - cy
            return if (dx * dx + dy * dy <= rSq) {
                SplitResult(wasModified = true, replacements = emptyList())
            } else {
                SplitResult(wasModified = false, replacements = listOf(stroke))
            }
        }

        val pieces = ArrayList<FloatArray>(4)
        var current = FloatArray(16)
        var currentLen = 0
        var touchedAny = false

        fun appendPoint(x: Float, y: Float) {
            if (currentLen >= 2) {
                val dx = x - current[currentLen - 2]
                val dy = y - current[currentLen - 1]
                if (dx * dx + dy * dy < 1e-4f) return
            }
            if (currentLen + 2 > current.size) {
                current = current.copyOf(current.size * 2)
            }
            current[currentLen++] = x
            current[currentLen++] = y
        }

        fun flushPiece() {
            if (currentLen >= 4) {
                // Ensure the piece has meaningful length (> 0.5 world units)
                val dx = current[currentLen - 2] - current[0]
                val dy = current[currentLen - 1] - current[1]
                if (currentLen >= 6 || dx * dx + dy * dy >= 0.25f) {
                    pieces.add(current.copyOf(currentLen))
                }
            }
            currentLen = 0
        }

        for (i in 0 until count - 1) {
            val x0 = pts[i * 2]
            val y0 = pts[i * 2 + 1]
            val x1 = pts[(i + 1) * 2]
            val y1 = pts[(i + 1) * 2 + 1]

            val d0Sq = (x0 - cx) * (x0 - cx) + (y0 - cy) * (y0 - cy)
            val d1Sq = (x1 - cx) * (x1 - cx) + (y1 - cy) * (y1 - cy)
            val p0Inside = d0Sq <= rSq
            val p1Inside = d1Sq <= rSq

            if (p0Inside && p1Inside) {
                // Entire segment is inside the eraser circle
                touchedAny = true
                flushPiece()
                continue
            }

            // Compute exact quadratic intersections of segment P(t) = P0 + t*(P1-P0), t in [0, 1]
            val dx = x1 - x0
            val dy = y1 - y0
            val fx = x0 - cx
            val fy = y0 - cy
            val a = dx * dx + dy * dy

            if (a < 1e-6f) {
                if (!p0Inside) appendPoint(x0, y0) else {
                    touchedAny = true
                    flushPiece()
                }
                continue
            }

            val b = 2f * (fx * dx + fy * dy)
            val c = fx * fx + fy * fy - rSq
            val disc = b * b - 4f * a * c

            if (disc <= 0f) {
                // Segment lies completely outside the circle
                appendPoint(x0, y0)
                appendPoint(x1, y1)
                continue
            }

            val sqrtDisc = sqrt(disc)
            val inv2a = 1f / (2f * a)
            val t1 = (-b - sqrtDisc) * inv2a
            val t2 = (-b + sqrtDisc) * inv2a

            if (!p0Inside && !p1Inside) {
                // Either misses segment completely, or enters at t1 and exits at t2 (0 < t1 < t2 < 1)
                if (t1 > 0f && t2 < 1f && t2 - t1 > 1e-4f) {
                    touchedAny = true
                    val ix1 = x0 + t1 * dx
                    val iy1 = y0 + t1 * dy
                    val ix2 = x0 + t2 * dx
                    val iy2 = y0 + t2 * dy
                    appendPoint(x0, y0)
                    appendPoint(ix1, iy1)
                    flushPiece()
                    appendPoint(ix2, iy2)
                    appendPoint(x1, y1)
                } else {
                    appendPoint(x0, y0)
                    appendPoint(x1, y1)
                }
            } else if (!p0Inside && p1Inside) {
                // Starts outside, enters circle at t1 in [0, 1]
                touchedAny = true
                val tEnter = t1.coerceIn(0f, 1f)
                val ix = x0 + tEnter * dx
                val iy = y0 + tEnter * dy
                appendPoint(x0, y0)
                appendPoint(ix, iy)
                flushPiece()
            } else {
                // p0Inside && !p1Inside: starts inside, exits circle at t2 in [0, 1]
                touchedAny = true
                flushPiece()
                val tExit = t2.coerceIn(0f, 1f)
                val ix = x0 + tExit * dx
                val iy = y0 + tExit * dy
                appendPoint(ix, iy)
                appendPoint(x1, y1)
            }
        }
        flushPiece()

        if (!touchedAny) {
            return SplitResult(wasModified = false, replacements = listOf(stroke))
        }

        val pad = if (stroke.toolType == ToolType.PENCIL) {
            stroke.widthWorld * (0.6f + stroke.softness * 0.55f)
        } else {
            stroke.widthWorld * 0.55f
        }

        val out = pieces.map { piecePoints ->
            StrokeElement(
                id = idGenerator(),
                layerId = stroke.layerId,
                toolType = stroke.toolType,
                colorArgb = stroke.colorArgb,
                widthWorld = stroke.widthWorld,
                opacity = stroke.opacity,
                softness = stroke.softness,
                adaptiveWidth = stroke.adaptiveWidth,
                points = piecePoints,
                boundingBox = StrokeElement.computeBounds(piecePoints, piecePoints.size / 2, pad),
            )
        }
        return SplitResult(wasModified = true, replacements = out)
    }

    /**
     * Converts a hit [ShapeElement] into its pure-vector polyline [StrokeElement]s and splits
     * them cleanly against `(cx, cy, radius)`. Untouched shapes remain intact as [ShapeElement].
     */
    fun splitShapeByCircle(
        shape: ShapeElement,
        cx: Float,
        cy: Float,
        radius: Float,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): SplitResult {
        val r = radius.coerceAtLeast(0.5f)
        val threshold = r + shape.widthWorld * 0.5f
        if (!SpatialGrid.isPointNearShape(cx, cy, shape, threshold * threshold)) {
            return SplitResult(wasModified = false, replacements = listOf(shape))
        }

        val subpaths = shape.toPolylineSubpaths(ellipseSegments = 48)
        val out = ArrayList<Element>(subpaths.size * 2)
        val pad = shape.widthWorld * 0.55f
        var anyModified = false

        for (sub in subpaths) {
            val tempStroke = StrokeElement(
                id = idGenerator(),
                layerId = shape.layerId,
                toolType = ToolType.PEN,
                colorArgb = shape.colorArgb,
                widthWorld = shape.widthWorld,
                opacity = shape.opacity,
                softness = 0f,
                adaptiveWidth = false,
                points = sub,
                boundingBox = StrokeElement.computeBounds(sub, sub.size / 2, pad),
            )
            val split = splitStrokeByCircle(tempStroke, cx, cy, r, idGenerator)
            if (split.wasModified) anyModified = true
            out.addAll(split.replacements)
        }

        return if (!anyModified) {
            SplitResult(wasModified = false, replacements = listOf(shape))
        } else {
            SplitResult(wasModified = true, replacements = out)
        }
    }
}
