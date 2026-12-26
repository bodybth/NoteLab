package com.bodybth.notelab.core.engine

import android.graphics.Path

/**
 * Handles density-aware screen-space minimum-distance decimation and C1-continuous
 * Quadratic Bézier midpoint smoothing from the very first point of the stroke.
 *
 * All hot-path operations write directly into a caller-owned reusable [Path] with zero allocations.
 */
class StrokeSmoother(
    private val minDistanceScreenPx: Float = 2.0f,
) {
    private var lastAcceptedScreenX: Float = 0f
    private var lastAcceptedScreenY: Float = 0f
    private var hasLastPoint: Boolean = false

    fun reset() {
        hasLastPoint = false
    }

    /**
     * Decimates incoming screen samples before converting to world coordinates.
     * Always accepts the first point; subsequent points must be at least [minDistanceScreenPx] away
     * (typically ~1.5dp) so fast strokes retain curve fidelity while suppressing micro-jitter.
     */
    fun shouldAcceptScreenPoint(screenX: Float, screenY: Float): Boolean {
        if (!hasLastPoint) {
            lastAcceptedScreenX = screenX
            lastAcceptedScreenY = screenY
            hasLastPoint = true
            return true
        }
        val dx = screenX - lastAcceptedScreenX
        val dy = screenY - lastAcceptedScreenY
        val minSq = minDistanceScreenPx * minDistanceScreenPx
        if (dx * dx + dy * dy >= minSq) {
            lastAcceptedScreenX = screenX
            lastAcceptedScreenY = screenY
            return true
        }
        return false
    }

    companion object {
        /**
         * Recommended density-scaled decimation threshold (~1.5dp, clamped to [1.5px, 4.5px]).
         */
        fun recommendedMinDistancePx(density: Float): Float =
            (1.5f * density).coerceIn(1.5f, 4.5f)

        /**
         * Builds a C1-continuous Quadratic Bézier midpoint path into [outPath] without allocating objects.
         *
         * Key improvement for fast strokes:
         * - For `pointCount == 3`: draws a single smooth `quadTo(P1, P2)` from `P0` with zero flat prefix.
         * - For `pointCount >= 4`: starts directly with `quadTo(P1, mid(P1, P2))` instead of a straight
         *   `lineTo(mid(P0, P1))`, eliminating polygonal corners at the start of rapid curves while
         *   preserving exact C1 tangent continuity at every midpoint join `mid(P_i, P_{i+1})`.
         */
        fun buildSmoothPath(points: FloatArray, pointCount: Int, outPath: Path) {
            outPath.rewind()
            if (pointCount <= 0) return

            val x0 = points[0]
            val y0 = points[1]
            if (pointCount == 1) {
                outPath.moveTo(x0, y0)
                // Tiny sub-pixel offset ensures Paint.Cap.ROUND renders a crisp dot.
                outPath.lineTo(x0 + 0.01f, y0 + 0.01f)
                return
            }

            outPath.moveTo(x0, y0)
            if (pointCount == 2) {
                outPath.lineTo(points[2], points[3])
                return
            }

            if (pointCount == 3) {
                outPath.quadTo(points[2], points[3], points[4], points[5])
                return
            }

            // Smooth Quadratic Bézier from P0 directly into mid(P1, P2), continuing C1-smoothly
            // across all interior midpoints mid(P_i, P_{i+1}) and ending smoothly at P_{n-1}.
            for (i in 1 until pointCount - 2) {
                val ctrlX = points[i * 2]
                val ctrlY = points[i * 2 + 1]
                val nextX = points[(i + 1) * 2]
                val nextY = points[(i + 1) * 2 + 1]
                val midX = (ctrlX + nextX) * 0.5f
                val midY = (ctrlY + nextY) * 0.5f
                outPath.quadTo(ctrlX, ctrlY, midX, midY)
            }

            val secondLastIdx = (pointCount - 2) * 2
            val lastIdx = (pointCount - 1) * 2
            outPath.quadTo(
                points[secondLastIdx],
                points[secondLastIdx + 1],
                points[lastIdx],
                points[lastIdx + 1],
            )
        }

        /**
         * Zero-allocation LOD path builder for zoomed-out static tiles (`renderScale < 0.6f`).
         * Skips intermediate points closer than [minWorldStep] to the last emitted vertex so
         * 5,000+ dense strokes render dramatically faster on low-end tablets without visual loss.
         */
        fun buildSmoothPathLod(
            points: FloatArray,
            pointCount: Int,
            outPath: Path,
            minWorldStep: Float,
        ) {
            if (minWorldStep <= 0f || pointCount <= 4) {
                buildSmoothPath(points, pointCount, outPath)
                return
            }
            outPath.rewind()
            val x0 = points[0]
            val y0 = points[1]
            outPath.moveTo(x0, y0)
            var lastX = x0
            var lastY = y0
            val minSq = minWorldStep * minWorldStep
            val lastIdx = pointCount - 1
            for (i in 1 until lastIdx) {
                val px = points[i * 2]
                val py = points[i * 2 + 1]
                val dx = px - lastX
                val dy = py - lastY
                if (dx * dx + dy * dy >= minSq) {
                    outPath.lineTo(px, py)
                    lastX = px
                    lastY = py
                }
            }
            outPath.lineTo(points[lastIdx * 2], points[lastIdx * 2 + 1])
        }

        /** Pure-Kotlin vertex count estimator for unit-testing LOD vertex decimation. */
        fun countLodRetainedPoints(points: FloatArray, pointCount: Int, minWorldStep: Float): Int {
            if (pointCount <= 2 || minWorldStep <= 0f) return pointCount.coerceAtLeast(0)
            var retained = 1
            var lastX = points[0]
            var lastY = points[1]
            val minSq = minWorldStep * minWorldStep
            val lastIdx = pointCount - 1
            for (i in 1 until lastIdx) {
                val px = points[i * 2]
                val py = points[i * 2 + 1]
                val dx = px - lastX
                val dy = py - lastY
                if (dx * dx + dy * dy >= minSq) {
                    retained++
                    lastX = px
                    lastY = py
                }
            }
            return retained + 1
        }
    }
}
