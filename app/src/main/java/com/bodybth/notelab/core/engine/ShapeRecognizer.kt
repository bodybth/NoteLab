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
 * - Open shapes: [ShapeType.LINE], [ShapeType.ARROW], [ShapeType.DOUBLE_ARROW], [ShapeType.AXES], [ShapeType.ARC]
 * - Closed shapes: [ShapeType.CIRCLE_ELLIPSE], [ShapeType.SEMICIRCLE], [ShapeType.TRIANGLE],
 *   [ShapeType.RECTANGLE], [ShapeType.DIAMOND], [ShapeType.PARALLELOGRAM]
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
        val isClosed = endGap <= max(diag * 0.28f, 22f) && totalLen >= diag * 1.85f

        // 1. Open shapes: LINE, DOUBLE_ARROW, AXES, ARROW, ARC
        if (!isClosed) {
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

            val simplified = douglasPeucker(points, pointCount, epsilon = max(diag * 0.06f, 5f))
            val sCount = simplified.size / 2

            // Double-headed arrow: short start hook -> long straight shaft -> short end hook
            if (sCount in 4..6) {
                tryRecognizeDoubleArrow(points, pointCount, simplified, sCount, diag, totalLen)?.let { return it }
            }

            // Single-stroke XY Axes (3 simplified points: top -> corner -> right, ~90 deg)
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

            // Single-stroke Arrow: long straight shaft + sharp hook/v-head at the end
            if (sCount in 3..5) {
                val tipX = simplified[2]
                val tipY = simplified[3]
                val shaftLen = dist(sx, sy, tipX, tipY)
                val headLen = totalLen - shaftLen
                if (shaftLen >= diag * 0.65f && headLen in (shaftLen * 0.12f)..(shaftLen * 0.65f)) {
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

            // Open smooth circular/elliptical Arc (single consistent bend, zero inflections)
            tryRecognizeArc(points, pointCount, sx, sy, ex, ey, endGap, totalLen, diag)?.let { return it }

            return null
        }

        // 2. Closed shapes: SEMICIRCLE, TRIANGLE, DIAMOND, RECTANGLE, PARALLELOGRAM, CIRCLE_ELLIPSE
        val bboxPerimeter = 2f * (width + height)
        if (totalLen > bboxPerimeter * 1.45f) return null

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val rx = (width * 0.5f).coerceAtLeast(1f)
        val ry = (height * 0.5f).coerceAtLeast(1f)

        // Check Semicircle (flat diameter chord + arched dome on one side)
        tryRecognizeSemicircle(points, pointCount, minX, minY, maxX, maxY, totalLen, diag)?.let { return it }

        val ellipseError = computeEllipseNormalizedError(points, pointCount, cx, cy, rx, ry)
        val simplifiedClosed = simplifyClosedPolygon(points, pointCount, epsilon = max(diag * 0.075f, 6f))
        val vertexCount = simplifiedClosed.size / 2

        if (vertexCount == 3) {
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
            val pQuad = polygonPerimeter(simplifiedClosed, 4)
            if (pQuad > 0f && abs(totalLen - pQuad) / pQuad < 0.24f) {
                // Check Diamond (vertices near edge midpoints of bounding box)
                if (isDiamondQuad(simplifiedClosed, minX, minY, maxX, maxY)) {
                    return RecognizedShape(
                        shapeType = ShapeType.DIAMOND,
                        startX = minX,
                        startY = minY,
                        endX = maxX,
                        endY = maxY,
                        confidence = 0.89f,
                    )
                }

                // Check Rectangle (axis-aligned ~90 deg corners)
                val rightAngleCount = countRightAngles(simplifiedClosed, 4, toleranceDeg = 20f)
                if (rightAngleCount >= 3) {
                    return RecognizedShape(
                        shapeType = ShapeType.RECTANGLE,
                        startX = minX,
                        startY = minY,
                        endX = maxX,
                        endY = maxY,
                        confidence = 0.90f,
                    )
                }

                // Check Parallelogram (opposite sides parallel, slanted non-90 angles)
                if (isParallelogramQuad(simplifiedClosed)) {
                    return RecognizedShape(
                        shapeType = ShapeType.PARALLELOGRAM,
                        startX = minX,
                        startY = minY,
                        endX = maxX,
                        endY = maxY,
                        confidence = 0.87f,
                    )
                }
            }
        }

        // Check Circle / Ellipse
        val aspect = min(rx, ry) / max(rx, ry)
        if (ellipseError <= 0.145f && aspect >= 0.25f) {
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

    private fun tryRecognizeDoubleArrow(
        points: FloatArray,
        pointCount: Int,
        simplified: FloatArray,
        sCount: Int,
        diag: Float,
        totalLen: Float,
    ): RecognizedShape? {
        // Expect: [wingStart, tipStart, tipEnd, wingEnd] (or 1 extra wing segment at start/end)
        // Find the longest segment in simplified polyline -> candidate shaft
        var bestSeg = -1
        var bestLen = 0f
        for (i in 0 until sCount - 1) {
            val len = dist(simplified[i * 2], simplified[i * 2 + 1], simplified[(i + 1) * 2], simplified[(i + 1) * 2 + 1])
            if (len > bestLen) {
                bestLen = len
                bestSeg = i
            }
        }
        if (bestSeg < 1 || bestSeg > sCount - 3) return null
        if (bestLen < diag * 0.62f || totalLen > bestLen * 1.95f) return null

        val ax = simplified[bestSeg * 2]
        val ay = simplified[bestSeg * 2 + 1]
        val bx = simplified[(bestSeg + 1) * 2]
        val by = simplified[(bestSeg + 1) * 2 + 1]
        val prevX = simplified[(bestSeg - 1) * 2]
        val prevY = simplified[(bestSeg - 1) * 2 + 1]
        val nextX = simplified[(bestSeg + 2) * 2]
        val nextY = simplified[(bestSeg + 2) * 2 + 1]

        val hookStartLen = dist(prevX, prevY, ax, ay)
        val hookEndLen = dist(bx, by, nextX, nextY)
        if (hookStartLen !in (bestLen * 0.08f)..(bestLen * 0.45f)) return null
        if (hookEndLen !in (bestLen * 0.08f)..(bestLen * 0.45f)) return null

        val angleA = angleBetweenDeg(bx - ax, by - ay, prevX - ax, prevY - ay)
        val angleB = angleBetweenDeg(ax - bx, ay - by, nextX - bx, nextY - by)
        if (angleA !in 12f..62f || angleB !in 12f..62f) return null

        val idxA = nearestPointIndex(points, pointCount, ax, ay)
        val idxB = nearestPointIndex(points, pointCount, bx, by)
        if (idxB <= idxA + 1) return null
        var maxShaftDev = 0f
        for (i in idxA..idxB) {
            val d = pointToLineDist(points[i * 2], points[i * 2 + 1], ax, ay, bx, by)
            if (d > maxShaftDev) maxShaftDev = d
        }
        if (maxShaftDev > max(bestLen * 0.09f, 6f)) return null

        val (snappedBx, snappedBy) = snapAngleIfClose(ax, ay, bx, by, thresholdDeg = 6f)
        return RecognizedShape(
            shapeType = ShapeType.DOUBLE_ARROW,
            startX = ax,
            startY = ay,
            endX = snappedBx,
            endY = snappedBy,
            confidence = 0.87f,
        )
    }

    private fun tryRecognizeArc(
        points: FloatArray,
        pointCount: Int,
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        chordLen: Float,
        totalLen: Float,
        diag: Float,
    ): RecognizedShape? {
        if (pointCount < 8 || chordLen < diag * 0.50f) return null
        // Arc path length must be cleanly longer than chord (not a straight line) and not a loop/scribble
        if (totalLen < chordLen * 1.07f || totalLen > chordLen * 2.15f) return null

        // Check all points lie consistently on ONE side of the chord (zero inflections -> rejects waves!)
        val cdx = ex - sx
        val cdy = ey - sy
        var posMax = 0f
        var negMax = 0f
        var apexIdx = pointCount / 2
        var maxSignedAbs = 0f
        for (i in 1 until pointCount - 1) {
            val px = points[i * 2]
            val py = points[i * 2 + 1]
            val cross = (cdx * (py - sy) - cdy * (px - sx)) / chordLen
            if (cross > posMax) posMax = cross
            if (cross < negMax) negMax = cross
            if (abs(cross) > maxSignedAbs) {
                maxSignedAbs = abs(cross)
                apexIdx = i
            }
        }
        // Reject waves/S-curves that cross back across the chord significantly
        val minorSide = min(posMax, -negMax)
        if (minorSide > maxSignedAbs * 0.14f) return null

        // Bow height (sagitta) must be clear arc proportions
        if (maxSignedAbs < chordLen * 0.14f || maxSignedAbs > chordLen * 0.78f) return null

        // Verify monotonic curvature (turning sign along evenly spaced samples does not flip)
        val sampleCount = min(pointCount, 12)
        var posTurns = 0
        var negTurns = 0
        for (k in 1 until sampleCount - 1) {
            val i0 = ((k - 1) * (pointCount - 1)) / (sampleCount - 1)
            val i1 = (k * (pointCount - 1)) / (sampleCount - 1)
            val i2 = ((k + 1) * (pointCount - 1)) / (sampleCount - 1)
            val ux = points[i1 * 2] - points[i0 * 2]
            val uy = points[i1 * 2 + 1] - points[i0 * 2 + 1]
            val vx = points[i2 * 2] - points[i1 * 2]
            val vy = points[i2 * 2 + 1] - points[i1 * 2 + 1]
            val z = ux * vy - uy * vx
            if (z > 1f) posTurns++ else if (z < -1f) negTurns++
        }
        if (posTurns > 1 && negTurns > 1) return null

        // Fit circumcircle through (start, apex, end) and measure radial error
        val mx = points[apexIdx * 2]
        val my = points[apexIdx * 2 + 1]
        val circle = fitCircleThreePoints(sx, sy, mx, my, ex, ey) ?: return null
        val (ccx, ccy, radius) = circle
        if (radius < 12f || radius > diag * 6f) return null

        var sumErr = 0f
        for (i in 0 until pointCount) {
            val d = dist(points[i * 2], points[i * 2 + 1], ccx, ccy)
            sumErr += abs(d - radius) / radius
        }
        val avgErr = sumErr / pointCount
        if (avgErr > 0.14f) return null

        // Orient our canonical top-arching ARC shape along the chord angle (flipping 180° if arching downward)
        val chordMidX = (sx + ex) * 0.5f
        val chordMidY = (sy + ey) * 0.5f
        val archDown = posMax > -negMax
        val baseAngleRad = atan2(cdy.toDouble(), cdx.toDouble())
        val rotRad = if (archDown) baseAngleRad + PI else baseAngleRad
        val rotDeg = Math.toDegrees(rotRad).toFloat()

        // Normal pointing from chord midpoint toward apex
        val nx = -sin(rotRad).toFloat() * (-1f) // top of unrotated arc is -Y
        val ny = cos(rotRad).toFloat() * (-1f)
        val boxCenterX = chordMidX + nx * (maxSignedAbs * 0.5f)
        val boxCenterY = chordMidY + ny * (maxSignedAbs * 0.5f)
        val halfW = chordLen * 0.5f
        val halfH = maxSignedAbs * 0.5f

        return RecognizedShape(
            shapeType = ShapeType.ARC,
            startX = boxCenterX - halfW,
            startY = boxCenterY - halfH,
            endX = boxCenterX + halfW,
            endY = boxCenterY + halfH,
            rotationDeg = rotDeg,
            confidence = (1f - avgErr * 3f).coerceIn(0.65f, 0.95f),
        )
    }

    private fun tryRecognizeSemicircle(
        points: FloatArray,
        pointCount: Int,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        totalLen: Float,
        diag: Float,
    ): RecognizedShape? {
        if (pointCount < 12) return null
        // Look for a prominent straight flat chord spanning >= 28% of the perimeter
        val simplified = douglasPeucker(points, pointCount, epsilon = max(diag * 0.045f, 4f))
        val sCount = simplified.size / 2
        if (sCount < 4) return null

        var bestChordLen = 0f
        var bestChordIdx = -1
        for (i in 0 until sCount - 1) {
            val len = dist(simplified[i * 2], simplified[i * 2 + 1], simplified[(i + 1) * 2], simplified[(i + 1) * 2 + 1])
            if (len > bestChordLen) {
                bestChordLen = len
                bestChordIdx = i
            }
        }
        // Also check closing chord from last to first
        val closeLen = dist(simplified[(sCount - 1) * 2], simplified[(sCount - 1) * 2 + 1], simplified[0], simplified[1])
        val chordAx: Float
        val chordAy: Float
        val chordBx: Float
        val chordBy: Float
        if (closeLen > bestChordLen) {
            bestChordLen = closeLen
            chordAx = simplified[(sCount - 1) * 2]
            chordAy = simplified[(sCount - 1) * 2 + 1]
            chordBx = simplified[0]
            chordBy = simplified[1]
        } else if (bestChordIdx >= 0) {
            chordAx = simplified[bestChordIdx * 2]
            chordAy = simplified[bestChordIdx * 2 + 1]
            chordBx = simplified[(bestChordIdx + 1) * 2]
            chordBy = simplified[(bestChordIdx + 1) * 2 + 1]
        } else {
            return null
        }

        // Semicircle theoretical ratio: chord / (chord + pi*chord/2) = 1 / 2.5708 = 0.389
        val chordRatio = bestChordLen / totalLen
        if (chordRatio !in 0.27f..0.49f) return null

        val midX = (chordAx + chordBx) * 0.5f
        val midY = (chordAy + chordBy) * 0.5f
        val radius = bestChordLen * 0.5f
        if (radius < 14f) return null

        // Partition original points into flat-chord points vs dome points
        var domePoints = 0
        var domeRadialErrSum = 0f
        var domeMaxDist = 0f
        var domeSignedSideSum = 0f
        val cdx = chordBx - chordAx
        val cdy = chordBy - chordAy

        for (i in 0 until pointCount) {
            val px = points[i * 2]
            val py = points[i * 2 + 1]
            val perpToChord = pointToLineDist(px, py, chordAx, chordAy, chordBx, chordBy)
            if (perpToChord > radius * 0.18f) {
                domePoints++
                val r = dist(px, py, midX, midY)
                domeRadialErrSum += abs(r - radius) / radius
                if (perpToChord > domeMaxDist) domeMaxDist = perpToChord
                val signed = (cdx * (py - chordAy) - cdy * (px - chordAx)) / bestChordLen
                domeSignedSideSum += signed
            }
        }
        if (domePoints < 6) return null
        val avgDomeErr = domeRadialErrSum / domePoints
        // Must clearly be a rounded semicircular dome (not a sharp triangle!)
        if (avgDomeErr > 0.145f) return null
        if (domeMaxDist < radius * 0.68f || domeMaxDist > radius * 1.32f) return null

        // Check orientation: if chord is roughly horizontal and dome is on top, rotation = 0
        val archDown = domeSignedSideSum > 0f
        val baseAngleRad = atan2(cdy.toDouble(), cdx.toDouble())
        val rotRad = if (archDown) baseAngleRad + PI else baseAngleRad
        val rotDeg = normalizeSnapDeg(Math.toDegrees(rotRad).toFloat())

        return if (abs(rotDeg) < 10f) {
            RecognizedShape(
                shapeType = ShapeType.SEMICIRCLE,
                startX = minX,
                startY = minY,
                endX = maxX,
                endY = maxY,
                rotationDeg = 0f,
                confidence = (1f - avgDomeErr * 3f).coerceIn(0.7f, 0.95f),
            )
        } else {
            val nx = sin(rotRad).toFloat()
            val ny = -cos(rotRad).toFloat()
            val boxCenterX = midX + nx * (radius * 0.5f)
            val boxCenterY = midY + ny * (radius * 0.5f)
            RecognizedShape(
                shapeType = ShapeType.SEMICIRCLE,
                startX = boxCenterX - radius,
                startY = boxCenterY - radius * 0.5f,
                endX = boxCenterX + radius,
                endY = boxCenterY + radius * 0.5f,
                rotationDeg = rotDeg,
                confidence = (1f - avgDomeErr * 3f).coerceIn(0.7f, 0.95f),
            )
        }
    }

    private fun isDiamondQuad(
        quad: FloatArray,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
    ): Boolean {
        val w = (maxX - minX).coerceAtLeast(1f)
        val h = (maxY - minY).coerceAtLeast(1f)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val targets = arrayOf(
            cx to minY,
            maxX to cy,
            cx to maxY,
            minX to cy,
        )
        val tol = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.20f
        val matched = BooleanArray(4)
        for (v in 0 until 4) {
            val vx = quad[v * 2]
            val vy = quad[v * 2 + 1]
            var found = false
            for (t in 0 until 4) {
                if (!matched[t] && dist(vx, vy, targets[t].first, targets[t].second) <= tol) {
                    matched[t] = true
                    found = true
                    break
                }
            }
            if (!found) return false
        }
        return true
    }

    private fun isParallelogramQuad(quad: FloatArray): Boolean {
        val e0x = quad[2] - quad[0]; val e0y = quad[3] - quad[1]
        val e1x = quad[4] - quad[2]; val e1y = quad[5] - quad[3]
        val e2x = quad[6] - quad[4]; val e2y = quad[7] - quad[5]
        val e3x = quad[0] - quad[6]; val e3y = quad[1] - quad[7]

        val l0 = hypot(e0x.toDouble(), e0y.toDouble()).toFloat()
        val l1 = hypot(e1x.toDouble(), e1y.toDouble()).toFloat()
        val l2 = hypot(e2x.toDouble(), e2y.toDouble()).toFloat()
        val l3 = hypot(e3x.toDouble(), e3y.toDouble()).toFloat()
        if (minOf(l0, l1, l2, l3) < 12f) return false

        // Opposite edges must be roughly equal length and anti-parallel (angle near 180°)
        val r02 = min(l0, l2) / max(l0, l2)
        val r13 = min(l1, l3) / max(l1, l3)
        if (r02 < 0.72f || r13 < 0.72f) return false

        val oppAngle1 = angleBetweenDeg(e0x, e0y, -e2x, -e2y)
        val oppAngle2 = angleBetweenDeg(e1x, e1y, -e3x, -e3y)
        if (oppAngle1 > 18f || oppAngle2 > 18f) return false

        // Corner angles should be noticeably slanted (2 acute + 2 obtuse, not 90° rectangle)
        var acuteCount = 0
        var obtuseCount = 0
        for (i in 0 until 4) {
            val prev = (i + 3) % 4
            val next = (i + 1) % 4
            val deg = angleBetweenDeg(
                quad[prev * 2] - quad[i * 2],
                quad[prev * 2 + 1] - quad[i * 2 + 1],
                quad[next * 2] - quad[i * 2],
                quad[next * 2 + 1] - quad[i * 2 + 1],
            )
            if (deg in 42f..76f) acuteCount++
            if (deg in 104f..138f) obtuseCount++
        }
        return acuteCount >= 2 && obtuseCount >= 2
    }

    private fun fitCircleThreePoints(
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float,
    ): Triple<Float, Float, Float>? {
        val d = 2f * (x1 * (y2 - y3) + x2 * (y3 - y1) + x3 * (y1 - y2))
        if (abs(d) < 1e-3f) return null
        val x1Sq = x1 * x1 + y1 * y1
        val x2Sq = x2 * x2 + y2 * y2
        val x3Sq = x3 * x3 + y3 * y3
        val ux = (x1Sq * (y2 - y3) + x2Sq * (y3 - y1) + x3Sq * (y1 - y2)) / d
        val uy = (x1Sq * (x3 - x2) + x2Sq * (x1 - x3) + x3Sq * (x2 - x1)) / d
        val r = dist(ux, uy, x1, y1)
        return Triple(ux, uy, r)
    }

    private fun normalizeSnapDeg(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        val nearest90 = round(d / 90f) * 90f
        return if (abs(d - nearest90) <= 10f) nearest90 else d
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
        if (verts.size > 2 && dist(verts.first().first, verts.first().second, verts.last().first, verts.last().second) <= epsilon * 1.6f) {
            verts.removeAt(verts.lastIndex)
        }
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
