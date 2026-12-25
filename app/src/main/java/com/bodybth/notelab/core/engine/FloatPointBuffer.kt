package com.bodybth.notelab.core.engine

/**
 * Pre-allocated, growable primitive FloatArray buffer storing interleaved `(x, y)` coordinates.
 * Designed for zero heap allocations on the `ACTION_MOVE` hot path.
 */
class FloatPointBuffer(initialCapacityPoints: Int = 512) {
    private var data = FloatArray(initialCapacityPoints * 2)

    var pointCount: Int = 0
        private set

    val floatCount: Int
        get() = pointCount * 2

    val rawArray: FloatArray
        get() = data

    fun reset() {
        pointCount = 0
    }

    fun append(x: Float, y: Float) {
        val requiredFloats = (pointCount + 1) * 2
        if (requiredFloats > data.size) {
            val newSize = (data.size * 2).coerceAtLeast(requiredFloats)
            data = data.copyOf(newSize)
        }
        val idx = pointCount * 2
        data[idx] = x
        data[idx + 1] = y
        pointCount++
    }

    fun getX(index: Int): Float = data[index * 2]
    fun getY(index: Int): Float = data[index * 2 + 1]

    fun lastX(): Float = data[(pointCount - 1) * 2]
    fun lastY(): Float = data[(pointCount - 1) * 2 + 1]

    /**
     * Copies only the active points into a tightly sized array when committing a stroke.
     */
    fun toTrimmedArray(): FloatArray = data.copyOf(pointCount * 2)
}
