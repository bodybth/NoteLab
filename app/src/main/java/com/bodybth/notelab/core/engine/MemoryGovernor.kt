package com.bodybth.notelab.core.engine

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max

data class MemorySnapshot(
    val deviceMemoryClassMb: Int,
    val isLowRamDevice: Boolean,
    val heapUsedMb: Float,
    val heapMaxMb: Float,
    val tileCacheUsedBytes: Long,
    val tileCacheBudgetBytes: Long,
    val pooledBitmapCount: Int,
    val pdfTileCount: Int = 0,
    val pdfTileUsedBytes: Long = 0L,
    val pdfTileBudgetBytes: Long = 0L,
    val pdfBitmapConfig: String = "ARGB_8888",
    val activePaneCount: Int = 1,
    val imageCacheUsedBytes: Long = 0L,
    val imageCacheBudgetBytes: Long = 0L,
) {
    val tileCacheUsedMb: Float get() = tileCacheUsedBytes / (1024f * 1024f)
    val tileCacheBudgetMb: Float get() = tileCacheBudgetBytes / (1024f * 1024f)
    val pdfTileUsedMb: Float get() = pdfTileUsedBytes / (1024f * 1024f)
    val pdfTileBudgetMb: Float get() = pdfTileBudgetBytes / (1024f * 1024f)
    val imageCacheUsedMb: Float get() = imageCacheUsedBytes / (1024f * 1024f)
    val imageCacheBudgetMb: Float get() = imageCacheBudgetBytes / (1024f * 1024f)
}

/**
 * Pure-Kotlin memory budget calculator supporting dynamic 50/50 Split-Screen budget sharing
 * so two simultaneous panes NEVER exceed the single-device RAM ceiling on 3GB tablets (Tab A7).
 */
data class MemoryBudgetAllocation(
    val totalTileCacheBudgetBytes: Int,
    val perPaneTileCacheBudgetBytes: Int,
    val totalPdfTileCacheBudgetBytes: Int,
    val perPanePdfTileCacheBudgetBytes: Int,
    val imageCacheBudgetBytes: Int,
    val activePaneCount: Int,
)

object MemoryBudgetAllocator {
    const val MB = 1024 * 1024

    fun compute(
        memoryClassMb: Int,
        isLowRamDevice: Boolean,
        activePaneCount: Int = 1,
    ): MemoryBudgetAllocation {
        val panes = activePaneCount.coerceIn(1, 2)
        val totalTile = when {
            isLowRamDevice || memoryClassMb <= 192 -> 32 * MB
            memoryClassMb <= 256 -> 44 * MB
            memoryClassMb <= 384 -> 64 * MB
            else -> 96 * MB
        }
        val totalPdf = when {
            isLowRamDevice || memoryClassMb <= 192 -> 24 * MB
            memoryClassMb <= 256 -> 32 * MB
            memoryClassMb <= 384 -> 44 * MB
            else -> 56 * MB
        }
        val imageBudget = when {
            isLowRamDevice || memoryClassMb <= 192 -> 12 * MB
            memoryClassMb <= 256 -> 16 * MB
            memoryClassMb <= 384 -> 24 * MB
            else -> 32 * MB
        }
        return MemoryBudgetAllocation(
            totalTileCacheBudgetBytes = totalTile,
            perPaneTileCacheBudgetBytes = (totalTile / panes).coerceAtLeast(8 * MB),
            totalPdfTileCacheBudgetBytes = totalPdf,
            perPanePdfTileCacheBudgetBytes = (totalPdf / panes).coerceAtLeast(8 * MB),
            imageCacheBudgetBytes = imageBudget,
            activePaneCount = panes,
        )
    }
}

/**
 * Pool for recycling fixed-size `512×512` `ARGB_8888` tile [Bitmap]s to eliminate GC churn.
 * Uses a 1-frame staging list so bitmaps evicted mid-frame are never mutated while HWUI's
 * display list for that frame still references them.
 */
class BitmapPool(
    val tileSizePx: Int = TileCache.TILE_SIZE_PX,
    private val maxPooledBitmaps: Int = 12,
) {
    private val available = ArrayDeque<Bitmap>(maxPooledBitmaps)
    private val stagedFrame1 = ArrayList<Bitmap>(8)
    private val stagedFrame2 = ArrayList<Bitmap>(8)

    val count: Int
        @Synchronized get() = available.size + stagedFrame1.size + stagedFrame2.size

    @Synchronized
    fun acquire(): Bitmap {
        while (available.isNotEmpty()) {
            val candidate = available.removeLast()
            if (!candidate.isRecycled &&
                candidate.width == tileSizePx &&
                candidate.height == tileSizePx &&
                candidate.isMutable
            ) {
                return candidate
            }
        }
        return Bitmap.createBitmap(tileSizePx, tileSizePx, Bitmap.Config.ARGB_8888)
    }

    @Synchronized
    fun releaseDeferred(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (available.size + stagedFrame1.size + stagedFrame2.size < maxPooledBitmaps) {
            stagedFrame1.add(bitmap)
        } else {
            // Let GC reclaim once HWUI finishes referencing it; avoid recycling mid-frame
            stagedFrame1.add(bitmap)
        }
    }

    @Synchronized
    fun promoteStaged() {
        for (i in 0 until stagedFrame2.size) {
            val bmp = stagedFrame2[i]
            if (!bmp.isRecycled && available.size < maxPooledBitmaps) {
                available.addLast(bmp)
            } else if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
        stagedFrame2.clear()
        if (stagedFrame1.isNotEmpty()) {
            stagedFrame2.addAll(stagedFrame1)
            stagedFrame1.clear()
        }
    }

    @Synchronized
    fun clear() {
        while (available.isNotEmpty()) {
            val bmp = available.removeLast()
            if (!bmp.isRecycled) bmp.recycle()
        }
        for (i in 0 until stagedFrame1.size) {
            val bmp = stagedFrame1[i]
            if (!bmp.isRecycled) bmp.recycle()
        }
        stagedFrame1.clear()
        for (i in 0 until stagedFrame2.size) {
            val bmp = stagedFrame2[i]
            if (!bmp.isRecycled) bmp.recycle()
        }
        stagedFrame2.clear()
    }
}

/**
 * Inspects device RAM class at startup and enforces strict Ink TileCache, PDF TileCache, and
 * ImageBitmapCache budgets so NoteLab stays comfortably within 120–180MB on 3GB tablets
 * (Galaxy Tab A7) — dynamically splitting budgets 50/50 whenever Split Screen is active.
 */
class MemoryGovernor(context: Context) {
    private val activityManager =
        context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    val memoryClassMb: Int = max(activityManager.memoryClass, 64)
    val isLowRamDevice: Boolean = activityManager.isLowRamDevice

    private val baseAllocation = MemoryBudgetAllocator.compute(memoryClassMb, isLowRamDevice, activePaneCount = 1)

    val tileCacheBudgetBytes: Int = baseAllocation.totalTileCacheBudgetBytes
    val pdfTileCacheBudgetBytes: Int = baseAllocation.totalPdfTileCacheBudgetBytes
    val imageCacheBudgetBytes: Int = baseAllocation.imageCacheBudgetBytes

    @Volatile
    var activePaneCount: Int = 1
        private set

    val perPaneTileCacheBudgetBytes: Int
        get() = MemoryBudgetAllocator.compute(memoryClassMb, isLowRamDevice, activePaneCount).perPaneTileCacheBudgetBytes

    val bitmapPool: BitmapPool = BitmapPool(
        tileSizePx = TileCache.TILE_SIZE_PX,
        maxPooledBitmaps = if (tileCacheBudgetBytes <= 48 * MB) 8 else 16,
    )

    private data class TileCacheRegistration(
        val usageProvider: () -> Long,
        val onTrim: (Int) -> Unit,
        val onResizeBudget: (Int) -> Unit,
    )

    private data class ImageCacheRegistration(
        val usageProvider: () -> Long,
        val onTrim: (Int) -> Unit,
    )

    private val tileCaches = CopyOnWriteArrayList<TileCacheRegistration>()
    private val pdfTrimListeners = CopyOnWriteArrayList<(Int) -> Unit>()
    private val imageCaches = CopyOnWriteArrayList<ImageCacheRegistration>()
    private var pdfTileStatsProvider: (() -> PdfTileStats)? = null

    fun registerTileCache(
        usageProvider: () -> Long,
        onTrim: (Int) -> Unit,
        onResizeBudget: (Int) -> Unit = onTrim,
    ) {
        val reg = TileCacheRegistration(usageProvider, onTrim, onResizeBudget)
        tileCaches.add(reg)
        // Enforce current split budget immediately on newly attached pane
        onResizeBudget(perPaneTileCacheBudgetBytes)
    }

    fun unregisterTileCache(onTrim: (Int) -> Unit) {
        tileCaches.removeAll { it.onTrim === onTrim }
    }

    fun registerPdfTileCache(statsProvider: () -> PdfTileStats, onTrim: (Int) -> Unit) {
        pdfTileStatsProvider = statsProvider
        pdfTrimListeners.add(onTrim)
    }

    fun unregisterPdfTileCache(onTrim: (Int) -> Unit) {
        pdfTrimListeners.remove(onTrim)
    }

    fun registerImageCache(usageProvider: () -> Long, onTrim: (Int) -> Unit) {
        imageCaches.add(ImageCacheRegistration(usageProvider, onTrim))
    }

    fun unregisterImageCache(onTrim: (Int) -> Unit) {
        imageCaches.removeAll { it.onTrim === onTrim }
    }

    /**
     * Dynamically updates active pane count (`1` for single editor, `2` for Split Screen).
     * Immediately splits TileCache budget 50/50 across panes when entering Split Screen and restores
     * 100% budget upon returning to single pane.
     */
    fun setActivePaneCount(count: Int) {
        val clamped = count.coerceIn(1, 2)
        if (activePaneCount == clamped) return
        activePaneCount = clamped
        val alloc = MemoryBudgetAllocator.compute(memoryClassMb, isLowRamDevice, clamped)
        for (reg in tileCaches) {
            reg.onResizeBudget(alloc.perPaneTileCacheBudgetBytes)
        }
        if (clamped == 2) {
            // Trim PDF & image caches cleanly to keep combined footprint well below 3GB ceiling
            pdfTrimListeners.forEach { it(alloc.perPanePdfTileCacheBudgetBytes) }
            imageCaches.forEach { it.onTrim((alloc.imageCacheBudgetBytes * 2) / 3) }
            bitmapPool.clear()
        }
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        val alloc = MemoryBudgetAllocator.compute(memoryClassMb, isLowRamDevice, activePaneCount)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                tileCaches.forEach { it.onTrim(0) }
                pdfTrimListeners.forEach { it(0) }
                imageCaches.forEach { it.onTrim(0) }
                bitmapPool.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                tileCaches.forEach { it.onTrim(alloc.perPaneTileCacheBudgetBytes / 3) }
                pdfTrimListeners.forEach { it(alloc.perPanePdfTileCacheBudgetBytes / 3) }
                imageCaches.forEach { it.onTrim(alloc.imageCacheBudgetBytes / 3) }
                bitmapPool.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                tileCaches.forEach { it.onTrim(alloc.perPaneTileCacheBudgetBytes / 2) }
                pdfTrimListeners.forEach { it(alloc.perPanePdfTileCacheBudgetBytes / 2) }
                imageCaches.forEach { it.onTrim(alloc.imageCacheBudgetBytes / 2) }
            }
        }
    }

    fun snapshot(): MemorySnapshot {
        val runtime = Runtime.getRuntime()
        val heapUsed = (runtime.totalMemory() - runtime.freeMemory()) / (1024f * 1024f)
        val heapMax = runtime.maxMemory() / (1024f * 1024f)
        val pdfStats = pdfTileStatsProvider?.invoke() ?: PdfTileStats(
            budgetBytes = pdfTileCacheBudgetBytes.toLong(),
        )
        var combinedTiles = 0L
        for (reg in tileCaches) {
            combinedTiles += reg.usageProvider()
        }
        var combinedImages = 0L
        for (reg in imageCaches) {
            combinedImages += reg.usageProvider()
        }
        return MemorySnapshot(
            deviceMemoryClassMb = memoryClassMb,
            isLowRamDevice = isLowRamDevice,
            heapUsedMb = heapUsed,
            heapMaxMb = heapMax,
            tileCacheUsedBytes = combinedTiles,
            tileCacheBudgetBytes = tileCacheBudgetBytes.toLong(),
            pooledBitmapCount = bitmapPool.count,
            pdfTileCount = pdfStats.tileCount,
            pdfTileUsedBytes = pdfStats.usedBytes,
            pdfTileBudgetBytes = pdfStats.budgetBytes,
            pdfBitmapConfig = pdfStats.bitmapConfigName,
            activePaneCount = activePaneCount,
            imageCacheUsedBytes = combinedImages,
            imageCacheBudgetBytes = imageCacheBudgetBytes.toLong(),
        )
    }

    companion object {
        private const val MB = MemoryBudgetAllocator.MB
    }
}
