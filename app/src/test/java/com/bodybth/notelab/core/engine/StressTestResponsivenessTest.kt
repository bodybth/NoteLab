package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class StressTestResponsivenessTest {

    @Test
    fun fiveThousandStrokesSpatialGridLodCullingAndClearExecuteRapidlyWithoutLeftovers() {
        val rng = Random(42L)
        val grid = SpatialGrid(cellSize = 256f)
        val map = LinkedHashMap<String, Element>(5_000)

        val startInsertNs = System.nanoTime()
        for (i in 0 until 5_000) {
            val sx = (rng.nextFloat() - 0.5f) * 3_600f
            val sy = (rng.nextFloat() - 0.5f) * 3_600f
            val pointCount = 16
            val pts = FloatArray(pointCount * 2)
            var x = sx
            var y = sy
            val baseAngle = rng.nextFloat() * 6.28f
            for (p in 0 until pointCount) {
                pts[p * 2] = x
                pts[p * 2 + 1] = y
                x += cos(baseAngle + p * 0.25f) * 4f
                y += sin(baseAngle + p * 0.25f) * 4f
            }
            val stroke = StrokeElement(
                id = "st_$i",
                layerId = "l1",
                toolType = if (i % 5 == 0) ToolType.PENCIL else ToolType.PEN,
                colorArgb = 0xFF1A1C1E.toInt(),
                widthWorld = 3.5f,
                opacity = 1f,
                points = pts,
            )
            map[stroke.id] = stroke
            grid.insertElement(stroke)
        }
        val insertMs = (System.nanoTime() - startInsertNs) / 1_000_000L
        assertEquals(5_000, grid.size)
        assertTrue("Inserting 5,000 strokes should stay fast (<1500ms), was ${insertMs}ms", insertMs < 1_500L)

        // Single tile query (512x512 world region) culls cleanly to a small subset
        val tileHits = ArrayList<Element>(256)
        val queryStartNs = System.nanoTime()
        grid.queryRectElements(-256f, -256f, 256f, 256f, tileHits)
        val queryMs = (System.nanoTime() - queryStartNs) / 1_000_000L
        assertTrue("Tile spatial query should be fast (<100ms), was ${queryMs}ms", queryMs < 100L)
        assertTrue("Viewport culling should skip far strokes (${tileHits.size} < 5000)", tileHits.size < 1_000)

        // Zoomed-out LOD vertex decimation reduces point count significantly
        val denseStroke = map["st_0"] as StrokeElement
        val fullCount = denseStroke.pointCount
        val decimatedCount = StrokeSmoother.countLodRetainedPoints(
            points = denseStroke.points,
            pointCount = fullCount,
            minWorldStep = 1.5f / 0.15f, // extreme zoom-out (0.15x -> 10 world units per pixel)
        )
        assertTrue(
            "Zoomed-out LOD must decimate dense stroke vertices ($decimatedCount < $fullCount)",
            decimatedCount < fullCount,
        )

        // Authoritative Erase All clears all 5,000 strokes immediately with zero leftovers
        val clearStartNs = System.nanoTime()
        map.clear()
        grid.clear()
        val clearMs = (System.nanoTime() - clearStartNs) / 1_000_000L
        assertEquals(0, map.size)
        assertEquals(0, grid.size)
        assertTrue("Clear 5,000 strokes must be instant (<50ms), was ${clearMs}ms", clearMs < 50L)

        val afterClearHits = ArrayList<Element>()
        grid.queryRectElements(-5_000f, -5_000f, 5_000f, 5_000f, afterClearHits)
        assertTrue("Zero elements should remain anywhere after Erase All", afterClearHits.isEmpty())
    }
}
