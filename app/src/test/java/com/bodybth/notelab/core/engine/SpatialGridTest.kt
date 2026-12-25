package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialGridTest {

    private fun makeStroke(
        id: String,
        points: FloatArray,
        width: Float = 4f,
        tool: ToolType = ToolType.PEN,
    ): StrokeElement = StrokeElement(
        id = id,
        layerId = "layer_1",
        toolType = tool,
        colorArgb = 0xFF000000.toInt(),
        widthWorld = width,
        opacity = 1f,
        softness = 0f,
        adaptiveWidth = false,
        points = points,
        boundingBox = StrokeElement.computeBounds(points, points.size / 2, width * 0.5f),
    )

    @Test
    fun viewportCullingReturnsOnlyIntersectingStrokesInZOrder() {
        val grid = SpatialGrid(cellSize = 256f)
        val s1 = makeStroke("s1", floatArrayOf(-500f, -500f, -450f, -450f))
        val s2 = makeStroke("s2", floatArrayOf(10f, 10f, 400f, 400f)) // spans multiple cells
        val s3 = makeStroke("s3", floatArrayOf(100f, 120f, 150f, 180f))
        val s4 = makeStroke("s4", floatArrayOf(1500f, 1500f, 1600f, 1600f))

        grid.insert(s1)
        grid.insert(s2)
        grid.insert(s3)
        grid.insert(s4)

        val out = mutableListOf<StrokeElement>()
        grid.queryRect(0f, 0f, 500f, 500f, out)

        // s2 spans multiple cells; must be deduplicated and appear before s3 (z-order preserved)
        assertEquals(listOf("s2", "s3"), out.map { it.id })

        // Negative coordinate quadrant query
        grid.queryRect(-600f, -600f, -400f, -400f, out)
        assertEquals(listOf("s1"), out.map { it.id })
    }

    @Test
    fun removeStrokeCleansAllOccupiedCells() {
        val grid = SpatialGrid(cellSize = 100f)
        val spanning = makeStroke("span", floatArrayOf(-150f, -150f, 250f, 250f))
        grid.insert(spanning)
        assertEquals(1, grid.size)

        assertTrue(grid.remove("span"))
        assertFalse(grid.remove("span"))
        assertEquals(0, grid.size)

        val out = mutableListOf<StrokeElement>()
        grid.queryRect(-500f, -500f, 500f, 500f, out)
        assertTrue(out.isEmpty())
    }

    @Test
    fun hitTestMatchesSegmentProximityAndRejectsBoundingBoxFalsePositives() {
        val grid = SpatialGrid(cellSize = 256f)
        // Diagonal stroke from (0, 0) to (200, 200) -> AABB covers (0, 200) corner, but stroke is far from it!
        val diagonal = makeStroke("diag", floatArrayOf(0f, 0f, 200f, 200f), width = 6f)
        val dot = makeStroke("dot", floatArrayOf(-50f, -50f), width = 8f)
        grid.insert(diagonal)
        grid.insert(dot)

        val hits = mutableListOf<StrokeElement>()

        // Midpoint of diagonal (100, 100) -> exact hit
        grid.hitTestStrokes(100f, 100f, hitRadiusWorld = 5f, outHits = hits)
        assertEquals(listOf("diag"), hits.map { it.id })

        // Inside AABB at (10, 190), far from diagonal line -> MUST NOT hit
        grid.hitTestStrokes(10f, 190f, hitRadiusWorld = 10f, outHits = hits)
        assertTrue(hits.isEmpty())

        // Near single-point dot at (-46, -50) with radius 4 + halfWidth 4 = 8 -> hit
        grid.hitTestStrokes(-46f, -50f, hitRadiusWorld = 4f, outHits = hits)
        assertEquals(listOf("dot"), hits.map { it.id })

        // Far from single-point dot -> miss
        grid.hitTestStrokes(-20f, -50f, hitRadiusWorld = 4f, outHits = hits)
        assertTrue(hits.isEmpty())
    }
}
