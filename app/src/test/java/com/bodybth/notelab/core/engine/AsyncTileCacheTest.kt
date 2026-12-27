package com.bodybth.notelab.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AsyncTileCacheTest {

    @Test
    fun `queue prioritizes tiles closest to viewport center`() {
        val queue = TileRenderQueue(maxCapacity = 16)
        queue.updateViewport(lodIndex = 2, minTx = 0, maxTx = 10, minTy = 0, maxTy = 10, centerTx = 5f, centerTy = 5f)

        queue.enqueue(TileCache.packTileKey(2, 0, 0), 2, 0, 0, 5f, 5f, generation = 1L)
        queue.enqueue(TileCache.packTileKey(2, 5, 5), 2, 5, 5, 5f, 5f, generation = 1L)
        queue.enqueue(TileCache.packTileKey(2, 3, 4), 2, 3, 4, 5f, 5f, generation = 1L)

        val first = queue.pollNext()
        val second = queue.pollNext()
        val third = queue.pollNext()

        assertNotNull(first)
        assertNotNull(second)
        assertNotNull(third)
        assertEquals(5, first!!.tileX)
        assertEquals(5, first.tileY)
        assertEquals(3, second!!.tileX)
        assertEquals(4, second.tileY)
        assertEquals(0, third!!.tileX)
        assertEquals(0, third.tileY)
        assertNull(queue.pollNext())
    }

    @Test
    fun `updateViewport immediately cancels stale offscreen and outdated LOD requests`() {
        val queue = TileRenderQueue(maxCapacity = 32)
        queue.updateViewport(lodIndex = 2, minTx = 0, maxTx = 4, minTy = 0, maxTy = 4, centerTx = 2f, centerTy = 2f)

        queue.enqueue(TileCache.packTileKey(2, 0, 0), 2, 0, 0, 2f, 2f, generation = 1L)
        queue.enqueue(TileCache.packTileKey(2, 2, 2), 2, 2, 2, 2f, 2f, generation = 1L)
        queue.enqueue(TileCache.packTileKey(2, 4, 4), 2, 4, 4, 2f, 2f, generation = 1L)
        assertEquals(3, queue.size())

        // Pan far away at same LOD -> old tiles pruned
        val prunedOnPan = queue.updateViewport(
            lodIndex = 2,
            minTx = 20,
            maxTx = 24,
            minTy = 20,
            maxTy = 24,
            centerTx = 22f,
            centerTy = 22f,
        )
        assertEquals(3, prunedOnPan)
        assertEquals(0, queue.size())

        // Enqueue at LOD 2 then zoom to LOD 3 -> outdated LOD pruned immediately
        queue.enqueue(TileCache.packTileKey(2, 22, 22), 2, 22, 22, 22f, 22f, generation = 1L)
        val prunedOnZoom = queue.updateViewport(
            lodIndex = 3,
            minTx = 20,
            maxTx = 24,
            minTy = 20,
            maxTy = 24,
            centerTx = 22f,
            centerTy = 22f,
        )
        assertEquals(1, prunedOnZoom)
        assertEquals(0, queue.size())
    }

    @Test
    fun `bounded queue evicts farthest tile and suppresses duplicate in-flight key`() {
        val queue = TileRenderQueue(maxCapacity = 2)
        queue.updateViewport(lodIndex = 2, minTx = -10, maxTx = 10, minTy = -10, maxTy = 10, centerTx = 0f, centerTy = 0f)

        assertTrue(queue.enqueue(TileCache.packTileKey(2, 8, 8), 2, 8, 8, 0f, 0f, generation = 1L))
        assertTrue(queue.enqueue(TileCache.packTileKey(2, 4, 4), 2, 4, 4, 0f, 0f, generation = 1L))
        // Adding a closer tile (0,0) evicts farthest (8,8)
        assertTrue(queue.enqueue(TileCache.packTileKey(2, 0, 0), 2, 0, 0, 0f, 0f, generation = 1L))
        assertEquals(2, queue.size())

        val polled = queue.pollNext()!!
        assertEquals(0, polled.tileX)
        assertEquals(0, polled.tileY)
        // Re-enqueueing same in-flight key & generation is suppressed
        assertFalse(queue.enqueue(polled.key, 2, 0, 0, 0f, 0f, generation = 1L))
        // Newer generation IS accepted so edits never get dropped
        assertTrue(queue.enqueue(polled.key, 2, 0, 0, 0f, 0f, generation = 2L))
        queue.markCompleted(polled.key)
    }
}
