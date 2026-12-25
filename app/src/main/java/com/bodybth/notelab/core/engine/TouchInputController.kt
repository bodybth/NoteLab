package com.bodybth.notelab.core.engine

import android.view.MotionEvent
import android.view.VelocityTracker
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.hypot

/**
 * Capacitive stylus & finger input state machine with inertial fling tracking for Hand Mode
 * and 2-finger PDF scrolling.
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

    private var mode: Mode = Mode.IDLE
    private var primaryPointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var secondaryPointerId: Int = MotionEvent.INVALID_POINTER_ID

    private var downTimeMs: Long = 0L
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastPanX: Float = 0f
    private var lastPanY: Float = 0f

    private var prevFocusX: Float = 0f
    private var prevFocusY: Float = 0f
    private var prevSpan: Float = 0f

    private var velocityTracker: VelocityTracker? = null

    fun onTouchEvent(event: MotionEvent): Boolean {
        val actionMasked = event.actionMasked
        val eventTime = event.eventTime

        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                callbacks.onTouchStartStopFling()
                val pointerId = event.getPointerId(0)
                val x = event.getX(0)
                val y = event.getY(0)
                primaryPointerId = pointerId
                secondaryPointerId = MotionEvent.INVALID_POINTER_ID
                downTimeMs = eventTime
                downX = x
                downY = y
                lastPanX = x
                lastPanY = y

                mode = when (activeTool) {
                    ToolType.HAND -> {
                        initVelocityTracker(event)
                        Mode.HAND_PAN
                    }
                    ToolType.ERASER -> {
                        callbacks.onEraseBegin(x, y, eventTime)
                        Mode.PENDING_GRACE
                    }
                    ToolType.PEN, ToolType.PENCIL, ToolType.HIGHLIGHTER -> {
                        callbacks.onStrokeBegin(x, y, eventTime)
                        Mode.PENDING_GRACE
                    }
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = event.actionIndex
                val newPointerId = event.getPointerId(actionIndex)

                when (mode) {
                    Mode.COMMITTED_DRAW, Mode.ERASING -> return true

                    Mode.PENDING_GRACE -> {
                        val elapsed = eventTime - downTimeMs
                        val primaryIdx = event.findPointerIndex(primaryPointerId)
                        val moved = if (primaryIdx >= 0) {
                            hypot(
                                (event.getX(primaryIdx) - downX).toDouble(),
                                (event.getY(primaryIdx) - downY).toDouble(),
                            ).toFloat()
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
                        initVelocityTracker(event)
                        startTwoFingerNav(event, newPointerId)
                        return true
                    }

                    Mode.HAND_PAN -> {
                        if (zoomLocked && zoomLockBlocksPan) return true
                        startTwoFingerNav(event, newPointerId)
                        return true
                    }

                    Mode.TWO_FINGER_NAV, Mode.IDLE -> return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.PENDING_GRACE, Mode.COMMITTED_DRAW -> {
                        val pIdx = event.findPointerIndex(primaryPointerId)
                        if (pIdx < 0) return true

                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            val hx = event.getHistoricalX(pIdx, h)
                            val hy = event.getHistoricalY(pIdx, h)
                            val hTime = event.getHistoricalEventTime(h)
                            if (activeTool == ToolType.ERASER) {
                                callbacks.onEraseMove(hx, hy, hTime)
                            } else {
                                callbacks.onStrokePoint(hx, hy, hTime)
                            }
                        }

                        val cx = event.getX(pIdx)
                        val cy = event.getY(pIdx)
                        if (mode == Mode.PENDING_GRACE) {
                            val elapsed = eventTime - downTimeMs
                            val dist = hypot((cx - downX).toDouble(), (cy - downY).toDouble()).toFloat()
                            if (elapsed > antiPalmGraceMs || dist > antiPalmDistancePx) {
                                mode = if (activeTool == ToolType.ERASER) Mode.ERASING else Mode.COMMITTED_DRAW
                            }
                        }
                        if (activeTool == ToolType.ERASER) {
                            callbacks.onEraseMove(cx, cy, eventTime)
                        } else {
                            callbacks.onStrokePoint(cx, cy, eventTime)
                        }
                        return true
                    }

                    Mode.ERASING -> {
                        val pIdx = event.findPointerIndex(primaryPointerId)
                        if (pIdx < 0) return true
                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            callbacks.onEraseMove(
                                event.getHistoricalX(pIdx, h),
                                event.getHistoricalY(pIdx, h),
                                event.getHistoricalEventTime(h),
                            )
                        }
                        callbacks.onEraseMove(event.getX(pIdx), event.getY(pIdx), eventTime)
                        return true
                    }

                    Mode.HAND_PAN -> {
                        if (zoomLocked && zoomLockBlocksPan) return true
                        velocityTracker?.addMovement(event)
                        val pIdx = event.findPointerIndex(primaryPointerId)
                        if (pIdx < 0) return true
                        val cx = event.getX(pIdx)
                        val cy = event.getY(pIdx)
                        val dx = cx - lastPanX
                        val dy = cy - lastPanY
                        lastPanX = cx
                        lastPanY = cy
                        callbacks.onPanBy(dx, dy, eventTime)
                        return true
                    }

                    Mode.TWO_FINGER_NAV -> {
                        if (zoomLocked && zoomLockBlocksPan) return true
                        velocityTracker?.addMovement(event)
                        val idx1 = event.findPointerIndex(primaryPointerId)
                        val idx2 = event.findPointerIndex(secondaryPointerId)
                        if (idx1 < 0 || idx2 < 0) return true

                        val x1 = event.getX(idx1)
                        val y1 = event.getY(idx1)
                        val x2 = event.getX(idx2)
                        val y2 = event.getY(idx2)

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

                    Mode.IDLE -> return false
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val upIndex = event.actionIndex
                val upPointerId = event.getPointerId(upIndex)

                if (mode == Mode.COMMITTED_DRAW || mode == Mode.PENDING_GRACE || mode == Mode.ERASING) {
                    if (upPointerId == primaryPointerId) {
                        finishActiveAction(eventTime, allowFling = false)
                        resetState()
                    }
                    return true
                }

                if (mode == Mode.TWO_FINGER_NAV &&
                    (upPointerId == primaryPointerId || upPointerId == secondaryPointerId)
                ) {
                    if (activeTool == ToolType.HAND) {
                        val remainingId = if (upPointerId == primaryPointerId) secondaryPointerId else primaryPointerId
                        val rIdx = event.findPointerIndex(remainingId)
                        if (rIdx >= 0) {
                            primaryPointerId = remainingId
                            secondaryPointerId = MotionEvent.INVALID_POINTER_ID
                            lastPanX = event.getX(rIdx)
                            lastPanY = event.getY(rIdx)
                            mode = Mode.HAND_PAN
                            return true
                        }
                    }
                    dispatchFlingOrEnd()
                    resetState()
                    return true
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                finishActiveAction(eventTime, allowFling = true)
                resetState()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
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
                resetState()
                return true
            }
        }
        return false
    }

    private fun initVelocityTracker(event: MotionEvent) {
        velocityTracker?.recycle()
        velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
    }

    private fun startTwoFingerNav(event: MotionEvent, newPointerId: Int) {
        val idx1 = event.findPointerIndex(primaryPointerId)
        val idx2 = event.findPointerIndex(newPointerId)
        if (idx1 < 0 || idx2 < 0) return

        secondaryPointerId = newPointerId
        val x1 = event.getX(idx1)
        val y1 = event.getY(idx1)
        val x2 = event.getX(idx2)
        val y2 = event.getY(idx2)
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

    private fun resetState() {
        mode = Mode.IDLE
        primaryPointerId = MotionEvent.INVALID_POINTER_ID
        secondaryPointerId = MotionEvent.INVALID_POINTER_ID
        prevSpan = 0f
        velocityTracker?.recycle()
        velocityTracker = null
    }
}
