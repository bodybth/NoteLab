package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchInputControllerWristGuardTest {

    private class RecordingCallbacks : TouchInputController.Callbacks {
        var strokeBegins = 0
        var strokePoints = 0
        var strokeCommits = 0
        var strokeCancels = 0
        var pinchZoomPans = 0
        var pans = 0

        override fun onTouchStartStopFling() {}
        override fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long) { strokeBegins++ }
        override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) { strokePoints++ }
        override fun onStrokeCommit(eventTimeMs: Long) { strokeCommits++ }
        override fun onStrokeCancel() { strokeCancels++ }
        override fun onEraseBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {}
        override fun onEraseMove(screenX: Float, screenY: Float, eventTimeMs: Long) {}
        override fun onEraseEnd() {}
        override fun onPanBy(deltaScreenX: Float, deltaScreenY: Float, eventTimeMs: Long) { pans++ }
        override fun onPinchZoomPan(
            focusScreenX: Float,
            focusScreenY: Float,
            scaleFactor: Float,
            panDeltaX: Float,
            panDeltaY: Float,
            eventTimeMs: Long,
        ) {
            pinchZoomPans++
        }
        override fun onViewportFling(velocityScreenX: Float, velocityScreenY: Float) {}
        override fun onViewportGestureEnd() {}
    }

    @Test
    fun primaryTouchInsideWristGuardIsCompletelyRejected() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // Palm rests inside bottom Wrist Guard (y = 850)
        assertTrue(controller.onPrimaryDown(pointerId = 0, x = 500f, y = 850f, eventTime = 100L))
        controller.onPrimaryMove(x = 520f, y = 860f, eventTime = 120L)
        controller.onFinalUp(upPointerId = 0, eventTime = 140L)

        assertEquals(0, cb.strokeBegins)
        assertEquals(0, cb.strokePoints)
        assertEquals(0, cb.strokeCommits)
        assertEquals(0, cb.pans)
    }

    @Test
    fun secondaryPalmInsideWristGuardDoesNotInterruptActiveDrawingEvenDuringGraceWindow() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            antiPalmGraceMs = 80L
            antiPalmDistancePx = 24f
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // 1. Stylus starts writing ABOVE the Wrist Guard (y = 300)
        controller.onPrimaryDown(pointerId = 0, x = 300f, y = 300f, eventTime = 1000L)
        assertEquals(1, cb.strokeBegins)

        // 2. Only 10ms later (still inside grace window!), palm lands INSIDE the Wrist Guard (y = 820)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 450f,
            newY = 820f,
            primaryX = 302f,
            primaryY = 302f,
            eventTime = 1010L,
        )

        // Must NOT cancel stroke or enter two-finger pan/zoom!
        assertEquals(0, cb.strokeCancels)
        assertEquals(0, cb.pinchZoomPans)

        // 3. Stylus continues moving & commits cleanly while palm lifts from guard
        controller.onPrimaryMove(x = 340f, y = 320f, eventTime = 1030L)
        controller.onPrimaryMove(x = 390f, y = 350f, eventTime = 1060L)
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = 390f, remainingY = 350f, eventTime = 1080L)
        controller.onFinalUp(upPointerId = 0, eventTime = 1100L)

        assertEquals(2, cb.strokePoints)
        assertEquals(1, cb.strokeCommits)
        assertEquals(0, cb.strokeCancels)
        assertEquals(0, cb.pinchZoomPans)
    }

    @Test
    fun palmRestingInsideGuardFirstStillAllowsStylusToWriteAboveGuard() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // 1. Palm rests inside guard first (pointer 0 blocked)
        controller.onPrimaryDown(pointerId = 0, x = 600f, y = 850f, eventTime = 2000L)
        assertEquals(0, cb.strokeBegins)

        // 2. Stylus touches canvas above guard (pointer 1 promoted to active drawing!)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 320f,
            newY = 280f,
            primaryX = 600f,
            primaryY = 850f,
            eventTime = 2050L,
        )
        assertEquals(1, cb.strokeBegins)

        controller.onPrimaryMove(x = 380f, y = 310f, eventTime = 2070L)
        // Stylus lifts while palm remains on guard -> stroke commits!
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = 600f, remainingY = 850f, eventTime = 2090L)
        // Palm finally lifts -> no extra commit
        controller.onFinalUp(upPointerId = 0, eventTime = 2200L)

        assertEquals(1, cb.strokePoints)
        assertEquals(1, cb.strokeCommits)
        assertEquals(0, cb.strokeCancels)
    }

    @Test
    fun disablingWristGuardRestoresNormalTouchInThatArea() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        assertTrue(controller.isInsideWristGuard(500f, 800f))
        controller.wristGuardRect = null
        assertFalse(controller.isInsideWristGuard(500f, 800f))

        controller.onPrimaryDown(pointerId = 0, x = 500f, y = 800f, eventTime = 3000L)
        controller.onFinalUp(upPointerId = 0, eventTime = 3020L)
        assertEquals(1, cb.strokeBegins)
        assertEquals(1, cb.strokeCommits)
    }
}
