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

    fun containsBuffered(x: Float, y: Float, bufferPx: Float): Boolean =
        x >= left - bufferPx && x <= right + bufferPx && y >= top - bufferPx && y <= bottom + bufferPx
}

/**
 * Capacitive stylus & finger input state machine with:
 * - Zero heap allocations on the `ACTION_MOVE` hot path.
 * - Strict `pointerId` tracking (`activeDrawingPointerId`) — NEVER reads `event.x`/`event.y` or
 *   raw index `0` during multi-touch `ACTION_MOVE`.
 * - Anti-Palm-Jump grace window + sticky ignored pointer set (once ignored, never promoted).
 * - Wrist Guard coordinate rejection with a 16dp edge safety buffer for secondary palm contacts.
 * - Anti-Teleport Spike Guard rejecting single-frame capacitive bleed jumps (`> 110dp` in `< 40ms`).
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
        fun onTwoFingerTap() {}
        fun onThreeFingerTap() {}
        fun onHandDoubleTap(screenX: Float, screenY: Float) {}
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
    var multiFingerTapSlopPx: Float = 28f
    var multiFingerTapTimeoutMs: Long = 320L

    /**
     * Safety buffer (~16dp) expanding the Wrist Guard boundary for secondary contacts
     * (`ACTION_POINTER_DOWN`) so palm flesh near the top lip never starts a phantom stroke.
     */
    var guardEdgeBufferPx: Float = 24f

    /**
     * Maximum believable single-sample travel (~110dp) within [antiTeleportWindowMs] (< 40ms).
     * Rejects capacitive touch-controller bleed spikes that otherwise draw sudden long straight lines.
     */
    var antiTeleportJumpPx: Float = 220f
    var antiTeleportWindowMs: Long = 40L

    /**
     * Live Wrist Guard protected region in [NoteCanvasView] local pixel coordinates (`null` when hidden).
     */
    var wristGuardRect: ScreenRect? = null

    private var mode: Mode = Mode.IDLE
    private var activeDrawingPointerId: Int = INVALID_POINTER_ID
    private var secondaryPointerId: Int = INVALID_POINTER_ID

    // Pre-allocated primitive array tracking pointers rejected by wristGuardRect or mid-stroke palm
    private val ignoredGuardPointerIds = IntArray(MAX_IGNORED_GUARD_POINTERS)
    private var ignoredGuardPointerCount: Int = 0

    // Zero-allocation Phase 6 multi-finger tap & Hand double-tap tracking (strictly excludes guard pointers)
    private var tapMaxNonGuardPointers: Int = 0
    private var tapGestureStartMs: Long = 0L
    private var tapTotalTravelPx: Float = 0f
    private var tapDisqualified: Boolean = false
    private var thirdTapPointerId: Int = INVALID_POINTER_ID
    private var lastHandTapTimeMs: Long = 0L
    private var lastHandTapX: Float = 0f
    private var lastHandTapY: Float = 0f

    private var downTimeMs: Long = 0L
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastAcceptedStrokeX: Float = 0f
    private var lastAcceptedStrokeY: Float = 0f
    private var lastAcceptedStrokeTimeMs: Long = 0L
    private var hasLastAcceptedSample: Boolean = false

    private var lastPanX: Float = 0f
    private var lastPanY: Float = 0f

    private var prevFocusX: Float = 0f
    private var prevFocusY: Float = 0f
    private var prevSpan: Float = 0f

    private var velocityTracker: VelocityTracker? = null

    fun currentActiveDrawingPointerId(): Int = activeDrawingPointerId

    fun isInsideWristGuard(x: Float, y: Float): Boolean =
        wristGuardRect?.contains(x, y) == true

    fun isInsideWristGuardBuffered(x: Float, y: Float): Boolean =
        wristGuardRect?.containsBuffered(x, y, guardEdgeBufferPx) == true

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
                val actionIdx = event.actionIndex
                onPrimaryDown(
                    pointerId = event.getPointerId(actionIdx),
                    x = event.getX(actionIdx),
                    y = event.getY(actionIdx),
                    eventTime = eventTime,
                    rawEvent = event,
                )
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = event.actionIndex
                val newPointerId = event.getPointerId(actionIndex)
                val newX = event.getX(actionIndex)
                val newY = event.getY(actionIndex)
                val activeIdx = if (activeDrawingPointerId != INVALID_POINTER_ID) {
                    event.findPointerIndex(activeDrawingPointerId)
                } else {
                    -1
                }
                val primaryX = if (activeIdx >= 0) event.getX(activeIdx) else null
                val primaryY = if (activeIdx >= 0) event.getY(activeIdx) else null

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
                        // STRICT pointerId lookup: NEVER read event.x / event.y or index 0!
                        if (activeDrawingPointerId == INVALID_POINTER_ID) return true
                        val activeIdx = event.findPointerIndex(activeDrawingPointerId)
                        if (activeIdx < 0) return true

                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            val hx = event.getHistoricalX(activeIdx, h)
                            val hy = event.getHistoricalY(activeIdx, h)
                            val hTime = event.getHistoricalEventTime(h)
                            onPrimaryMoveForPointer(
                                pointerId = activeDrawingPointerId,
                                x = hx,
                                y = hy,
                                eventTime = hTime,
                                rawEvent = null,
                            )
                        }

                        onPrimaryMoveForPointer(
                            pointerId = activeDrawingPointerId,
                            x = event.getX(activeIdx),
                            y = event.getY(activeIdx),
                            eventTime = eventTime,
                            rawEvent = event,
                        )
                    }

                    Mode.HAND_PAN -> {
                        if (activeDrawingPointerId == INVALID_POINTER_ID) return true
                        val activeIdx = event.findPointerIndex(activeDrawingPointerId)
                        if (activeIdx < 0) return true
                        onPrimaryMoveForPointer(
                            pointerId = activeDrawingPointerId,
                            x = event.getX(activeIdx),
                            y = event.getY(activeIdx),
                            eventTime = eventTime,
                            rawEvent = event,
                        )
                    }

                    Mode.TWO_FINGER_NAV -> {
                        val idx1 = event.findPointerIndex(activeDrawingPointerId)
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
                    activeDrawingPointerId -> secondaryPointerId
                    secondaryPointerId -> activeDrawingPointerId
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
                val upIdx = event.actionIndex
                val upPointerId = if (upIdx in 0 until event.pointerCount) {
                    event.getPointerId(upIdx)
                } else {
                    INVALID_POINTER_ID
                }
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
            activeDrawingPointerId = INVALID_POINTER_ID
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
        // Strictly reject any secondary palm/wrist touch landing inside the Wrist Guard OR its 16dp buffer!
        if (isIgnoredGuardPointer(newPointerId) || isInsideWristGuardBuffered(newX, newY)) {
            addIgnoredGuardPointer(newPointerId)
            return true
        }

        return when (mode) {
            // Palm rested inside Wrist Guard first (mode == IDLE), and stylus just touched above it!
            Mode.IDLE -> {
                beginPrimaryGesture(newPointerId, newX, newY, eventTime, rawEvent)
                true
            }

            // Already committed to drawing/erasing -> permanently ignore this secondary palm pointer until lift
            Mode.COMMITTED_DRAW, Mode.ERASING -> {
                addIgnoredGuardPointer(newPointerId)
                true
            }

            Mode.PENDING_GRACE -> {
                val elapsed = eventTime - downTimeMs
                val moved = if (primaryX != null && primaryY != null) {
                    hypot((primaryX - downX).toDouble(), (primaryY - downY).toDouble()).toFloat()
                } else {
                    0f
                }

                if (elapsed > antiPalmGraceMs || moved > antiPalmDistancePx) {
                    mode = if (activeTool == ToolType.ERASER) Mode.ERASING else Mode.COMMITTED_DRAW
                    addIgnoredGuardPointer(newPointerId)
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

            Mode.TWO_FINGER_NAV -> {
                if (!tapDisqualified &&
                    thirdTapPointerId == INVALID_POINTER_ID &&
                    eventTime - tapGestureStartMs <= multiFingerTapTimeoutMs
                ) {
                    thirdTapPointerId = newPointerId
                    tapMaxNonGuardPointers = 3
                } else {
                    tapDisqualified = true
                    addIgnoredGuardPointer(newPointerId)
                }
                true
            }
        }
    }

    /**
     * Convenience overload for existing unit tests: delivers a move event for the currently active
     * drawing pointer.
     */
    fun onPrimaryMove(
        x: Float,
        y: Float,
        eventTime: Long,
        rawEvent: MotionEvent? = null,
    ): Boolean = onPrimaryMoveForPointer(
        pointerId = activeDrawingPointerId,
        x = x,
        y = y,
        eventTime = eventTime,
        rawEvent = rawEvent,
    )

    /**
     * Strict pointerId-checked move handler. Rejects moves from ignored pointers or mismatched
     * pointer IDs, and filters anomalous capacitive teleport spikes (`> 110dp` in `< 40ms`).
     */
    fun onPrimaryMoveForPointer(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        rawEvent: MotionEvent? = null,
    ): Boolean {
        if (pointerId == INVALID_POINTER_ID || isIgnoredGuardPointer(pointerId) || pointerId != activeDrawingPointerId) {
            return ignoredGuardPointerCount > 0
        }

        return when (mode) {
            Mode.PENDING_GRACE, Mode.COMMITTED_DRAW -> {
                if (isAnomalousTeleportSpike(x, y, eventTime)) {
                    return true
                }
                val distFromDown = hypot((x - downX).toDouble(), (y - downY).toDouble()).toFloat()
                if (distFromDown > multiFingerTapSlopPx) {
                    tapDisqualified = true
                }
                if (mode == Mode.PENDING_GRACE) {
                    val elapsed = eventTime - downTimeMs
                    if (elapsed > antiPalmGraceMs || distFromDown > antiPalmDistancePx) {
                        mode = if (activeTool == ToolType.ERASER) Mode.ERASING else Mode.COMMITTED_DRAW
                    }
                }
                recordAcceptedSample(x, y, eventTime)
                if (activeTool == ToolType.ERASER) {
                    callbacks.onEraseMove(x, y, eventTime)
                } else {
                    callbacks.onStrokePoint(x, y, eventTime)
                }
                true
            }

            Mode.ERASING -> {
                if (isAnomalousTeleportSpike(x, y, eventTime)) {
                    return true
                }
                tapDisqualified = true
                recordAcceptedSample(x, y, eventTime)
                callbacks.onEraseMove(x, y, eventTime)
                true
            }

            Mode.HAND_PAN -> {
                if (zoomLocked && zoomLockBlocksPan) return true
                if (rawEvent != null) velocityTracker?.addMovement(rawEvent)
                val dx = x - lastPanX
                val dy = y - lastPanY
                tapTotalTravelPx += hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (tapTotalTravelPx > multiFingerTapSlopPx) tapDisqualified = true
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
        val spanDelta = kotlin.math.abs(span - prevSpan)
        tapTotalTravelPx += hypot(panDx.toDouble(), panDy.toDouble()).toFloat() + spanDelta * 0.5f
        if (tapTotalTravelPx > multiFingerTapSlopPx) {
            tapDisqualified = true
        }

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

        if (upPointerId == thirdTapPointerId) {
            thirdTapPointerId = INVALID_POINTER_ID
            return true
        }

        if (mode == Mode.COMMITTED_DRAW || mode == Mode.PENDING_GRACE || mode == Mode.ERASING) {
            if (upPointerId == activeDrawingPointerId) {
                finishActiveAction(eventTime, allowFling = false)
                resetActiveGestureOnly()
            }
            return true
        }

        if (mode == Mode.TWO_FINGER_NAV &&
            (upPointerId == activeDrawingPointerId || upPointerId == secondaryPointerId)
        ) {
            val tapFired = tryFireMultiFingerTap(eventTime)
            if (tapFired) {
                callbacks.onViewportGestureEnd()
                resetActiveGestureOnly()
                return true
            }
            if (activeTool == ToolType.HAND && remainingX != null && remainingY != null) {
                val remainingId = if (upPointerId == activeDrawingPointerId) secondaryPointerId else activeDrawingPointerId
                activeDrawingPointerId = remainingId
                secondaryPointerId = INVALID_POINTER_ID
                lastPanX = remainingX
                lastPanY = remainingY
                tapDisqualified = true
                mode = Mode.HAND_PAN
                return true
            }
            dispatchFlingOrEnd()
            resetActiveGestureOnly()
            return true
        }

        if (mode == Mode.HAND_PAN && upPointerId == activeDrawingPointerId) {
            val doubleTapped = tryFireHandDoubleTap(eventTime)
            if (doubleTapped) {
                callbacks.onViewportGestureEnd()
            } else {
                dispatchFlingOrEnd()
            }
            resetActiveGestureOnly()
            return true
        }
        return true
    }

    fun onFinalUp(upPointerId: Int, eventTime: Long): Boolean {
        val wasBlocked = removeIgnoredGuardPointer(upPointerId)
        if (!wasBlocked && mode != Mode.IDLE &&
            (upPointerId == activeDrawingPointerId || upPointerId == secondaryPointerId || upPointerId == INVALID_POINTER_ID)
        ) {
            val tapFired = when (mode) {
                Mode.TWO_FINGER_NAV -> tryFireMultiFingerTap(eventTime)
                Mode.HAND_PAN -> tryFireHandDoubleTap(eventTime)
                else -> false
            }
            if (tapFired) {
                callbacks.onViewportGestureEnd()
            } else {
                finishActiveAction(eventTime, allowFling = true)
            }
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

    private fun tryFireMultiFingerTap(eventTime: Long): Boolean {
        if (tapDisqualified) return false
        val dt = eventTime - tapGestureStartMs
        if (dt !in 0L..multiFingerTapTimeoutMs || tapTotalTravelPx > multiFingerTapSlopPx) return false
        return when (tapMaxNonGuardPointers) {
            3 -> {
                tapDisqualified = true
                callbacks.onThreeFingerTap()
                true
            }
            2 -> {
                tapDisqualified = true
                callbacks.onTwoFingerTap()
                true
            }
            else -> false
        }
    }

    private fun tryFireHandDoubleTap(eventTime: Long): Boolean {
        if (activeTool != ToolType.HAND || tapDisqualified || tapMaxNonGuardPointers != 1) return false
        val dt = eventTime - tapGestureStartMs
        if (dt !in 0L..multiFingerTapTimeoutMs || tapTotalTravelPx > multiFingerTapSlopPx) return false
        val sinceLast = eventTime - lastHandTapTimeMs
        val distToLast = hypot((downX - lastHandTapX).toDouble(), (downY - lastHandTapY).toDouble()).toFloat()
        return if (lastHandTapTimeMs > 0L && sinceLast in 1L..340L && distToLast <= multiFingerTapSlopPx * 2.5f) {
            lastHandTapTimeMs = 0L
            callbacks.onHandDoubleTap(downX, downY)
            true
        } else {
            lastHandTapTimeMs = eventTime
            lastHandTapX = downX
            lastHandTapY = downY
            false
        }
    }

    private fun isAnomalousTeleportSpike(x: Float, y: Float, eventTime: Long): Boolean {
        if (!hasLastAcceptedSample) return false
        val dt = eventTime - lastAcceptedStrokeTimeMs
        val jump = hypot((x - lastAcceptedStrokeX).toDouble(), (y - lastAcceptedStrokeY).toDouble()).toFloat()
        if (jump > antiTeleportJumpPx && dt in 0L..antiTeleportWindowMs) {
            return true
        }
        // Also discard any sudden jump directly into the wrist guard while a palm is resting on it
        if (ignoredGuardPointerCount > 0 && isInsideWristGuard(x, y) && jump > antiPalmDistancePx * 1.5f) {
            return true
        }
        return false
    }

    private fun recordAcceptedSample(x: Float, y: Float, eventTime: Long) {
        lastAcceptedStrokeX = x
        lastAcceptedStrokeY = y
        lastAcceptedStrokeTimeMs = eventTime
        hasLastAcceptedSample = true
    }

    private fun beginPrimaryGesture(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        rawEvent: MotionEvent?,
    ) {
        callbacks.onTouchStartStopFling()
        activeDrawingPointerId = pointerId
        secondaryPointerId = INVALID_POINTER_ID
        thirdTapPointerId = INVALID_POINTER_ID
        tapMaxNonGuardPointers = 1
        tapGestureStartMs = eventTime
        tapTotalTravelPx = 0f
        tapDisqualified = false
        downTimeMs = eventTime
        downX = x
        downY = y
        recordAcceptedSample(x, y, eventTime)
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
            ToolType.SHAPES, ToolType.LASSO, ToolType.LASER, ToolType.TEXT, ToolType.PDF_SELECT -> {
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
        if (tapMaxNonGuardPointers < 2) {
            tapMaxNonGuardPointers = 2
        }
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
        activeDrawingPointerId = INVALID_POINTER_ID
        secondaryPointerId = INVALID_POINTER_ID
        thirdTapPointerId = INVALID_POINTER_ID
        tapMaxNonGuardPointers = 0
        tapTotalTravelPx = 0f
        tapDisqualified = false
        hasLastAcceptedSample = false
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
