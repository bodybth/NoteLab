package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StrokeThickness
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeThicknessAndSmootherTest {

    @Test
    fun thicknessConversionAndFormattingStayConsistentAcrossTools() {
        assertEquals(3.5f, StrokeThickness.mmToPx(0.35f), 1e-4f)
        assertEquals(0.35f, StrokeThickness.pxToMm(3.5f), 1e-4f)
        assertEquals("0.3", StrokeThickness.formatCompactMm(0.3f))
        assertEquals("0.35", StrokeThickness.formatCompactMm(0.35f))
        assertEquals("2.2", StrokeThickness.formatCompactMm(2.2f))
        assertEquals("0.5 mm", StrokeThickness.formatMmWithUnit(0.5f))
        assertEquals(0.15f..5.0f, StrokeThickness.rangeMmFor(ToolType.PEN))
        assertEquals(1.0f..12.0f, StrokeThickness.rangeMmFor(ToolType.HIGHLIGHTER))
    }

    @Test
    fun smootherDecimatesSubThresholdPointsAndAcceptsSpacedPoints() {
        val smoother = StrokeSmoother(minDistanceScreenPx = 2.0f)
        assertTrue(smoother.shouldAcceptScreenPoint(10f, 10f))
        // Duplicate / sub-threshold jitter should be rejected
        assertFalse(smoother.shouldAcceptScreenPoint(10f, 10f))
        assertFalse(smoother.shouldAcceptScreenPoint(11.0f, 11.0f)) // dist = 1.41 < 2.0
        // Spaced point >= 2.0px should be accepted
        assertTrue(smoother.shouldAcceptScreenPoint(12.5f, 10f))
        // Reset accepts next touchdown immediately
        smoother.reset()
        assertTrue(smoother.shouldAcceptScreenPoint(12.5f, 10f))
    }

    @Test
    fun recommendedMinDistanceScalesWithDisplayDensityAndClamps() {
        assertEquals(1.5f, StrokeSmoother.recommendedMinDistancePx(1.0f), 1e-4f)
        assertEquals(2.25f, StrokeSmoother.recommendedMinDistancePx(1.5f), 1e-4f)
        assertEquals(4.5f, StrokeSmoother.recommendedMinDistancePx(4.0f), 1e-4f)
    }
}
