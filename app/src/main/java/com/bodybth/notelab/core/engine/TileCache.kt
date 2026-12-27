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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Immutable snapshot of the Infinite Canvas scene handed off to the single-threaded background
 * tile rasterization worker so there is ZERO lock contention and ZERO stroke iteration on the UI thread.
 */
data class TileSceneSnapshot(
    val generation: Long,
    val elements: List<Element>,
    val layers: List<Layer>,
    val hiddenElementIds: Set<String>,
    val backgroundColor: Int,
    val layersVersion: Int,
)

/**
 * Offscreen `512×512` tile cache backed by [LruCache], [MemoryGovernor.bitmapPool], and a dedicated
 * single-threaded background rasterization worker (`Dispatchers.Default.limitedParallelism(1)`).
 *
 * Zero-UI-Thread-Rasterization Guarantee:
 * - `onDraw()` NEVER iterates strokes or builds Bézier paths synchronously for static tiles.
 * - Missing or dirty tiles are queued into [TileRenderQueue] (prioritized closest to viewport center,
 *   cancelling stale off-screen/outdated-LOD jobs on every pan/zoom) and rendered off the UI thread.
 * - Soft dirty invalidation keeps displaying the previous bitmap while re-rasterizing in ~1–2ms so
 *   committing a stroke never causes a white flash.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TileCache(
    private val memoryGovernor: MemoryGovernor,
    imageBitmapCache: ImageBitmapCache? = null,
    private val onTileReady: () -> Unit = {},
) {
    data class FallbackTile(
        val bitmap: Bitmap,
        val srcRect: Rect,
    )

    data class CachedTileLookup(
        val bitmap: Bitmap,
        val isFresh: Boolean,
    )

    private class TileEntry(
        val bitmap: Bitmap,
        val lodIndex: Int,
        val tileX: Int,
        val tileY: Int,
        val backgroundColor: Int,
        val layersVersion: Int,
        val generation: Long,
        @Volatile var isDirty: Boolean = false,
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

    private val renderQueue = TileRenderQueue(maxCapacity = 48)
    private val wakeupChannel = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var latestSnapshot: TileSceneSnapshot = TileSceneSnapshot(
        generation = 0L,
        elements = emptyList(),
        layers = emptyList(),
        hiddenElementIds = emptySet(),
        backgroundColor = 0xFFFFFFFF.toInt(),
        layersVersion = 0,
    )

    @Volatile
    private var isReleased: Boolean = false

    // Worker-owned drawing objects (accessed strictly on the single background worker thread)
    private val workerPaintHelper = StrokePaintHelper(imageBitmapCache)
    private val workerCanvas = Canvas()
    private val workerPath = Path()
    private val workerSpatialGrid = SpatialGrid()
    private var workerGridGeneration: Long = -1L
    private val workerScratchElements = ArrayList<Element>(256)
    private val workerOriginGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    // UI-thread-only reusable rect for fallback lookup
    private val fallbackSrcRect = Rect()

    private val workerDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val workerScope = CoroutineScope(SupervisorJob() + workerDispatcher)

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
        startWorkerLoop()
    }

    private fun startWorkerLoop() {
        workerScope.launch {
            while (isActive && !isReleased) {
                val request = renderQueue.pollNext()
                if (request == null) {
                    wakeupChannel.receiveCatching()
                    continue
                }
                try {
                    if (isReleased || !renderQueue.isStillRelevant(request)) {
                        continue
                    }
                    val snap = latestSnapshot
                    if (snap.generation > request.generation) {
                        // A newer scene generation already superseded this tile; skip stale work
                        continue
                    }
                    rasterizeTileOnWorker(request, snap)
                } finally {
                    renderQueue.markCompleted(request.key)
                }
            }
        }
    }

    private fun rasterizeTileOnWorker(request: TileRenderRequest, snap: TileSceneSnapshot) {
        if (workerGridGeneration != snap.generation) {
            workerSpatialGrid.rebuildElements(snap.elements)
            workerGridGeneration = snap.generation
        }

        val scale = LOD_SCALES[request.lodIndex]
        val worldTileSize = TILE_SIZE_PX / scale
        val worldLeft = request.tileX * worldTileSize
        val worldTop = request.tileY * worldTileSize
        val worldRight = worldLeft + worldTileSize
        val worldBottom = worldTop + worldTileSize

        val bitmap = memoryGovernor.bitmapPool.acquire()
        workerCanvas.setBitmap(bitmap)
        workerCanvas.drawColor(snap.backgroundColor)

        workerCanvas.save()
        workerCanvas.scale(scale, scale)
        workerCanvas.translate(-worldLeft, -worldTop)

        if (worldLeft <= 24f && worldRight >= -24f && worldTop <= 24f && worldBottom >= -24f) {
            workerOriginGuidePaint.color = if (StrokePaintHelper.isDarkColor(snap.backgroundColor)) {
                0x38FFFFFF
            } else {
                0x28000000
            }
            workerOriginGuidePaint.strokeWidth = (1.5f / scale).coerceIn(0.5f, 3f)
            val arm = 18f / scale
            workerCanvas.drawLine(-arm, 0f, arm, 0f, workerOriginGuidePaint)
            workerCanvas.drawLine(0f, -arm, 0f, arm, workerOriginGuidePaint)
        }

        workerSpatialGrid.queryRectElements(
            left = worldLeft,
            top = worldTop,
            right = worldRight,
            bottom = worldBottom,
            outElements = workerScratchElements,
        )

        if (workerScratchElements.isNotEmpty()) {
            val layers = snap.layers
            val hiddenIds = snap.hiddenElementIds
            if (layers.size <= 1) {
                val singleLayer = layers.firstOrNull()
                if (singleLayer == null || singleLayer.isVisible) {
                    val layerAlpha = singleLayer?.opacity ?: 1f
                    for (i in 0 until workerScratchElements.size) {
                        val el = workerScratchElements[i]
                        if (hiddenIds.isNotEmpty() && el.id in hiddenIds) continue
                        workerPaintHelper.drawElement(
                            canvas = workerCanvas,
                            element = el,
                            reusablePath = workerPath,
                            darkPdfMode = false,
                            layerOpacity = layerAlpha,
                            renderScale = scale,
                        )
                    }
                }
            } else {
                for (lIdx in layers.indices) {
                    val layer = layers[lIdx]
                    if (!layer.isVisible) continue
                    val targetLayerId = layer.id
                    val layerAlpha = layer.opacity
                    for (i in 0 until workerScratchElements.size) {
                        val el = workerScratchElements[i]
                        if (el.layerId != targetLayerId) continue
                        if (hiddenIds.isNotEmpty() && el.id in hiddenIds) continue
                        workerPaintHelper.drawElement(
                            canvas = workerCanvas,
                            element = el,
                            reusablePath = workerPath,
                            darkPdfMode = false,
                            layerOpacity = layerAlpha,
                            renderScale = scale,
                        )
                    }
                }
            }
        }

        workerCanvas.restore()
        workerCanvas.setBitmap(null)

        if (isReleased) {
            memoryGovernor.bitmapPool.releaseDeferred(bitmap)
            return
        }

        val entry = TileEntry(
            bitmap = bitmap,
            lodIndex = request.lodIndex,
            tileX = request.tileX,
            tileY = request.tileY,
            backgroundColor = snap.backgroundColor,
            layersVersion = snap.layersVersion,
            generation = snap.generation,
            isDirty = false,
        )
        lru.put(request.key, entry)
        onTileReady()
    }

    fun release() {
        isReleased = true
        renderQueue.clear()
        wakeupChannel.close()
        workerScope.cancel()
        memoryGovernor.unregisterTileCache(trimCallback)
        lru.evictAll()
    }

    fun beginFrame() {
        memoryGovernor.bitmapPool.promoteStaged()
    }

    fun publishSceneSnapshot(snapshot: TileSceneSnapshot) {
        latestSnapshot = snapshot
    }

    fun updateViewport(
        lodIndex: Int,
        minTx: Int,
        maxTx: Int,
        minTy: Int,
        maxTy: Int,
        centerTx: Float,
        centerTy: Float,
    ) {
        renderQueue.updateViewport(
            lodIndex = lodIndex,
            minTx = minTx,
            maxTx = maxTx,
            minTy = minTy,
            maxTy = maxTy,
            centerTx = centerTx,
            centerTy = centerTy,
        )
    }

    /**
     * O(1) UI-thread lookup. Returns a cached bitmap immediately (even if marked dirty so there is
     * zero white flash during the ~1ms background refresh) along with [CachedTileLookup.isFresh].
     */
    fun getCachedTileForDraw(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        backgroundColor: Int,
        layersVersion: Int,
        generation: Long,
    ): CachedTileLookup? {
        val key = packTileKey(lodIndex, tileX, tileY)
        val cached = lru.get(key) ?: return null
        if (cached.bitmap.isRecycled) return null
        if (cached.backgroundColor != backgroundColor) return null
        val fresh = !cached.isDirty &&
            cached.layersVersion == layersVersion &&
            cached.generation == generation
        return CachedTileLookup(cached.bitmap, fresh)
    }

    /**
     * Enqueues a tile for off-thread background rasterization prioritized by viewport center.
     */
    fun requestTileAsync(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        centerTx: Float,
        centerTy: Float,
        generation: Long,
    ) {
        if (isReleased) return
        val key = packTileKey(lodIndex, tileX, tileY)
        if (renderQueue.enqueue(key, lodIndex, tileX, tileY, centerTx, centerTy, generation)) {
            wakeupChannel.trySend(Unit)
        }
    }

    /**
     * Finds a cached coarser-LOD parent tile covering `(lodIndex, tileX, tileY)` so uncached
     * high-LOD tiles show an instant low-res preview while rasterizing in the background.
     */
    fun findCoarserFallbackTile(
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        backgroundColor: Int,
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
            val entry = lru.get(packTileKey(parentLod, ptx, pty)) ?: continue
            if (entry.bitmap.isRecycled || entry.backgroundColor != backgroundColor) continue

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
            return FallbackTile(entry.bitmap, fallbackSrcRect)
        }
        return null
    }

    /**
     * Marks ONLY cached tiles intersecting [bounds] as dirty so they stay visible without flashing
     * while the background worker re-rasterizes them with the latest stroke/edit.
     */
    fun invalidateWorldBounds(bounds: WorldBounds) {
        val snapshot = lru.snapshot()
        for ((_, entry) in snapshot) {
            val worldTileSize = TILE_SIZE_PX / LOD_SCALES[entry.lodIndex]
            val tLeft = entry.tileX * worldTileSize
            val tTop = entry.tileY * worldTileSize
            val tRight = tLeft + worldTileSize
            val tBottom = tTop + worldTileSize
            if (bounds.intersects(tLeft, tTop, tRight, tBottom)) {
                entry.isDirty = true
            }
        }
    }

    /** Evicts every cached tile across ALL LOD zoom buckets immediately (e.g. Erase All / Reload). */
    fun clearAll() {
        renderQueue.clear()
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

        fun packTileKey(lodIndex: Int, tileX: Int, tileY: Int): Long {
            val lodBits = (lodIndex.toLong() and 0xFL) shl 60
            val xBits = ((tileX + COORD_BIAS).toLong() and 0x3FFFFFFFL) shl 30
            val yBits = (tileY + COORD_BIAS).toLong() and 0x3FFFFFFFL
            return lodBits or xBits or yBits
        }
    }
}
