package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.ShapeType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, allocation-conscious geometric recognizer for Auto Shape Snap (Hold-to-Snap)
 * and canonical angle snapping for the dedicated Shapes tool.
 *
 * Recognizes:
 * - [ShapeType.LINE]
 * - [ShapeType.ARROW]
 * - [ShapeType.AXES] (single-stroke L-shaped perpendicular XY axes)
 * - [ShapeType.CIRCLE_ELLIPSE]
 * - [ShapeType.TRIANGLE]
 * - [ShapeType.RECTANGLE]
 *
 * Explicitly tuned to reject ordinary handwriting and scribble strokes.
 */
object ShapeRecognizer {

    data class RecognizedShape(
        val shapeType: ShapeType,
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val rotationDeg: Float = 0f,
        val confidence: Float,
    )

    /**
     * Classifies raw interleaved stroke points `[x0, y0, x1, y1, ...]` (`pointCount` points).
     * Returns `null` if the stroke looks like normal handwriting or fails geometric checks.
     */
    fun recognize(
        points: FloatArray,
        pointCount: Int,
    ): RecognizedShape? {
        if (pointCount < 5 || points.size < pointCount * 2) return null

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var totalLen = 0f

        for (i in 0 until pointCount) {
            val x = points[i * 2]
            val y = points[i * 2 + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (i > 0) {
                totalLen += dist(points[(i - 1) * 2], points[(i - 1) * 2 + 1], x, y)
            }
        }

        val width = maxX - minX
        val height = maxY - minY
        val diag = hypot(width.toDouble(), height.toDouble()).toFloat()
        if (diag < 24f || totalLen < 24f) return null

        val sx = points[0]
        val sy = points[1]
        val ex = points[(pointCount - 1) * 2]
        val ey = points[(pointCount - 1) * 2 + 1]
        val endGap = dist(sx, sy, ex, ey)
        val isClosed = endGap <= max(diag * 0.28f, 22f) && totalLen >= diag * 1.9f

        // 1. Open shapes: LINE, ARROW, AXES
        if (!isClosed) {
            // Check straight line first
            val straightness = endGap / totalLen
            val maxPerp = maxPerpendicularDeviation(points, pointCount, sx, sy, ex, ey)
            if (straightness >= 0.91f && maxPerp <= max(diag * 0.09f, 6f)) {
                val (snappedEx, snappedEy) = snapAngleIfClose(sx, sy, ex, ey, thresholdDeg = 6f)
                return RecognizedShape(
                    shapeType = ShapeType.LINE,
                    startX = sx,
                    startY = sy,
                    endX = snappedEx,
                    endY = snappedEy,
                    confidence = straightness.coerceIn(0f, 1f),
                )
            }

            // Simplify polyline with Douglas-Peucker for multi-segment open shapes
            val simplified = douglasPeucker(points, pointCount, epsilon = max(diag * 0.065f, 5f))
            val sCount = simplified.size / 2

            // Check single-stroke XY Axes (3 simplified points: top -> corner -> right, ~90 deg)
            if (sCount == 3) {
                val ax = simplified[0]
                val ay = simplified[1]
                val bx = simplified[2]
                val by = simplified[3]
                val cx = simplified[4]
                val cy = simplified[5]
                val leg1 = dist(ax, ay, bx, by)
                val leg2 = dist(bx, by, cx, cy)
                val cornerDeg = angleBetweenDeg(ax - bx, ay - by, cx - bx, cy - by)
                val v1Vertical = abs(ax - bx) <= leg1 * 0.25f
                val v2Horizontal = abs(cy - by) <= leg2 * 0.25f
                val v1Horizontal = abs(ay - by) <= leg1 * 0.25f
                val v2Vertical = abs(cx - bx) <= leg2 * 0.25f
                if (
                    leg1 >= diag * 0.35f &&
                    leg2 >= diag * 0.35f &&
                    cornerDeg in 72f..108f &&
                    ((v1Vertical && v2Horizontal) || (v1Horizontal && v2Vertical)) &&
                    totalLen <= (leg1 + leg2) * 1.25f
                ) {
                    return RecognizedShape(
                        shapeType = ShapeType.AXES,
                        startX = minX,
                        startY = minY,
                        endX = maxX,
                        endY = maxY,
                        confidence = 0.88f,
                    )
                }
            }

            // Check single-stroke Arrow: long straight shaft + sharp hook/v-head at the end
            if (sCount in 3..5) {
                val tipX = simplified[2]
                val tipY = simplified[3]
                val shaftLen = dist(sx, sy, tipX, tipY)
                val headLen = totalLen - shaftLen
                if (shaftLen >= diag * 0.65f && headLen in (shaftLen * 0.12f)..(shaftLen * 0.65f)) {
                    // Ensure first portion is straight up to the tip
                    val tipIndex = nearestPointIndex(points, pointCount, tipX, tipY)
                    if (tipIndex >= 2) {
                        val shaftDev = maxPerpendicularDeviation(points, tipIndex + 1, sx, sy, tipX, tipY)
                        val wing1X = simplified[4]
                        val wing1Y = simplified[5]
                        val hookAngle = angleBetweenDeg(sx - tipX, sy - tipY, wing1X - tipX, wing1Y - tipY)
                        if (shaftDev <= max(shaftLen * 0.09f, 6f) && hookAngle in 12f..62f) {
                            val (snappedTx, snappedTy) = snapAngleIfClose(sx, sy, tipX, tipY, thresholdDeg = 6f)
                            return RecognizedShape(
                                shapeType = ShapeType.ARROW,
                                startX = sx,
                                startY = sy,
                                endX = snappedTx,
                                endY = snappedTy,
                                confidence = 0.86f,
                            )
                        }
                    }
                }
            }

            return null
        }

        // 2. Closed shapes: CIRCLE_ELLIPSE, TRIANGLE, RECTANGLE
        // Reject scribbles/handwriting whose path length is excessively longer than perimeter
        val bboxPerimeter = 2f * (width + height)
        if (totalLen > bboxPerimeter * 1.45f) return null

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val rx = (width * 0.5f).coerceAtLeast(1f)
        val ry = (height * 0.5f).coerceAtLeast(1f)

        // Check Ellipse / Circle fit using normalized radial deviation
        val ellipseError = computeEllipseNormalizedError(points, pointCount, cx, cy, rx, ry)
        val simplifiedClosed = simplifyClosedPolygon(points, pointCount, epsilon = max(diag * 0.075f, 6f))
        val vertexCount = simplifiedClosed.size / 2

        if (vertexCount == 3) {
            // Verify 3 distinct vertices with reasonable triangle perimeter match
            val pTri = polygonPerimeter(simplifiedClosed, 3)
            if (pTri > 0f && abs(totalLen - pTri) / pTri < 0.25f) {
                return RecognizedShape(
                    shapeType = ShapeType.TRIANGLE,
                    startX = minX,
                    startY = minY,
                    endX = maxX,
                    endY = maxY,
                    confidence = 0.88f,
                )
            }
        }

        if (vertexCount == 4) {
            val rightAngleCount = countRightAngles(simplifiedClosed, 4, toleranceDeg = 24f)
            val pQuad = polygonPerimeter(simplifiedClosed, 4)
            if (rightAngleCount >= 3 && pQuad > 0f && abs(totalLen - pQuad) / pQuad < 0.22f) {
                return RecognizedShape(
                    shapeType = ShapeType.RECTANGLE,
                    startX = minX,
                    startY = minY,
                    endX = maxX,
                    endY = maxY,
                    confidence = 0.90f,
                )
            }
        }

        // Check circle/ellipse when radial error is tight and aspect ratio isn't degenerate
        val aspect = min(rx, ry) / max(rx, ry)
        if (ellipseError <= 0.145f && aspect >= 0.25f) {
            // If almost circular, snap to clean circle
            val isNearCircle = aspect >= 0.84f
            val finalRx = if (isNearCircle) (rx + ry) * 0.5f else rx
            val finalRy = if (isNearCircle) finalRx else ry
            return RecognizedShape(
                shapeType = ShapeType.CIRCLE_ELLIPSE,
                startX = cx - finalRx,
                startY = cy - finalRy,
                endX = cx + finalRx,
                endY = cy + finalRy,
                confidence = (1f - ellipseError * 3f).coerceIn(0.6f, 0.98f),
            )
        }

        return null
    }

    /**
     * Snaps the endpoint `(endX, endY)` relative to `(startX, startY)` to the nearest
     * 0° / 45° / 90° / 135° / 180° canonical angle if within [thresholdDeg] degrees.
     */
    fun snapAngleIfClose(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        thresholdDeg: Float = 8f,
    ): Pair<Float, Float> {
        val dx = endX - startX
        val dy = endY - startY
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (len < 1f) return endX to endY
        val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val nearest = round(deg / 45f) * 45f
        if (abs(deg - nearest) <= thresholdDeg) {
            val rad = Math.toRadians(nearest.toDouble())
            return (startX + len * cos(rad).toFloat()) to (startY + len * sin(rad).toFloat())
        }
        return endX to endY
    }

    private fun computeEllipseNormalizedError(
        points: FloatArray,
        pointCount: Int,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
    ): Float {
        var sumErr = 0f
        var angleSweep = 0f
        var prevAngle = atan2((points[1] - cy).toDouble(), (points[0] - cx).toDouble()).toFloat()
        for (i in 0 until pointCount) {
            val nx = (points[i * 2] - cx) / rx
            val ny = (points[i * 2 + 1] - cy) / ry
            val r = sqrt(nx * nx + ny * ny)
            sumErr += abs(r - 1f)
            if (i > 0) {
                val a = atan2((points[i * 2 + 1] - cy).toDouble(), (points[i * 2] - cx).toDouble()).toFloat()
                var delta = a - prevAngle
                while (delta > PI.toFloat()) delta -= (2.0 * PI).toFloat()
                while (delta < -PI.toFloat()) delta += (2.0 * PI).toFloat()
                angleSweep += delta
                prevAngle = a
            }
        }
        // Must sweep most of a full 360-degree loop (avoid figure-8s or arcs)
        if (abs(angleSweep) < (PI * 1.55).toFloat() || abs(angleSweep) > (PI * 2.55).toFloat()) {
            return 1f
        }
        return sumErr / pointCount
    }

    private fun simplifyClosedPolygon(
        points: FloatArray,
        pointCount: Int,
        epsilon: Float,
    ): FloatArray {
        val raw = douglasPeucker(points, pointCount, epsilon)
        val n = raw.size / 2
        if (n <= 2) return raw
        val verts = ArrayList<Pair<Float, Float>>(n)
        for (i in 0 until n) {
            verts.add(raw[i * 2] to raw[i * 2 + 1])
        }
        // Merge closing vertex if close to first vertex
        if (verts.size > 2 && dist(verts.first().first, verts.first().second, verts.last().first, verts.last().second) <= epsilon * 1.6f) {
            verts.removeAt(verts.lastIndex)
        }
        // Remove near-collinear intermediate vertices (angle > 152 deg)
        var changed = true
        while (changed && verts.size > 3) {
            changed = false
            for (i in verts.indices) {
                val prev = verts[(i - 1 + verts.size) % verts.size]
                val curr = verts[i]
                val next = verts[(i + 1) % verts.size]
                val deg = angleBetweenDeg(prev.first - curr.first, prev.second - curr.second, next.first - curr.first, next.second - curr.second)
                if (deg > 152f) {
                    verts.removeAt(i)
                    changed = true
                    break
                }
            }
        }
        val out = FloatArray(verts.size * 2)
        for (i in verts.indices) {
            out[i * 2] = verts[i].first
            out[i * 2 + 1] = verts[i].second
        }
        return out
    }

    private fun countRightAngles(poly: FloatArray, count: Int, toleranceDeg: Float): Int {
        var rightAngles = 0
        for (i in 0 until count) {
            val prevIdx = (i - 1 + count) % count
            val nextIdx = (i + 1) % count
            val deg = angleBetweenDeg(
                poly[prevIdx * 2] - poly[i * 2],
                poly[prevIdx * 2 + 1] - poly[i * 2 + 1],
                poly[nextIdx * 2] - poly[i * 2],
                poly[nextIdx * 2 + 1] - poly[i * 2 + 1],
            )
            if (abs(deg - 90f) <= toleranceDeg) rightAngles++
        }
        return rightAngles
    }

    private fun polygonPerimeter(poly: FloatArray, count: Int): Float {
        var sum = 0f
        for (i in 0 until count) {
            val next = (i + 1) % count
            sum += dist(poly[i * 2], poly[i * 2 + 1], poly[next * 2], poly[next * 2 + 1])
        }
        return sum
    }

    private fun douglasPeucker(
        points: FloatArray,
        pointCount: Int,
        epsilon: Float,
    ): FloatArray {
        val keep = BooleanArray(pointCount)
        keep[0] = true
        keep[pointCount - 1] = true
        dpRecursive(points, 0, pointCount - 1, epsilon, keep)
        var keptCount = 0
        for (b in keep) if (b) keptCount++
        val out = FloatArray(keptCount * 2)
        var k = 0
        for (i in 0 until pointCount) {
            if (keep[i]) {
                out[k++] = points[i * 2]
                out[k++] = points[i * 2 + 1]
            }
        }
        return out
    }

    private fun dpRecursive(
        points: FloatArray,
        start: Int,
        end: Int,
        epsilon: Float,
        keep: BooleanArray,
    ) {
        if (end <= start + 1) return
        val ax = points[start * 2]
        val ay = points[start * 2 + 1]
        val bx = points[end * 2]
        val by = points[end * 2 + 1]
        var maxDist = 0f
        var maxIdx = start
        for (i in start + 1 until end) {
            val d = pointToLineDist(points[i * 2], points[i * 2 + 1], ax, ay, bx, by)
            if (d > maxDist) {
                maxDist = d
                maxIdx = i
            }
        }
        if (maxDist > epsilon) {
            keep[maxIdx] = true
            dpRecursive(points, start, maxIdx, epsilon, keep)
            dpRecursive(points, maxIdx, end, epsilon, keep)
        }
    }

    private fun maxPerpendicularDeviation(
        points: FloatArray,
        pointCount: Int,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        var maxD = 0f
        for (i in 0 until pointCount) {
            val d = pointToLineDist(points[i * 2], points[i * 2 + 1], ax, ay, bx, by)
            if (d > maxD) maxD = d
        }
        return maxD
    }

    private fun nearestPointIndex(
        points: FloatArray,
        pointCount: Int,
        tx: Float,
        ty: Float,
    ): Int {
        var best = 0
        var bestDistSq = Float.POSITIVE_INFINITY
        for (i in 0 until pointCount) {
            val dx = points[i * 2] - tx
            val dy = points[i * 2 + 1] - ty
            val dSq = dx * dx + dy * dy
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                best = i
            }
        }
        return best
    }

    private fun pointToLineDist(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val dx = bx - ax
        val dy = by - ay
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (len < 1e-5f) return dist(px, py, ax, ay)
        return abs(dy * px - dx * py + bx * ay - by * ax) / len
    }

    private fun angleBetweenDeg(
        ux: Float,
        uy: Float,
        vx: Float,
        vy: Float,
    ): Float {
        val uLen = hypot(ux.toDouble(), uy.toDouble()).toFloat()
        val vLen = hypot(vx.toDouble(), vy.toDouble()).toFloat()
        if (uLen < 1e-5f || vLen < 1e-5f) return 0f
        val dot = ((ux * vx + uy * vy) / (uLen * vLen)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(dot.toDouble())).toFloat()
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float =
        hypot((bx - ax).toDouble(), (by - ay).toDouble()).toFloat()
}
