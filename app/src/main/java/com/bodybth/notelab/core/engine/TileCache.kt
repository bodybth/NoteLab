package com.bodybth.notelab.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.abs

/**
 * Offscreen `512×512` tile cache backed by [LruCache] and [MemoryGovernor.bitmapPool].
 *
 * Uses power-of-two LOD zoom buckets (`0.25x, 0.5x, 1x, 2x, 4x`) so strokes stay sharp at high zoom
 * while preventing excessive tile counts when zoomed far out.
 *
 * Each tile is cleared with the opaque canvas background color before drawing strokes so that
 * Multiply Highlighter strokes blend accurately against both the canvas and underlying dark ink.
 */
class TileCache(
    private val memoryGovernor: MemoryGovernor,
    private val paintHelper: StrokePaintHelper,
) {
    private class TileEntry(
        val bitmap: Bitmap,
        val lodIndex: Int,
        val tileX: Int,
        val tileY: Int,
        val backgroundColor: Int,
    )

    private val lru = object : LruCache<Long, TileEntry>(memoryGovernor.tileCacheBudgetBytes) {
        override fun sizeOf(key: Long, value: TileEntry): Int =
            value.bitmap.allocationByteCount

        override fun entryRemoved(
            evicted: Boolean,
            key: Long,
            oldValue: TileEntry,
            newValue: TileEntry?,
        ) {
            if (oldValue !== newValue) {
                memoryGovernor.bitmapPool.releaseDeferred(oldValue.bitmap)
            }
        }
    }

    private val tileCanvas = Canvas()
    private val reusablePath = Path()
    private val scratchStrokes = ArrayList<StrokeElement>(256)
    private val originGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    private val trimCallback: (Int) -> Unit = { targetBytes ->
        if (targetBytes <= 0) {
            lru.evictAll()
        } else {
            lru.trimToSize(targetBytes)
        }
    }

    init {
        memoryGovernor.registerTileCache(
            usageProvider = { lru.size().toLong() },
            onTrim = trimCallback,
        )
    }

    fun release() {
        memoryGovernor.unregisterTileCache(trimCallback)
        lru.evictAll()
    }

    fun beginFrame() {
        memoryGovernor.bitmapPool.promoteStaged()
    }

    /**
     * Returns an existing cached tile or renders a fresh one on cache miss using [SpatialGrid].
     */
    fun getOrRenderTile(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        backgroundColor: Int,
        spatialGrid: SpatialGrid,
    ): Bitmap {
        val key = packTileKey(lodIndex, tileX, tileY)
        val cached = lru.get(key)
        if (cached != null && cached.backgroundColor == backgroundColor && !cached.bitmap.isRecycled) {
            return cached.bitmap
        }

        val scale = LOD_SCALES[lodIndex]
        val worldTileSize = TILE_SIZE_PX / scale
        val worldLeft = tileX * worldTileSize
        val worldTop = tileY * worldTileSize
        val worldRight = worldLeft + worldTileSize
        val worldBottom = worldTop + worldTileSize

        val bitmap = memoryGovernor.bitmapPool.acquire()
        tileCanvas.setBitmap(bitmap)
        tileCanvas.drawColor(backgroundColor)

        tileCanvas.save()
        tileCanvas.scale(scale, scale)
        tileCanvas.translate(-worldLeft, -worldTop)

        // Subtle origin crosshair at world (0, 0) so users can always orient on the infinite canvas.
        if (worldLeft <= 24f && worldRight >= -24f && worldTop <= 24f && worldBottom >= -24f) {
            originGuidePaint.color = if (StrokePaintHelper.isDarkColor(backgroundColor)) {
                0x38FFFFFF
            } else {
                0x28000000
            }
            originGuidePaint.strokeWidth = (1.5f / scale).coerceIn(0.5f, 3f)
            val arm = 18f / scale
            tileCanvas.drawLine(-arm, 0f, arm, 0f, originGuidePaint)
            tileCanvas.drawLine(0f, -arm, 0f, arm, originGuidePaint)
        }

        spatialGrid.queryRect(
            left = worldLeft,
            top = worldTop,
            right = worldRight,
            bottom = worldBottom,
            outStrokes = scratchStrokes,
        )
        for (i in 0 until scratchStrokes.size) {
            val stroke = scratchStrokes[i]
            StrokeSmoother.buildSmoothPath(stroke.points, stroke.pointCount, reusablePath)
            paintHelper.drawStroke(tileCanvas, reusablePath, stroke)
        }
        tileCanvas.restore()
        tileCanvas.setBitmap(null)

        lru.put(
            key,
            TileEntry(
                bitmap = bitmap,
                lodIndex = lodIndex,
                tileX = tileX,
                tileY = tileY,
                backgroundColor = backgroundColor,
            ),
        )
        return bitmap
    }

    /**
     * Invalidates ONLY tiles across all cached LODs whose world bounding box intersects [bounds].
     */
    fun invalidateWorldBounds(bounds: WorldBounds) {
        val snapshot = lru.snapshot()
        for ((key, entry) in snapshot) {
            val worldTileSize = TILE_SIZE_PX / LOD_SCALES[entry.lodIndex]
            val tLeft = entry.tileX * worldTileSize
            val tTop = entry.tileY * worldTileSize
            val tRight = tLeft + worldTileSize
            val tBottom = tTop + worldTileSize
            if (bounds.intersects(tLeft, tTop, tRight, tBottom)) {
                lru.remove(key)
            }
        }
    }

    fun clear() {
        lru.evictAll()
    }

    fun usedBytes(): Long = lru.size().toLong()

    companion object {
        const val TILE_SIZE_PX = 512

        val LOD_SCALES = floatArrayOf(0.25f, 0.5f, 1.0f, 2.0f, 4.0f)

        fun chooseLodIndex(zoom: Float): Int {
            var bestIdx = 2
            var bestDist = Float.POSITIVE_INFINITY
            for (i in LOD_SCALES.indices) {
                val dist = abs(LOD_SCALES[i] - zoom)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = i
                }
            }
            return bestIdx
        }

        private const val COORD_BIAS = 1 shl 28 // supports +/- 268M tiles per axis

        private fun packTileKey(lodIndex: Int, tileX: Int, tileY: Int): Long {
            val lodBits = (lodIndex.toLong() and 0xFL) shl 60
            val xBits = ((tileX + COORD_BIAS).toLong() and 0x3FFFFFFFL) shl 30
            val yBits = (tileY + COORD_BIAS).toLong() and 0x3FFFFFFFL
            return lodBits or xBits or yBits
        }
    }
}
