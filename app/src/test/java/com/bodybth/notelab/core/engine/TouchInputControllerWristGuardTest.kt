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
        var lastScaleFactor = 1f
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
            lastScaleFactor = scaleFactor
        }
        override fun onViewportFling(velocityScreenX: Float, velocityScreenY: Float) {}
        override fun onViewportGestureEnd() {}
    }

    @Test
    fun primaryTouchInsideWristGuardIsCompletelyRejectedAndStickyEvenIfPalmSlidesOut() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // Palm rests inside bottom Wrist Guard (y = 850) -> returns true to keep receiving multi-touch
        assertTrue(controller.onPrimaryDown(pointerId = 0, x = 500f, y = 850f, eventTime = 100L))
        assertTrue(controller.isIgnoredGuardPointer(0))

        // Palm slides slightly upward across boundary (y = 650) -> MUST stay ignored!
        assertTrue(controller.onPrimaryMove(x = 520f, y = 650f, eventTime = 120L))
        controller.onFinalUp(upPointerId = 0, eventTime = 140L)

        assertEquals(0, cb.strokeBegins)
        assertEquals(0, cb.strokePoints)
        assertEquals(0, cb.strokeCommits)
        assertEquals(0, cb.pans)
        assertFalse(controller.isIgnoredGuardPointer(0))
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
        assertTrue(controller.isIgnoredGuardPointer(1))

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
    fun palmRestingInsideGuardAllowsContinuousMultiStrokeWritingWithoutLiftingPalm() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // 1. Palm rests inside guard FIRST (pointer 0 blocked)
        assertTrue(controller.onPrimaryDown(pointerId = 0, x = 600f, y = 850f, eventTime = 2000L))
        assertEquals(0, cb.strokeBegins)

        // 2. Stylus draws Stroke 1 outside guard (pointer 1)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 320f,
            newY = 280f,
            primaryX = null,
            primaryY = null,
            eventTime = 2050L,
        )
        controller.onPrimaryMove(x = 380f, y = 310f, eventTime = 2070L)
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = null, remainingY = null, eventTime = 2090L)
        assertEquals(1, cb.strokeBegins)
        assertEquals(1, cb.strokePoints)
        assertEquals(1, cb.strokeCommits)
        assertTrue("Palm pointer 0 must remain ignored", controller.isIgnoredGuardPointer(0))

        // 3. Without lifting palm, stylus draws Stroke 2 outside guard (pointer 1 reused)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 450f,
            newY = 360f,
            primaryX = null,
            primaryY = null,
            eventTime = 2150L,
        )
        controller.onPrimaryMove(x = 500f, y = 400f, eventTime = 2170L)
        controller.onPrimaryMove(x = 540f, y = 420f, eventTime = 2190L)
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = null, remainingY = null, eventTime = 2210L)

        // 4. Palm finally lifts (ACTION_UP) -> zero extra strokes or leaks
        controller.onFinalUp(upPointerId = 0, eventTime = 2300L)

        assertEquals(2, cb.strokeBegins)
        assertEquals(3, cb.strokePoints)
        assertEquals(2, cb.strokeCommits)
        assertEquals(0, cb.strokeCancels)
    }

    @Test
    fun twoNonGuardFingersPinchZoomCleanlyWhilePalmRestsInsideGuard() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            antiPalmGraceMs = 80L
            antiPalmDistancePx = 24f
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // Palm rests inside guard (pointer 0)
        controller.onPrimaryDown(pointerId = 0, x = 600f, y = 850f, eventTime = 4000L)
        // Non-guard Finger 1 lands outside guard (pointer 1)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 300f,
            newY = 300f,
            primaryX = null,
            primaryY = null,
            eventTime = 4020L,
        )
        // Non-guard Finger 2 lands outside guard within grace window (pointer 2)
        controller.onSecondaryPointerDown(
            newPointerId = 2,
            newX = 500f,
            newY = 300f,
            primaryX = 300f,
            primaryY = 300f,
            eventTime = 4040L,
        )
        assertEquals(1, cb.strokeCancels)

        // Spread Finger 1 & Finger 2 apart -> triggers zoom using ONLY those 2 non-guard pointers
        controller.onTwoFingerMove(
            x1 = 250f,
            y1 = 300f,
            x2 = 550f,
            y2 = 300f,
            eventTime = 4060L,
        )
        assertEquals(1, cb.pinchZoomPans)
        assertTrue("Expected zoom-in scale > 1.0", cb.lastScaleFactor > 1.05f)

        controller.onSecondaryPointerUp(upPointerId = 2, remainingX = 250f, remainingY = 300f, eventTime = 4080L)
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = null, remainingY = null, eventTime = 4100L)
        controller.onFinalUp(upPointerId = 0, eventTime = 4200L)
        assertEquals(0, cb.strokeCommits)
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
