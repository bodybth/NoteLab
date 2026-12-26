package com.bodybth.notelab.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.abs

/**
 * Offscreen `512×512` tile cache backed by [LruCache] and [MemoryGovernor.bitmapPool].
 *
 * Zero-Extra-RAM Multi-Layer Architecture:
 * All visible [Layer]s (sorted by `orderIndex`, honoring per-layer `opacity`) are composited
 * directly into the single per-tile `512×512` bitmap—never allocating separate tile caches per layer.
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
        val layersVersion: Int,
    )

    private val lru = object : LruCache<Long, TileEntry>(memoryGovernor.perPaneTileCacheBudgetBytes) {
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
    private val scratchElements = ArrayList<Element>(256)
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

    private val resizeCallback: (Int) -> Unit = { newBudgetBytes ->
        val safeBudget = newBudgetBytes.coerceAtLeast(4 * 1024 * 1024)
        lru.resize(safeBudget)
    }

    init {
        memoryGovernor.registerTileCache(
            usageProvider = { lru.size().toLong() },
            onTrim = trimCallback,
            onResizeBudget = resizeCallback,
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
     * Returns an existing cached tile or renders a fresh one on cache miss using [SpatialGrid],
     * compositing all visible [layers] directly into the single tile bitmap.
     */
    fun getOrRenderTile(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        backgroundColor: Int,
        spatialGrid: SpatialGrid,
        layers: List<Layer> = emptyList(),
        layersVersion: Int = 0,
        hiddenElementIds: Set<String> = emptySet(),
    ): Bitmap {
        val key = packTileKey(lodIndex, tileX, tileY)
        val cached = lru.get(key)
        if (
            cached != null &&
            cached.backgroundColor == backgroundColor &&
            cached.layersVersion == layersVersion &&
            !cached.bitmap.isRecycled
        ) {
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

        spatialGrid.queryRectElements(
            left = worldLeft,
            top = worldTop,
            right = worldRight,
            bottom = worldBottom,
            outElements = scratchElements,
        )

        if (scratchElements.isNotEmpty()) {
            if (layers.size <= 1) {
                val singleLayer = layers.firstOrNull()
                if (singleLayer == null || singleLayer.isVisible) {
                    val layerAlpha = singleLayer?.opacity ?: 1f
                    for (i in 0 until scratchElements.size) {
                        val el = scratchElements[i]
                        if (hiddenElementIds.isNotEmpty() && el.id in hiddenElementIds) continue
                        paintHelper.drawElement(tileCanvas, el, reusablePath, darkPdfMode = false, layerOpacity = layerAlpha)
                    }
                }
            } else {
                // Composite visible layers in strict ascending orderIndex order (zero extra bitmaps)
                for (lIdx in layers.indices) {
                    val layer = layers[lIdx]
                    if (!layer.isVisible) continue
                    val targetLayerId = layer.id
                    val layerAlpha = layer.opacity
                    for (i in 0 until scratchElements.size) {
                        val el = scratchElements[i]
                        if (el.layerId != targetLayerId) continue
                        if (hiddenElementIds.isNotEmpty() && el.id in hiddenElementIds) continue
                        paintHelper.drawElement(tileCanvas, el, reusablePath, darkPdfMode = false, layerOpacity = layerAlpha)
                    }
                }
            }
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
                layersVersion = layersVersion,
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
