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
) {
    val tileCacheUsedMb: Float get() = tileCacheUsedBytes / (1024f * 1024f)
    val tileCacheBudgetMb: Float get() = tileCacheBudgetBytes / (1024f * 1024f)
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

    /**
     * Stages an evicted bitmap for reuse on a subsequent frame (or recycles immediately if pool is full).
     */
    @Synchronized
    fun releaseDeferred(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (available.size + stagedForNextFrame.size < maxPooledBitmaps) {
            stagedForNextFrame.add(bitmap)
        } else {
            bitmap.recycle()
        }
    }

    /**
     * Moves bitmaps staged during previous frames into the active reusable pool.
     * Call at the beginning of a new frame after the prior frame has been submitted.
     */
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
 * Inspects device RAM class at startup and enforces strict TileCache budgets so NoteLab
 * stays comfortably within 120–180MB on 3GB tablets (Galaxy Tab A7) while scaling smoothly
 * on 8GB devices (Galaxy A15).
 */
class MemoryGovernor(context: Context) {
    private val activityManager =
        context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    val memoryClassMb: Int = max(activityManager.memoryClass, 64)
    val isLowRamDevice: Boolean = activityManager.isLowRamDevice

    /**
     * Strict tile cache budget in bytes:
     * - Low-RAM / <= 192MB heap class (e.g. 3GB Tab A7): 36 MB
     * - <= 256MB heap class: 48 MB
     * - <= 384MB heap class: 72 MB
     * - > 384MB heap class (e.g. 8GB A15): 112 MB
     */
    val tileCacheBudgetBytes: Int = when {
        isLowRamDevice || memoryClassMb <= 192 -> 36 * MB
        memoryClassMb <= 256 -> 48 * MB
        memoryClassMb <= 384 -> 72 * MB
        else -> 112 * MB
    }

    val bitmapPool: BitmapPool = BitmapPool(
        tileSizePx = TileCache.TILE_SIZE_PX,
        maxPooledBitmaps = if (tileCacheBudgetBytes <= 48 * MB) 8 else 16,
    )

    private val trimListeners = mutableListOf<(Int) -> Unit>()
    private var tileCacheUsageProvider: (() -> Long)? = null

    fun registerTileCache(usageProvider: () -> Long, onTrim: (Int) -> Unit) {
        tileCacheUsageProvider = usageProvider
        trimListeners.add(onTrim)
    }

    fun unregisterTileCache(onTrim: (Int) -> Unit) {
        trimListeners.remove(onTrim)
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                trimListeners.forEach { it(0) }
                bitmapPool.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                val targetBytes = tileCacheBudgetBytes / 3
                trimListeners.forEach { it(targetBytes) }
                bitmapPool.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                val targetBytes = tileCacheBudgetBytes / 2
                trimListeners.forEach { it(targetBytes) }
            }
        }
    }

    fun snapshot(): MemorySnapshot {
        val runtime = Runtime.getRuntime()
        val heapUsed = (runtime.totalMemory() - runtime.freeMemory()) / (1024f * 1024f)
        val heapMax = runtime.maxMemory() / (1024f * 1024f)
        return MemorySnapshot(
            deviceMemoryClassMb = memoryClassMb,
            isLowRamDevice = isLowRamDevice,
            heapUsedMb = heapUsed,
            heapMaxMb = heapMax,
            tileCacheUsedBytes = tileCacheUsageProvider?.invoke() ?: 0L,
            tileCacheBudgetBytes = tileCacheBudgetBytes.toLong(),
            pooledBitmapCount = bitmapPool.count,
        )
    }

    companion object {
        private const val MB = 1024 * 1024
    }
}
