package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.WorldBounds

/**
 * Pure-Kotlin state for the Zoom Box magnified precision writing panel.
 *
 * Tracks the target frame in document coordinates (or world coordinates for Infinite Canvas),
 * magnification zoom factor (`1.5x..4.0x`), row start left margin for carriage return (`↵`),
 * and Auto-Advance state.
 */
data class ZoomBoxState(
    val isEnabled: Boolean = false,
    val targetBounds: WorldBounds = WorldBounds(40f, 80f, 340f, 200f),
    val zoomFactor: Float = 2.5f,
    val rowStartLeft: Float = 40f,
    val autoAdvanceEnabled: Boolean = true,
) {
    fun withZoom(newZoom: Float, panelAspect: Float): ZoomBoxState {
        val clamped = newZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val scaleRatio = zoomFactor / clamped
        val cx = targetBounds.centerX
        val cy = targetBounds.centerY
        val newW = (targetBounds.width * scaleRatio).coerceIn(MIN_FRAME_WIDTH, MAX_FRAME_WIDTH)
        val newH = (newW / panelAspect.coerceIn(1.2f, 5.0f)).coerceIn(MIN_FRAME_HEIGHT, MAX_FRAME_HEIGHT)
        return copy(
            zoomFactor = clamped,
            targetBounds = WorldBounds(
                left = cx - newW * 0.5f,
                top = cy - newH * 0.5f,
                right = cx + newW * 0.5f,
                bottom = cy + newH * 0.5f,
            ),
        )
    }

    fun moveBy(dx: Float, dy: Float, updateRowStart: Boolean = true): ZoomBoxState {
        val moved = WorldBounds(
            left = targetBounds.left + dx,
            top = targetBounds.top + dy,
            right = targetBounds.right + dx,
            bottom = targetBounds.bottom + dy,
        )
        return copy(
            targetBounds = moved,
            rowStartLeft = if (updateRowStart) moved.left else rowStartLeft,
        )
    }

    fun stepRight(stepFraction: Float = 0.65f): ZoomBoxState =
        moveBy(dx = targetBounds.width * stepFraction, dy = 0f, updateRowStart = false)

    fun stepLeft(stepFraction: Float = 0.65f): ZoomBoxState =
        moveBy(dx = -targetBounds.width * stepFraction, dy = 0f, updateRowStart = false)

    fun carriageReturn(lineOverlapFraction: Float = 0.85f): ZoomBoxState {
        val w = targetBounds.width
        val h = targetBounds.height
        val newTop = targetBounds.top + h * lineOverlapFraction
        return copy(
            targetBounds = WorldBounds(
                left = rowStartLeft,
                top = newTop,
                right = rowStartLeft + w,
                bottom = newTop + h,
            ),
        )
    }

    fun resizeTo(newWidth: Float, newHeight: Float): ZoomBoxState {
        val w = newWidth.coerceIn(MIN_FRAME_WIDTH, MAX_FRAME_WIDTH)
        val h = newHeight.coerceIn(MIN_FRAME_HEIGHT, MAX_FRAME_HEIGHT)
        return copy(
            targetBounds = WorldBounds(
                left = targetBounds.left,
                top = targetBounds.top,
                right = targetBounds.left + w,
                bottom = targetBounds.top + h,
            ),
        )
    }

    fun clampToBounds(bounds: WorldBounds?): ZoomBoxState {
        if (bounds == null) return this
        val w = targetBounds.width
        val h = targetBounds.height
        val maxLeft = (bounds.right - w).coerceAtLeast(bounds.left)
        val maxTop = (bounds.bottom - h).coerceAtLeast(bounds.top)
        val clampedLeft = targetBounds.left.coerceIn(bounds.left, maxLeft)
        val clampedTop = targetBounds.top.coerceIn(bounds.top, maxTop)
        return copy(
            targetBounds = WorldBounds(clampedLeft, clampedTop, clampedLeft + w, clampedTop + h),
        )
    }

    companion object {
        const val MIN_ZOOM = 1.5f
        const val MAX_ZOOM = 4.0f
        const val MIN_FRAME_WIDTH = 80f
        const val MAX_FRAME_WIDTH = 900f
        const val MIN_FRAME_HEIGHT = 40f
        const val MAX_FRAME_HEIGHT = 500f
    }
}
