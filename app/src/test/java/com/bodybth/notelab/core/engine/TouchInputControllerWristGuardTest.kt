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

    @Test
    fun strictPointerIdIndexingPreventsPalmPointer0CoordinatesFromConnectingToStylusPointer1() {
        val recordedPoints = mutableListOf<Pair<Float, Float>>()
        val cb = object : TouchInputController.Callbacks {
            var strokeCommits = 0
            override fun onTouchStartStopFling() {}
            override fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {
                recordedPoints.add(screenX to screenY)
            }
            override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) {
                recordedPoints.add(screenX to screenY)
            }
            override fun onStrokeCommit(eventTimeMs: Long) { strokeCommits++ }
            override fun onStrokeCancel() {}
            override fun onEraseBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {}
            override fun onEraseMove(screenX: Float, screenY: Float, eventTimeMs: Long) {}
            override fun onEraseEnd() {}
            override fun onPanBy(deltaScreenX: Float, deltaScreenY: Float, eventTimeMs: Long) {}
            override fun onPinchZoomPan(
                focusScreenX: Float,
                focusScreenY: Float,
                scaleFactor: Float,
                panDeltaX: Float,
                panDeltaY: Float,
                eventTimeMs: Long,
            ) {}
            override fun onViewportFling(velocityScreenX: Float, velocityScreenY: Float) {}
            override fun onViewportGestureEnd() {}
        }

        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
            guardEdgeBufferPx = 24f
            antiTeleportJumpPx = 180f
            antiTeleportWindowMs = 40L
        }

        // Palm rests inside Wrist Guard as pointerId = 0
        controller.onPrimaryDown(pointerId = 0, x = 620f, y = 860f, eventTime = 1000L)
        // Stylus lands above guard as pointerId = 1
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 240f,
            newY = 260f,
            primaryX = null,
            primaryY = null,
            eventTime = 1020L,
        )

        // Interleaved move from ignored palm pointerId = 0 MUST be completely rejected
        controller.onPrimaryMoveForPointer(pointerId = 0, x = 635f, y = 840f, eventTime = 1030L)
        // Real stylus moves on pointerId = 1
        controller.onPrimaryMoveForPointer(pointerId = 1, x = 260f, y = 270f, eventTime = 1036L)
        controller.onPrimaryMoveForPointer(pointerId = 1, x = 285f, y = 280f, eventTime = 1052L)
        // Another stray move from palm pointerId = 0 sliding near boundary -> still ignored!
        controller.onPrimaryMoveForPointer(pointerId = 0, x = 640f, y = 690f, eventTime = 1056L)

        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = null, remainingY = null, eventTime = 1070L)
        controller.onFinalUp(upPointerId = 0, eventTime = 1100L)

        assertEquals(1, cb.strokeCommits)
        assertEquals(3, recordedPoints.size)
        assertTrue(
            "Every recorded stroke point must belong strictly to stylus coordinates, never palm",
            recordedPoints.all { (x, y) -> x in 230f..300f && y in 250f..300f },
        )
    }

    @Test
    fun guardEdgeBufferRejectsSecondaryTouchLandingOnGuardInnerLip() {
        val cb = RecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
            guardEdgeBufferPx = 24f // Buffered top edge reaches y = 676
        }

        // Palm rests inside guard (pointer 0)
        controller.onPrimaryDown(pointerId = 0, x = 500f, y = 850f, eventTime = 100L)
        // Secondary knuckle touches at y = 684 (within 16dp/24px safety lip above y = 700)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 520f,
            newY = 684f,
            primaryX = null,
            primaryY = null,
            eventTime = 120L,
        )

        assertTrue("Secondary touch on guard lip must be marked ignored", controller.isIgnoredGuardPointer(1))
        assertEquals(0, cb.strokeBegins)
    }

    @Test
    fun antiTeleportSpikeGuardDiscardsAnomalousSingleFrameJumpWithoutDrawingStraightLine() {
        val recordedPoints = mutableListOf<Pair<Float, Float>>()
        val cb = object : TouchInputController.Callbacks {
            var strokeCommits = 0
            override fun onTouchStartStopFling() {}
            override fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {
                recordedPoints.add(screenX to screenY)
            }
            override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) {
                recordedPoints.add(screenX to screenY)
            }
            override fun onStrokeCommit(eventTimeMs: Long) { strokeCommits++ }
            override fun onStrokeCancel() {}
            override fun onEraseBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {}
            override fun onEraseMove(screenX: Float, screenY: Float, eventTimeMs: Long) {}
            override fun onEraseEnd() {}
            override fun onPanBy(deltaScreenX: Float, deltaScreenY: Float, eventTimeMs: Long) {}
            override fun onPinchZoomPan(
                focusScreenX: Float,
                focusScreenY: Float,
                scaleFactor: Float,
                panDeltaX: Float,
                panDeltaY: Float,
                eventTimeMs: Long,
            ) {}
            override fun onViewportFling(velocityScreenX: Float, velocityScreenY: Float) {}
            override fun onViewportGestureEnd() {}
        }

        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
            antiTeleportJumpPx = 180f // ~110dp
            antiTeleportWindowMs = 40L
        }

        // Palm down in guard + stylus drawing smoothly above
        controller.onPrimaryDown(pointerId = 0, x = 600f, y = 880f, eventTime = 2000L)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 200f,
            newY = 250f,
            primaryX = null,
            primaryY = null,
            eventTime = 2010L,
        )
        controller.onPrimaryMoveForPointer(pointerId = 1, x = 225f, y = 260f, eventTime = 2026L)

        // Sudden 550px capacitive bleed teleport spike in 8ms -> MUST be discarded!
        controller.onPrimaryMoveForPointer(pointerId = 1, x = 610f, y = 820f, eventTime = 2034L)

        // Next legitimate stylus sample continues right next to (225, 260)
        controller.onPrimaryMoveForPointer(pointerId = 1, x = 248f, y = 272f, eventTime = 2042L)
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = null, remainingY = null, eventTime = 2060L)
        controller.onFinalUp(upPointerId = 0, eventTime = 2080L)

        assertEquals(1, cb.strokeCommits)
        assertEquals(3, recordedPoints.size)
        assertFalse(
            "Anomalous teleport spike must NOT appear in recorded points",
            recordedPoints.any { (_, y) -> y > 400f },
        )
    }
}
