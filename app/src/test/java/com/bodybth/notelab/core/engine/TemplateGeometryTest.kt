package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.PageTemplateType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2

class TemplateGeometryTest {

    @Test
    fun blankProducesZeroLinesAndLinedHasMarginPlusHorizontalRules() {
        assertTrue(TemplateGeometry.buildLines(595f, 842f, PageTemplateType.BLANK, 28f).isEmpty())

        val lined = TemplateGeometry.buildLines(595f, 842f, PageTemplateType.LINED, 28f)
        val margins = lined.filter { it.kind == TemplateLineKind.MARGIN }
        val rules = lined.filter { it.kind == TemplateLineKind.MINOR }
        assertEquals(1, margins.size)
        assertTrue("Expected at least 20 horizontal rules on A4", rules.size >= 20)
        // Margin line spans full vertical height
        assertEquals(0f, margins[0].y1, 0.01f)
        assertEquals(842f, margins[0].y2, 0.01f)
    }

    @Test
    fun gridProducesMajorLinesEveryFifthStep() {
        val lines = TemplateGeometry.buildLines(595f, 842f, PageTemplateType.GRID, 28f)
        val major = lines.filter { it.kind == TemplateLineKind.MAJOR }
        val minor = lines.filter { it.kind == TemplateLineKind.MINOR }
        assertTrue("Expected major grid lines every 5 cells", major.isNotEmpty())
        assertTrue("Expected minor lines to outnumber major lines", minor.size > major.size * 3)
    }

    @Test
    fun cornellRegionsMatchHeaderCueColumnAndSummaryMetrics() {
        val w = 595f
        val h = 842f
        val metrics = TemplateGeometry.cornellMetrics(w, h)
        val lines = TemplateGeometry.buildLines(w, h, PageTemplateType.CORNELL, 28f)

        val structural = lines.filter { it.kind == TemplateLineKind.MARGIN }
        assertEquals("Cornell must have 3 structural dividers (header, summary, cue)", 3, structural.size)

        // Notes rules live strictly to the right of cue column and between header & summary
        val notesRules = lines.filter {
            it.kind == TemplateLineKind.MINOR && it.y1 > metrics.headerBottomY && it.y1 < metrics.summaryTopY
        }
        assertTrue(notesRules.isNotEmpty())
        for (rule in notesRules) {
            assertEquals(metrics.cueRightX, rule.x1, 0.01f)
            assertEquals(w, rule.x2, 0.01f)
        }

        // Summary rules span full width below summaryTopY
        val summaryRules = lines.filter { it.kind == TemplateLineKind.MINOR && it.y1 > metrics.summaryTopY }
        assertTrue(summaryRules.isNotEmpty())
        for (rule in summaryRules) {
            assertEquals(0f, rule.x1, 0.01f)
            assertEquals(w, rule.x2, 0.01f)
        }
    }

    @Test
    fun isometricLinesAreClippedToPageBoundsAndHaveExactVerticalOr30DegAngles() {
        val w = 595f
        val h = 842f
        val lines = TemplateGeometry.buildLines(w, h, PageTemplateType.ISOMETRIC, 28f)
        assertTrue("Isometric grid must generate rich line set", lines.size > 60)

        var verticalCount = 0
        var plus30Count = 0
        var minus30Count = 0

        for (l in lines) {
            // Every endpoint strictly inside [0..w, 0..h]
            assertTrue("x1 out of bounds: ${l.x1}", l.x1 >= -0.01f && l.x1 <= w + 0.01f)
            assertTrue("x2 out of bounds: ${l.x2}", l.x2 >= -0.01f && l.x2 <= w + 0.01f)
            assertTrue("y1 out of bounds: ${l.y1}", l.y1 >= -0.01f && l.y1 <= h + 0.01f)
            assertTrue("y2 out of bounds: ${l.y2}", l.y2 >= -0.01f && l.y2 <= h + 0.01f)

            val dx = l.x2 - l.x1
            val dy = l.y2 - l.y1
            if (abs(dx) < 0.01f) {
                verticalCount++
            } else {
                val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                when {
                    abs(angleDeg - 30.0) < 0.25 -> plus30Count++
                    abs(angleDeg + 30.0) < 0.25 -> minus30Count++
                    else -> throw AssertionError("Unexpected isometric angle: $angleDeg deg for $l")
                }
            }
        }

        assertTrue(verticalCount > 10)
        assertTrue(plus30Count > 10)
        assertTrue(minus30Count > 10)
    }
}
