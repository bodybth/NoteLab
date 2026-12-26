package com.bodybth.notelab.core.engine

/**
 * Zero-allocation transient state for the Laser Pointer tool (`TRAIL` & `DOT`).
 *
 * Stores trail points in a fixed ring buffer of primitive arrays (`x`, `y`, `timestampMs`,
 * `strokeBreak`) and automatically fades out points older than [trailDurationMs] (~1.5s).
 * Strictly transient: never persisted, never added to SpatialGrid or UndoRedoManager.
 */
class LaserPointerState(
    private val capacity: Int = 512,
    val trailDurationMs: Long = 1500L,
) {
    private val xs = FloatArray(capacity)
    private val ys = FloatArray(capacity)
    private val times = LongArray(capacity)
    private val breaks = BooleanArray(capacity)

    private var head: Int = 0
    private var count: Int = 0

    var isDotActive: Boolean = false
        private set
    var dotX: Float = 0f
        private set
    var dotY: Float = 0f
        private set

    fun begin(docX: Float, docY: Float, nowMs: Long, isDotMode: Boolean) {
        dotX = docX
        dotY = docY
        isDotActive = true
        if (!isDotMode) {
            pushPoint(docX, docY, nowMs, isBreak = true)
        }
    }

    fun move(docX: Float, docY: Float, nowMs: Long, isDotMode: Boolean) {
        dotX = docX
        dotY = docY
        isDotActive = true
        if (!isDotMode) {
            if (count > 0) {
                val lastIdx = (head + count - 1) % capacity
                val dx = docX - xs[lastIdx]
                val dy = docY - ys[lastIdx]
                if (dx * dx + dy * dy < 1.5f) return
            }
            pushPoint(docX, docY, nowMs, isBreak = false)
        }
    }

    fun end() {
        isDotActive = false
    }

    fun clear() {
        head = 0
        count = 0
        isDotActive = false
    }

    fun pruneExpired(nowMs: Long): Boolean {
        while (count > 0 && nowMs - times[head] > trailDurationMs) {
            head = (head + 1) % capacity
            count--
        }
        return count > 0 || isDotActive
    }

    val trailCount: Int get() = count

    fun pointX(index: Int): Float = xs[(head + index) % capacity]
    fun pointY(index: Int): Float = ys[(head + index) % capacity]
    fun pointTime(index: Int): Long = times[(head + index) % capacity]
    fun isBreak(index: Int): Boolean = breaks[(head + index) % capacity]

    private fun pushPoint(x: Float, y: Float, nowMs: Long, isBreak: Boolean) {
        val idx = if (count < capacity) {
            val target = (head + count) % capacity
            count++
            target
        } else {
            val target = head
            head = (head + 1) % capacity
            target
        }
        xs[idx] = x
        ys[idx] = y
        times[idx] = nowMs
        breaks[idx] = isBreak
    }
}
