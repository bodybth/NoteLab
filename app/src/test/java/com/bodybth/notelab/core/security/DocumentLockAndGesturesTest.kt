package com.bodybth.notelab.core.security

import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.engine.TouchInputController
import com.bodybth.notelab.core.model.ToolbarShortcut
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.feature.editor.StudyTimerMode
import com.bodybth.notelab.feature.editor.StudyTimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentLockAndGesturesTest {

    private class GestureRecordingCallbacks : TouchInputController.Callbacks {
        var strokeBegins = 0
        var strokeCommits = 0
        var strokeCancels = 0
        var twoFingerTaps = 0
        var threeFingerTaps = 0
        var handDoubleTaps = 0

        override fun onTouchStartStopFling() {}
        override fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long) { strokeBegins++ }
        override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) {}
        override fun onStrokeCommit(eventTimeMs: Long) { strokeCommits++ }
        override fun onStrokeCancel() { strokeCancels++ }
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
        override fun onTwoFingerTap() { twoFingerTaps++ }
        override fun onThreeFingerTap() { threeFingerTaps++ }
        override fun onHandDoubleTap(screenX: Float, screenY: Float) { handDoubleTaps++ }
    }

    @Test
    fun pinFormatValidationAcceptsOnly4To6Digits() {
        assertTrue(PinSecurityHelper.isValidPinFormat("1234"))
        assertTrue(PinSecurityHelper.isValidPinFormat("00000"))
        assertTrue(PinSecurityHelper.isValidPinFormat("987654"))

        assertFalse(PinSecurityHelper.isValidPinFormat(""))
        assertFalse(PinSecurityHelper.isValidPinFormat("123"))
        assertFalse(PinSecurityHelper.isValidPinFormat("1234567"))
        assertFalse(PinSecurityHelper.isValidPinFormat("12a4"))
        assertFalse(PinSecurityHelper.isValidPinFormat("12 34"))
    }

    @Test
    fun pinSaltedSha256HashVerifiesCorrectPinAndRejectsWrongOrMalformed() {
        val h1 = PinSecurityHelper.createSaltedHash("4829")
        val h2 = PinSecurityHelper.createSaltedHash("4829")

        // Random 16-byte salt guarantees distinct stored PBKDF2 hashes for identical PINs
        assertNotEquals(h1, h2)
        assertTrue(h1.startsWith("v2:"))
        assertTrue(PinSecurityHelper.verifyPin("4829", h1))
        assertTrue(PinSecurityHelper.verifyPin("4829", h2))

        assertFalse(PinSecurityHelper.verifyPin("4820", h1))
        assertFalse(PinSecurityHelper.verifyPin("1234", h1))
        assertFalse(PinSecurityHelper.verifyPin("4829", null))
        assertFalse(PinSecurityHelper.verifyPin("4829", ""))
        assertFalse(PinSecurityHelper.verifyPin("4829", "v1:bad"))
        assertFalse(PinSecurityHelper.verifyPin("4829", "v2:aaaa:bbbb"))
    }

    @Test
    fun twoFingerTapFiresUndoCallbackWithoutCommittingStroke() {
        val cb = GestureRecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
        }

        controller.onPrimaryDown(pointerId = 0, x = 200f, y = 200f, eventTime = 1000L)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 320f,
            newY = 210f,
            primaryX = 200f,
            primaryY = 200f,
            eventTime = 1020L,
        )
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = 200f, remainingY = 200f, eventTime = 1090L)
        controller.onFinalUp(upPointerId = 0, eventTime = 1110L)

        assertEquals(1, cb.twoFingerTaps)
        assertEquals(0, cb.threeFingerTaps)
        assertEquals(0, cb.strokeCommits)
    }

    @Test
    fun threeFingerTapFiresThreeFingerCallbackOnly() {
        val cb = GestureRecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
        }

        controller.onPrimaryDown(pointerId = 0, x = 200f, y = 200f, eventTime = 2000L)
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 300f,
            newY = 200f,
            primaryX = 200f,
            primaryY = 200f,
            eventTime = 2015L,
        )
        controller.onSecondaryPointerDown(
            newPointerId = 2,
            newX = 400f,
            newY = 200f,
            primaryX = 200f,
            primaryY = 200f,
            eventTime = 2030L,
        )
        controller.onSecondaryPointerUp(upPointerId = 2, remainingX = 200f, remainingY = 200f, eventTime = 2100L)
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = 200f, remainingY = 200f, eventTime = 2110L)
        controller.onFinalUp(upPointerId = 0, eventTime = 2120L)

        assertEquals(0, cb.twoFingerTaps)
        assertEquals(1, cb.threeFingerTaps)
        assertEquals(0, cb.strokeCommits)
    }

    @Test
    fun wristGuardPalmPointerIsNeverCountedTowardMultiFingerTap() {
        val cb = GestureRecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.PEN
            wristGuardRect = ScreenRect(left = 0f, top = 700f, right = 1200f, bottom = 1000f)
        }

        // Palm rests inside Wrist Guard (pointer 0) -> MUST be excluded from tap pointer count
        controller.onPrimaryDown(pointerId = 0, x = 500f, y = 860f, eventTime = 3000L)
        // Single stylus/finger tap outside guard (pointer 1) -> must NOT count as 2-finger tap!
        controller.onSecondaryPointerDown(
            newPointerId = 1,
            newX = 300f,
            newY = 250f,
            primaryX = 500f,
            primaryY = 860f,
            eventTime = 3020L,
        )
        controller.onSecondaryPointerUp(upPointerId = 1, remainingX = 500f, remainingY = 860f, eventTime = 3080L)
        controller.onFinalUp(upPointerId = 0, eventTime = 3150L)

        assertEquals(0, cb.twoFingerTaps)
        assertEquals(0, cb.threeFingerTaps)
    }

    @Test
    fun handModeDoubleTapFiresFitWidthCallback() {
        val cb = GestureRecordingCallbacks()
        val controller = TouchInputController(cb).apply {
            activeTool = ToolType.HAND
        }

        // First tap
        controller.onPrimaryDown(pointerId = 0, x = 400f, y = 300f, eventTime = 5000L)
        controller.onFinalUp(upPointerId = 0, eventTime = 5060L)
        assertEquals(0, cb.handDoubleTaps)

        // Second tap within 320ms near same location
        controller.onPrimaryDown(pointerId = 0, x = 404f, y = 303f, eventTime = 5180L)
        controller.onFinalUp(upPointerId = 0, eventTime = 5230L)
        assertEquals(1, cb.handDoubleTaps)
    }

    @Test
    fun studyTimerCountdownAndStopwatchStateTransitionsWorkCleanly() {
        var countdown = StudyTimerState(
            isVisible = true,
            mode = StudyTimerMode.COUNTDOWN,
            presetMinutes = 1,
            elapsedOrRemainingSeconds = 2,
            isRunning = true,
        )
        assertEquals("00:02", countdown.formattedTime())

        countdown = countdown.tickOneSecond()
        assertEquals(1, countdown.elapsedOrRemainingSeconds)
        assertFalse(countdown.hasCompleted)
        assertTrue(countdown.isRunning)

        countdown = countdown.tickOneSecond()
        assertEquals(0, countdown.elapsedOrRemainingSeconds)
        assertTrue(countdown.hasCompleted)
        assertFalse(countdown.isRunning)

        val resetCountdown = countdown.reset()
        assertEquals(60, resetCountdown.elapsedOrRemainingSeconds)
        assertFalse(resetCountdown.hasCompleted)

        var stopwatch = StudyTimerState(
            isVisible = true,
            mode = StudyTimerMode.STOPWATCH,
            elapsedOrRemainingSeconds = 3599,
            isRunning = true,
        )
        stopwatch = stopwatch.tickOneSecond()
        assertEquals("1:00:00", stopwatch.formattedTime())
    }

    @Test
    fun defaultToolbarShortcutsIncludeAllPhase6Shortcuts() {
        val defaults = UserSettings().visibleToolbarShortcuts
        assertTrue(ToolbarShortcut.SHAPES in defaults)
        assertTrue(ToolbarShortcut.TEXT in defaults)
        assertTrue(ToolbarShortcut.PDF_SELECT in defaults)
        assertTrue(ToolbarShortcut.TIMER in defaults)
        assertTrue(ToolbarShortcut.FULLSCREEN_FOCUS in defaults)
        assertTrue(ToolbarShortcut.WRIST_GUARD in defaults)
    }
}
