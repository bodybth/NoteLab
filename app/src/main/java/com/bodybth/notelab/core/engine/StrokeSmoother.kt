package com.bodybth.notelab.core.engine

import android.graphics.Path

/**
 * Handles screen-space minimum-distance decimation and Quadratic Bézier midpoint smoothing.
 * All hot-path operations write directly into a caller-owned reusable [Path] with zero allocations.
 */
class StrokeSmoother(
    private val minDistanceScreenPx: Float = 1.5f,
) {
    private var lastAcceptedScreenX: Float = 0f
    private var lastAcceptedScreenY: Float = 0f
    private var hasLastPoint: Boolean = false

    fun reset() {
        hasLastPoint = false
    }

    /**
     * Decimates incoming screen samples before converting to world coordinates.
     * Always accepts the first point; subsequent points must be at least [minDistanceScreenPx] away.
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
         * Builds a smooth Quadratic Bézier midpoint path into [outPath] without allocating objects.
         */
        fun buildSmoothPath(points: FloatArray, pointCount: Int, outPath: Path) {
            outPath.rewind()
            if (pointCount <= 0) return

            val x0 = points[0]
            val y0 = points[1]
            if (pointCount == 1) {
                outPath.moveTo(x0, y0)
                // Tiny sub-pixel offset ensures Paint.Cap.ROUND draws a crisp dot.
                outPath.lineTo(x0 + 0.01f, y0 + 0.01f)
                return
            }

            outPath.moveTo(x0, y0)
            if (pointCount == 2) {
                outPath.lineTo(points[2], points[3])
                return
            }

            var prevX = x0
            var prevY = y0
            for (i in 1 until pointCount - 1) {
                val currX = points[i * 2]
                val currY = points[i * 2 + 1]
                val midX = (prevX + currX) * 0.5f
                val midY = (prevY + currY) * 0.5f
                if (i == 1) {
                    outPath.lineTo(midX, midY)
                } else {
                    outPath.quadTo(prevX, prevY, midX, midY)
                }
                prevX = currX
                prevY = currY
            }
            val lastX = points[(pointCount - 1) * 2]
            val lastY = points[(pointCount - 1) * 2 + 1]
            outPath.quadTo(prevX, prevY, lastX, lastY)
        }
    }
}
