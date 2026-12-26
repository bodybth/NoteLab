package com.bodybth.notelab.core.engine

import android.view.MotionEvent
import android.view.VelocityTracker
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.hypot

/**
 * Pure-Kotlin screen-space rectangle in [NoteCanvasView] local pixel coordinates.
 * Used for engine-level Wrist Guard coordinate rejection without Android `RectF` test stubs.
 */
data class ScreenRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom
}

/**
 * Capacitive stylus & finger input state machine with:
 * - Zero heap allocations on the `ACTION_MOVE` hot path.
 * - Anti-Palm-Jump grace window (ignores accidental palm touches mid-stroke).
 * - Engine-level Wrist Guard coordinate rejection (rejects primary & secondary touches inside
 *   [wristGuardRect] while allowing uninterrupted drawing outside it—even if a palm rests inside
 *   the guard first and the stylus lands on the canvas above it).
 * - Inertial fling tracking for Hand Mode and 2-finger PDF/Notebook scrolling.
 */
class TouchInputController(
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onTouchStartStopFling()
        fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long)
        fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long)
        fun onStrokeCommit(eventTimeMs: Long)
        fun onStrokeCancel()

        fun onEraseBegin(screenX: Float, screenY: Float, eventTimeMs: Long)
        fun onEraseMove(screenX: Float, screenY: Float, eventTimeMs: Long)
        fun onEraseEnd()

        fun onPanBy(deltaScreenX: Float, deltaScreenY: Float, eventTimeMs: Long)
        fun onPinchZoomPan(
            focusScreenX: Float,
            focusScreenY: Float,
            scaleFactor: Float,
            panDeltaX: Float,
            panDeltaY: Float,
            eventTimeMs: Long,
        )
        fun onViewportFling(velocityScreenX: Float, velocityScreenY: Float)
        fun onViewportGestureEnd()
    }

    private enum class Mode {
        IDLE,
        PENDING_GRACE,
        COMMITTED_DRAW,
        ERASING,
        HAND_PAN,
        TWO_FINGER_NAV,
    }

    var activeTool: ToolType = ToolType.PEN
    var zoomLocked: Boolean = false
    var zoomLockBlocksPan: Boolean = false
    var antiPalmGraceMs: Long = 80L
    var antiPalmDistancePx: Float = 24f

    /**
     * Live Wrist Guard protected region in [NoteCanvasView] local pixel coordinates (`null` when hidden).
     */
    var wristGuardRect: ScreenRect? = null

    private var mode: Mode = Mode.IDLE
    private var primaryPointerId: Int = INVALID_POINTER_ID
    private var secondaryPointerId: Int = INVALID_POINTER_ID

    // Pre-allocated primitive array tracking pointers rejected by wristGuardRect (zero GC allocations)
    private val ignoredGuardPointerIds = IntArray(MAX_IGNORED_GUARD_POINTERS)
    private var ignoredGuardPointerCount: Int = 0

    private var downTimeMs: Long = 0L
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastPanX: Float = 0f
    private var lastPanY: Float = 0f

    private var prevFocusX: Float = 0f
    private var prevFocusY: Float = 0f
    private var prevSpan: Float = 0f

    private var velocityTracker: VelocityTracker? = null

    fun isInsideWristGuard(x: Float, y: Float): Boolean =
        wristGuardRect?.contains(x, y) == true

    fun isIgnoredGuardPointer(pointerId: Int): Boolean {
        for (i in 0 until ignoredGuardPointerCount) {
            if (ignoredGuardPointerIds[i] == pointerId) return true
        }
        return false
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        val actionMasked = event.actionMasked
        val eventTime = event.eventTime

        return when (actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onPrimaryDown(
                    pointerId = event.getPointerId(0),
                    x = event.getX(0),
                    y = event.getY(0),
                    eventTime = eventTime,
                    rawEvent = event,
                )
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = event.actionIndex
                val newPointerId = event.getPointerId(actionIndex)
                val newX = event.getX(actionIndex)
                val newY = event.getY(actionIndex)
                val primaryIdx = if (primaryPointerId != INVALID_POINTER_ID) {
                    event.findPointerIndex(primaryPointerId)
                } else {
                    -1
                }
                val primaryX = if (primaryIdx >= 0) event.getX(primaryIdx) else null
                val primaryY = if (primaryIdx >= 0) event.getY(primaryIdx) else null

                onSecondaryPointerDown(
                    newPointerId = newPointerId,
                    newX = newX,
                    newY = newY,
                    primaryX = primaryX,
                    primaryY = primaryY,
                    eventTime = eventTime,
                    rawEvent = event,
                )
            }

            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.PENDING_GRACE, Mode.COMMITTED_DRAW, Mode.ERASING -> {
                        val pIdx = event.findPointerIndex(primaryPointerId)
                        if (pIdx < 0) return true

                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            val hx = event.getHistoricalX(pIdx, h)
                            val hy = event.getHistoricalY(pIdx, h)
                            val hTime = event.getHistoricalEventTime(h)
                            if (activeTool == ToolType.ERASER || mode == Mode.ERASING) {
                                callbacks.onEraseMove(hx, hy, hTime)
                            } else {
                                callbacks.onStrokePoint(hx, hy, hTime)
                            }
                        }

                        onPrimaryMove(
                            x = event.getX(pIdx),
                            y = event.getY(pIdx),
                            eventTime = eventTime,
                            rawEvent = event,
                        )
                    }

                    Mode.HAND_PAN -> {
                        val pIdx = event.findPointerIndex(primaryPointerId)
                        if (pIdx < 0) return true
                        onPrimaryMove(
                            x = event.getX(pIdx),
                            y = event.getY(pIdx),
                            eventTime = eventTime,
                            rawEvent = event,
                        )
                    }

                    Mode.TWO_FINGER_NAV -> {
                        val idx1 = event.findPointerIndex(primaryPointerId)
                        val idx2 = event.findPointerIndex(secondaryPointerId)
                        if (idx1 < 0 || idx2 < 0) return true
                        onTwoFingerMove(
                            x1 = event.getX(idx1),
                            y1 = event.getY(idx1),
                            x2 = event.getX(idx2),
                            y2 = event.getY(idx2),
                            eventTime = eventTime,
                            rawEvent = event,
                        )
                    }

                    Mode.IDLE -> ignoredGuardPointerCount > 0
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val upIndex = event.actionIndex
                val upPointerId = event.getPointerId(upIndex)
                val remainingId = when (upPointerId) {
                    primaryPointerId -> secondaryPointerId
                    secondaryPointerId -> primaryPointerId
                    else -> INVALID_POINTER_ID
                }
                val rIdx = if (remainingId != INVALID_POINTER_ID) event.findPointerIndex(remainingId) else -1
                val remX = if (rIdx >= 0) event.getX(rIdx) else null
                val remY = if (rIdx >= 0) event.getY(rIdx) else null

                onSecondaryPointerUp(
                    upPointerId = upPointerId,
                    remainingX = remX,
                    remainingY = remY,
                    eventTime = eventTime,
                )
            }

            MotionEvent.ACTION_UP -> {
                val upPointerId = if (event.pointerCount > 0) event.getPointerId(0) else INVALID_POINTER_ID
                onFinalUp(upPointerId, eventTime)
            }

            MotionEvent.ACTION_CANCEL -> onCancel()

            else -> false
        }
    }

    // ---- Pure-Kotlin testable touch state transitions ----

    fun onPrimaryDown(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        rawEvent: MotionEvent? = null,
    ): Boolean {
        clearIgnoredGuardPointers()
        if (isInsideWristGuard(x, y)) {
            addIgnoredGuardPointer(pointerId)
            mode = Mode.IDLE
            primaryPointerId = INVALID_POINTER_ID
            secondaryPointerId = INVALID_POINTER_ID
            return true
        }
        beginPrimaryGesture(pointerId, x, y, eventTime, rawEvent)
        return true
    }

    fun onSecondaryPointerDown(
        newPointerId: Int,
        newX: Float,
        newY: Float,
        primaryX: Float?,
        primaryY: Float?,
        eventTime: Long,
        rawEvent: MotionEvent? = null,
    ): Boolean {
        // Strictly reject any secondary palm/wrist touch landing inside the Wrist Guard!
        if (isIgnoredGuardPointer(newPointerId) || isInsideWristGuard(newX, newY)) {
            addIgnoredGuardPointer(newPointerId)
            return true
        }

        return when (mode) {
            // Palm rested inside Wrist Guard first (mode == IDLE), and stylus just touched above it!
            Mode.IDLE -> {
                beginPrimaryGesture(newPointerId, newX, newY, eventTime, rawEvent)
                true
            }

            Mode.COMMITTED_DRAW, Mode.ERASING -> true

            Mode.PENDING_GRACE -> {
                val elapsed = eventTime - downTimeMs
                val moved = if (primaryX != null && primaryY != null) {
                    hypot((primaryX - downX).toDouble(), (primaryY - downY).toDouble()).toFloat()
                } else {
                    0f
                }

                if (elapsed > antiPalmGraceMs || moved > antiPalmDistancePx) {
                    mode = if (activeTool == ToolType.ERASER) Mode.ERASING else Mode.COMMITTED_DRAW
                    return true
                }

                if (activeTool == ToolType.ERASER) {
                    callbacks.onEraseEnd()
                } else {
                    callbacks.onStrokeCancel()
                }
                if (zoomLocked && zoomLockBlocksPan) {
                    mode = Mode.IDLE
                    return true
                }
                initVelocityTracker(rawEvent)
                if (primaryX != null && primaryY != null) {
                    startTwoFingerNav(newPointerId, primaryX, primaryY, newX, newY)
                }
                true
            }

            Mode.HAND_PAN -> {
                if (zoomLocked && zoomLockBlocksPan) return true
                if (primaryX != null && primaryY != null) {
                    startTwoFingerNav(newPointerId, primaryX, primaryY, newX, newY)
                }
                true
            }

            Mode.TWO_FINGER_NAV -> true
        }
    }

    fun onPrimaryMove(
        x: Float,
        y: Float,
        eventTime: Long,
        rawEvent: MotionEvent? = null,
    ): Boolean {
        return when (mode) {
            Mode.PENDING_GRACE, Mode.COMMITTED_DRAW -> {
                if (mode == Mode.PENDING_GRACE) {
                    val elapsed = eventTime - downTimeMs
                    val dist = hypot((x - downX).toDouble(), (y - downY).toDouble()).toFloat()
                    if (elapsed > antiPalmGraceMs || dist > antiPalmDistancePx) {
                        mode = if (activeTool == ToolType.ERASER) Mode.ERASING else Mode.COMMITTED_DRAW
                    }
                }
                if (activeTool == ToolType.ERASER) {
                    callbacks.onEraseMove(x, y, eventTime)
                } else {
                    callbacks.onStrokePoint(x, y, eventTime)
                }
                true
            }

            Mode.ERASING -> {
                callbacks.onEraseMove(x, y, eventTime)
                true
            }

            Mode.HAND_PAN -> {
                if (zoomLocked && zoomLockBlocksPan) return true
                if (rawEvent != null) velocityTracker?.addMovement(rawEvent)
                val dx = x - lastPanX
                val dy = y - lastPanY
                lastPanX = x
                lastPanY = y
                callbacks.onPanBy(dx, dy, eventTime)
                true
            }

            Mode.TWO_FINGER_NAV -> true
            Mode.IDLE -> ignoredGuardPointerCount > 0
        }
    }

    fun onTwoFingerMove(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        eventTime: Long,
        rawEvent: MotionEvent? = null,
    ): Boolean {
        if (mode != Mode.TWO_FINGER_NAV) return ignoredGuardPointerCount > 0
        if (zoomLocked && zoomLockBlocksPan) return true
        if (rawEvent != null) velocityTracker?.addMovement(rawEvent)

        val focusX = (x1 + x2) * 0.5f
        val focusY = (y1 + y2) * 0.5f
        val span = hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()

        val scaleFactor = if (!zoomLocked && prevSpan > 10f && span > 10f) {
            (span / prevSpan).coerceIn(0.8f, 1.25f)
        } else {
            1.0f
        }

        val panDx = focusX - prevFocusX
        val panDy = focusY - prevFocusY

        prevFocusX = focusX
        prevFocusY = focusY
        if (span > 10f) {
            prevSpan = span
        }

        callbacks.onPinchZoomPan(
            focusScreenX = focusX,
            focusScreenY = focusY,
            scaleFactor = scaleFactor,
            panDeltaX = panDx,
            panDeltaY = panDy,
            eventTimeMs = eventTime,
        )
        return true
    }

    fun onSecondaryPointerUp(
        upPointerId: Int,
        remainingX: Float?,
        remainingY: Float?,
        eventTime: Long,
    ): Boolean {
        if (removeIgnoredGuardPointer(upPointerId)) {
            return true
        }

        if (mode == Mode.COMMITTED_DRAW || mode == Mode.PENDING_GRACE || mode == Mode.ERASING) {
            if (upPointerId == primaryPointerId) {
                finishActiveAction(eventTime, allowFling = false)
                resetActiveGestureOnly()
            }
            return true
        }

        if (mode == Mode.TWO_FINGER_NAV &&
            (upPointerId == primaryPointerId || upPointerId == secondaryPointerId)
        ) {
            if (activeTool == ToolType.HAND && remainingX != null && remainingY != null) {
                val remainingId = if (upPointerId == primaryPointerId) secondaryPointerId else primaryPointerId
                primaryPointerId = remainingId
                secondaryPointerId = INVALID_POINTER_ID
                lastPanX = remainingX
                lastPanY = remainingY
                mode = Mode.HAND_PAN
                return true
            }
            dispatchFlingOrEnd()
            resetActiveGestureOnly()
            return true
        }
        return true
    }

    fun onFinalUp(upPointerId: Int, eventTime: Long): Boolean {
        val wasBlocked = removeIgnoredGuardPointer(upPointerId)
        if (!wasBlocked && mode != Mode.IDLE) {
            finishActiveAction(eventTime, allowFling = true)
        }
        resetAllState()
        return true
    }

    fun onCancel(): Boolean {
        when (mode) {
            Mode.PENDING_GRACE, Mode.COMMITTED_DRAW -> {
                if (activeTool == ToolType.ERASER) {
                    callbacks.onEraseEnd()
                } else {
                    callbacks.onStrokeCancel()
                }
            }
            Mode.ERASING -> callbacks.onEraseEnd()
            Mode.HAND_PAN, Mode.TWO_FINGER_NAV -> callbacks.onViewportGestureEnd()
            Mode.IDLE -> Unit
        }
        resetAllState()
        return true
    }

    private fun beginPrimaryGesture(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        rawEvent: MotionEvent?,
    ) {
        callbacks.onTouchStartStopFling()
        primaryPointerId = pointerId
        secondaryPointerId = INVALID_POINTER_ID
        downTimeMs = eventTime
        downX = x
        downY = y
        lastPanX = x
        lastPanY = y

        mode = when (activeTool) {
            ToolType.HAND -> {
                initVelocityTracker(rawEvent)
                Mode.HAND_PAN
            }
            ToolType.ERASER -> {
                callbacks.onEraseBegin(x, y, eventTime)
                Mode.PENDING_GRACE
            }
            ToolType.PEN, ToolType.PENCIL, ToolType.HIGHLIGHTER,
            ToolType.SHAPES, ToolType.LASSO, ToolType.LASER -> {
                callbacks.onStrokeBegin(x, y, eventTime)
                Mode.PENDING_GRACE
            }
        }
    }

    private fun initVelocityTracker(event: MotionEvent?) {
        velocityTracker?.recycle()
        velocityTracker = if (event != null) {
            VelocityTracker.obtain().apply { addMovement(event) }
        } else {
            null
        }
    }

    private fun startTwoFingerNav(
        newPointerId: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
    ) {
        secondaryPointerId = newPointerId
        prevFocusX = (x1 + x2) * 0.5f
        prevFocusY = (y1 + y2) * 0.5f
        prevSpan = hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
        mode = Mode.TWO_FINGER_NAV
    }

    private fun finishActiveAction(eventTime: Long, allowFling: Boolean) {
        when (mode) {
            Mode.PENDING_GRACE, Mode.COMMITTED_DRAW -> {
                if (activeTool == ToolType.ERASER) {
                    callbacks.onEraseEnd()
                } else {
                    callbacks.onStrokeCommit(eventTime)
                }
            }
            Mode.ERASING -> callbacks.onEraseEnd()
            Mode.HAND_PAN, Mode.TWO_FINGER_NAV -> {
                if (allowFling) dispatchFlingOrEnd() else callbacks.onViewportGestureEnd()
            }
            Mode.IDLE -> Unit
        }
    }

    private fun dispatchFlingOrEnd() {
        val vt = velocityTracker
        if (vt != null && !(zoomLocked && zoomLockBlocksPan)) {
            vt.computeCurrentVelocity(1000, 12_000f)
            val vx = vt.xVelocity
            val vy = vt.yVelocity
            if (hypot(vx.toDouble(), vy.toDouble()) > 260.0) {
                callbacks.onViewportFling(vx, vy)
                return
            }
        }
        callbacks.onViewportGestureEnd()
    }

    private fun resetActiveGestureOnly() {
        mode = Mode.IDLE
        primaryPointerId = INVALID_POINTER_ID
        secondaryPointerId = INVALID_POINTER_ID
        prevSpan = 0f
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun resetAllState() {
        resetActiveGestureOnly()
        clearIgnoredGuardPointers()
    }

    private fun addIgnoredGuardPointer(pointerId: Int) {
        for (i in 0 until ignoredGuardPointerCount) {
            if (ignoredGuardPointerIds[i] == pointerId) return
        }
        if (ignoredGuardPointerCount < MAX_IGNORED_GUARD_POINTERS) {
            ignoredGuardPointerIds[ignoredGuardPointerCount++] = pointerId
        }
    }

    private fun removeIgnoredGuardPointer(pointerId: Int): Boolean {
        for (i in 0 until ignoredGuardPointerCount) {
            if (ignoredGuardPointerIds[i] == pointerId) {
                ignoredGuardPointerIds[i] = ignoredGuardPointerIds[ignoredGuardPointerCount - 1]
                ignoredGuardPointerCount--
                return true
            }
        }
        return false
    }

    private fun clearIgnoredGuardPointers() {
        ignoredGuardPointerCount = 0
    }

    companion object {
        const val INVALID_POINTER_ID = MotionEvent.INVALID_POINTER_ID
        private const val MAX_IGNORED_GUARD_POINTERS = 8
    }
}
