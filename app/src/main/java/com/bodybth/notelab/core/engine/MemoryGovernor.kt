package com.bodybth.notelab.core.engine

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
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
) {
    val tileCacheUsedMb: Float get() = tileCacheUsedBytes / (1024f * 1024f)
    val tileCacheBudgetMb: Float get() = tileCacheBudgetBytes / (1024f * 1024f)
    val pdfTileUsedMb: Float get() = pdfTileUsedBytes / (1024f * 1024f)
    val pdfTileBudgetMb: Float get() = pdfTileBudgetBytes / (1024f * 1024f)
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
    private val stagedForNextFrame = ArrayList<Bitmap>(8)

    val count: Int
        @Synchronized get() = available.size + stagedForNextFrame.size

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
        if (available.size + stagedForNextFrame.size < maxPooledBitmaps) {
            stagedForNextFrame.add(bitmap)
        } else {
            bitmap.recycle()
        }
    }

    @Synchronized
    fun promoteStaged() {
        for (i in 0 until stagedForNextFrame.size) {
            val bmp = stagedForNextFrame[i]
            if (!bmp.isRecycled && available.size < maxPooledBitmaps) {
                available.addLast(bmp)
            } else if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
        stagedForNextFrame.clear()
    }

    @Synchronized
    fun clear() {
        while (available.isNotEmpty()) {
            val bmp = available.removeLast()
            if (!bmp.isRecycled) bmp.recycle()
        }
        for (i in 0 until stagedForNextFrame.size) {
            val bmp = stagedForNextFrame[i]
            if (!bmp.isRecycled) bmp.recycle()
        }
        stagedForNextFrame.clear()
    }
}

/**
 * Inspects device RAM class at startup and enforces strict Ink + PDF TileCache budgets so NoteLab
 * stays comfortably within 120–180MB on 3GB tablets (Galaxy Tab A7) while scaling smoothly
 * on 8GB devices (Galaxy A15).
 */
class MemoryGovernor(context: Context) {
    private val activityManager =
        context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    val memoryClassMb: Int = max(activityManager.memoryClass, 64)
    val isLowRamDevice: Boolean = activityManager.isLowRamDevice

    /**
     * Strict Ink TileCache budget in bytes.
     */
    val tileCacheBudgetBytes: Int = when {
        isLowRamDevice || memoryClassMb <= 192 -> 32 * MB
        memoryClassMb <= 256 -> 44 * MB
        memoryClassMb <= 384 -> 64 * MB
        else -> 96 * MB
    }

    /**
     * Strict PDF viewport TileCache budget in bytes:
     * ~24MB on 3GB tablets (Tab A7) -> ~24 ARGB_8888 tiles or ~48 RGB_565 tiles;
     * up to 56MB on 8GB phones (A15).
     */
    val pdfTileCacheBudgetBytes: Int = when {
        isLowRamDevice || memoryClassMb <= 192 -> 24 * MB
        memoryClassMb <= 256 -> 32 * MB
        memoryClassMb <= 384 -> 44 * MB
        else -> 56 * MB
    }

    val bitmapPool: BitmapPool = BitmapPool(
        tileSizePx = TileCache.TILE_SIZE_PX,
        maxPooledBitmaps = if (tileCacheBudgetBytes <= 48 * MB) 8 else 16,
    )

    private val trimListeners = mutableListOf<(Int) -> Unit>()
    private val pdfTrimListeners = mutableListOf<(Int) -> Unit>()
    private var tileCacheUsageProvider: (() -> Long)? = null
    private var pdfTileStatsProvider: (() -> PdfTileStats)? = null

    fun registerTileCache(usageProvider: () -> Long, onTrim: (Int) -> Unit) {
        tileCacheUsageProvider = usageProvider
        trimListeners.add(onTrim)
    }

    fun unregisterTileCache(onTrim: (Int) -> Unit) {
        trimListeners.remove(onTrim)
    }

    fun registerPdfTileCache(statsProvider: () -> PdfTileStats, onTrim: (Int) -> Unit) {
        pdfTileStatsProvider = statsProvider
        pdfTrimListeners.add(onTrim)
    }

    fun unregisterPdfTileCache(onTrim: (Int) -> Unit) {
        pdfTrimListeners.remove(onTrim)
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                trimListeners.forEach { it(0) }
                pdfTrimListeners.forEach { it(0) }
                bitmapPool.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                trimListeners.forEach { it(tileCacheBudgetBytes / 3) }
                pdfTrimListeners.forEach { it(pdfTileCacheBudgetBytes / 3) }
                bitmapPool.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                trimListeners.forEach { it(tileCacheBudgetBytes / 2) }
                pdfTrimListeners.forEach { it(pdfTileCacheBudgetBytes / 2) }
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
        return MemorySnapshot(
            deviceMemoryClassMb = memoryClassMb,
            isLowRamDevice = isLowRamDevice,
            heapUsedMb = heapUsed,
            heapMaxMb = heapMax,
            tileCacheUsedBytes = tileCacheUsageProvider?.invoke() ?: 0L,
            tileCacheBudgetBytes = tileCacheBudgetBytes.toLong(),
            pooledBitmapCount = bitmapPool.count,
            pdfTileCount = pdfStats.tileCount,
            pdfTileUsedBytes = pdfStats.usedBytes,
            pdfTileBudgetBytes = pdfStats.budgetBytes,
            pdfBitmapConfig = pdfStats.bitmapConfigName,
        )
    }

    companion object {
        private const val MB = 1024 * 1024
    }
}
