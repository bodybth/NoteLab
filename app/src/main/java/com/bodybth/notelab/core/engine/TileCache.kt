package com.bodybth.notelab.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.util.LruCache
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Offscreen `512×512` tile cache backed by [LruCache] and [MemoryGovernor.bitmapPool].
 *
 * Zero-Extra-RAM Multi-Layer Architecture:
 * All visible [Layer]s (sorted by `orderIndex`, honoring per-layer `opacity`) are composited
 * directly into the single per-tile `512×512` bitmap—never allocating separate tile caches per layer.
 *
 * Supports O(1) cache-only lookups and cross-LOD fallback tiles so [StandardDualLayerRenderer]
 * enforces a strict `<= 6ms` per-frame rasterization budget on 3GB tablets (Samsung Galaxy Tab A7),
 * eliminating UI freezes even with 5,000+ dense strokes on screen.
 */
class TileCache(
    private val memoryGovernor: MemoryGovernor,
    private val paintHelper: StrokePaintHelper,
) {
    data class FallbackTile(
        val bitmap: Bitmap,
        val srcRect: Rect,
    )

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
    private val fallbackSrcRect = Rect()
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
     * O(1) lookup for an already-rendered tile without triggering rasterization.
     */
    fun getCachedTileOnly(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        backgroundColor: Int,
        layersVersion: Int,
    ): Bitmap? {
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
        return null
    }

    /**
     * Finds a cached coarser-LOD parent tile covering `(lodIndex, tileX, tileY)` so deferred tiles
     * can display a smooth low-res preview while streaming within the 6ms per-frame budget.
     */
    fun findCoarserFallbackTile(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        backgroundColor: Int,
        layersVersion: Int,
    ): FallbackTile? {
        val targetScale = LOD_SCALES[lodIndex]
        val targetWorldSize = TILE_SIZE_PX / targetScale
        val targetWorldLeft = tileX * targetWorldSize
        val targetWorldTop = tileY * targetWorldSize

        for (parentLod in (lodIndex - 1) downTo 0) {
            val parentScale = LOD_SCALES[parentLod]
            val parentWorldSize = TILE_SIZE_PX / parentScale
            val ptx = floor(targetWorldLeft / parentWorldSize).toInt()
            val pty = floor(targetWorldTop / parentWorldSize).toInt()
            val bmp = getCachedTileOnly(parentLod, ptx, pty, backgroundColor, layersVersion) ?: continue

            val parentWorldLeft = ptx * parentWorldSize
            val parentWorldTop = pty * parentWorldSize
            val u0 = ((targetWorldLeft - parentWorldLeft) / parentWorldSize).coerceIn(0f, 1f)
            val v0 = ((targetWorldTop - parentWorldTop) / parentWorldSize).coerceIn(0f, 1f)
            val u1 = ((targetWorldLeft + targetWorldSize - parentWorldLeft) / parentWorldSize).coerceIn(u0, 1f)
            val v1 = ((targetWorldTop + targetWorldSize - parentWorldTop) / parentWorldSize).coerceIn(v0, 1f)
            val sl = (u0 * TILE_SIZE_PX).roundToInt().coerceIn(0, TILE_SIZE_PX - 1)
            val st = (v0 * TILE_SIZE_PX).roundToInt().coerceIn(0, TILE_SIZE_PX - 1)
            val sr = (u1 * TILE_SIZE_PX).roundToInt().coerceIn(sl + 1, TILE_SIZE_PX)
            val sb = (v1 * TILE_SIZE_PX).roundToInt().coerceIn(st + 1, TILE_SIZE_PX)
            fallbackSrcRect.set(sl, st, sr, sb)
            return FallbackTile(bmp, fallbackSrcRect)
        }
        return null
    }

    /**
     * Returns an existing cached tile or renders a fresh one on cache miss using [SpatialGrid],
     * compositing all visible [layers] directly into the single tile bitmap with LOD vertex decimation.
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
        getCachedTileOnly(lodIndex, tileX, tileY, backgroundColor, layersVersion)?.let { return it }

        val key = packTileKey(lodIndex, tileX, tileY)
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
                        paintHelper.drawElement(
                            canvas = tileCanvas,
                            element = el,
                            reusablePath = reusablePath,
                            darkPdfMode = false,
                            layerOpacity = layerAlpha,
                            renderScale = scale,
                        )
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
                        paintHelper.drawElement(
                            canvas = tileCanvas,
                            element = el,
                            reusablePath = reusablePath,
                            darkPdfMode = false,
                            layerOpacity = layerAlpha,
                            renderScale = scale,
                        )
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

    /** Evicts every cached tile across ALL LOD zoom buckets immediately. */
    fun clearAll() {
        lru.evictAll()
    }

    fun clear() = clearAll()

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
