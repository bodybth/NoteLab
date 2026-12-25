package com.bodybth.notelab.core.engine

import android.graphics.Bitmap
import android.util.LruCache
import com.bodybth.notelab.core.model.PdfRenderQuality
import com.bodybth.notelab.core.pdf.PdfDocumentController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

data class PdfTileStats(
    val tileCount: Int = 0,
    val usedBytes: Long = 0L,
    val budgetBytes: Long = 0L,
    val bitmapConfigName: String = "ARGB_8888",
)

/**
 * Viewport-only `512×512` PDF tile cache governed strictly by [MemoryGovernor].
 *
 * - Default bitmap config is `ARGB_8888` (High Quality) with runtime toggle to `RGB_565` (Memory Saver).
 * - Never blocks `onDraw()` on the UI thread: cache misses enqueue async tile renders on
 *   [PdfDocumentController.renderDispatcher] and invoke [onTileReady] to redraw smoothly.
 * - Aggressively trims off-screen tiles on [MemoryGovernor.onTrimMemory].
 */
class PdfTileCache(
    private val memoryGovernor: MemoryGovernor,
    private val pdfController: PdfDocumentController,
    private val onTileReady: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var bitmapConfig: Bitmap.Config = Bitmap.Config.ARGB_8888
    private var configGeneration: Int = 0
    private var bitmapPool = TypedBitmapPool(TILE_SIZE_PX, bitmapConfig, maxPoolSize = 10)
    private val inFlightKeys: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    private val budgetBytes: Int = memoryGovernor.pdfTileCacheBudgetBytes

    private val lru = object : LruCache<String, Bitmap>(budgetBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?,
        ) {
            if (oldValue !== newValue) {
                bitmapPool.releaseDeferred(oldValue)
            }
        }
    }

    private val trimCallback: (Int) -> Unit = { targetBytes ->
        if (targetBytes <= 0) {
            lru.evictAll()
            bitmapPool.clear()
        } else {
            lru.trimToSize(targetBytes)
        }
    }

    init {
        memoryGovernor.registerPdfTileCache(
            statsProvider = { currentStats() },
            onTrim = trimCallback,
        )
    }

    fun setRenderQuality(quality: PdfRenderQuality) {
        val desired = when (quality) {
            PdfRenderQuality.HIGH_ARGB_8888 -> Bitmap.Config.ARGB_8888
            PdfRenderQuality.MEMORY_SAVER_RGB_565 -> Bitmap.Config.RGB_565
        }
        if (desired == bitmapConfig) return
        configGeneration++
        bitmapConfig = desired
        lru.evictAll()
        bitmapPool.clear()
        bitmapPool = TypedBitmapPool(TILE_SIZE_PX, desired, maxPoolSize = 10)
        inFlightKeys.clear()
        onTileReady()
    }

    fun beginFrame() {
        bitmapPool.promoteStaged()
    }

    /**
     * Returns the cached PDF tile bitmap if ready, or schedules an async render and returns null.
     */
    fun getOrRequestTile(
        sourceUriOrPath: String,
        pageId: String,
        pdfPageIndex: Int,
        rotationDegrees: Int,
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
        srcLeftPt: Float,
        srcTopPt: Float,
        srcRightPt: Float,
        srcBottomPt: Float,
    ): Bitmap? {
        val key = makeKey(pageId, pdfPageIndex, rotationDegrees, lodIndex, tileX, tileY)
        lru.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        if (pdfController.isSourceMissing(sourceUriOrPath)) return null
        if (!inFlightKeys.add(key)) return null

        val targetConfig = bitmapConfig
        val launchGen = configGeneration
        scope.launch {
            try {
                val bmp = bitmapPool.acquire(targetConfig)
                val ok = pdfController.renderTile(
                    sourceUriOrPath = sourceUriOrPath,
                    pdfPageIndex = pdfPageIndex,
                    rotationDegrees = rotationDegrees,
                    srcLeftPt = srcLeftPt,
                    srcTopPt = srcTopPt,
                    srcRightPt = srcRightPt,
                    srcBottomPt = srcBottomPt,
                    targetBitmap = bmp,
                )
                if (ok && launchGen == configGeneration && targetConfig == bitmapConfig && !bmp.isRecycled) {
                    lru.put(key, bmp)
                    onTileReady()
                } else {
                    bitmapPool.releaseDeferred(bmp)
                }
            } finally {
                inFlightKeys.remove(key)
            }
        }
        return null
    }

    fun invalidatePage(pageId: String) {
        val prefix = "$pageId|"
        val snap = lru.snapshot()
        for (key in snap.keys) {
            if (key.startsWith(prefix)) {
                lru.remove(key)
            }
        }
    }

    fun clear() {
        lru.evictAll()
        inFlightKeys.clear()
    }

    fun currentStats(): PdfTileStats = PdfTileStats(
        tileCount = lru.snapshot().size,
        usedBytes = lru.size().toLong(),
        budgetBytes = budgetBytes.toLong(),
        bitmapConfigName = if (bitmapConfig == Bitmap.Config.RGB_565) "RGB_565" else "ARGB_8888",
    )

    fun release() {
        memoryGovernor.unregisterPdfTileCache(trimCallback)
        scope.cancel()
        lru.evictAll()
        bitmapPool.clear()
        inFlightKeys.clear()
    }

    private fun makeKey(
        pageId: String,
        pdfPageIndex: Int,
        rotation: Int,
        lodIndex: Int,
        tileX: Int,
        tileY: Int,
    ): String = "$pageId|$pdfPageIndex|$rotation|$lodIndex|$tileX|$tileY"

    private class TypedBitmapPool(
        private val sizePx: Int,
        private val config: Bitmap.Config,
        private val maxPoolSize: Int,
    ) {
        private val available = ArrayDeque<Bitmap>(maxPoolSize)
        private val staged = ArrayList<Bitmap>(8)

        @Synchronized
        fun acquire(expectedConfig: Bitmap.Config): Bitmap {
            if (expectedConfig == config) {
                while (available.isNotEmpty()) {
                    val b = available.removeLast()
                    if (!b.isRecycled && b.width == sizePx && b.height == sizePx && b.config == config) {
                        return b
                    }
                }
            }
            return Bitmap.createBitmap(sizePx, sizePx, expectedConfig)
        }

        @Synchronized
        fun releaseDeferred(bitmap: Bitmap) {
            if (bitmap.isRecycled) return
            if (bitmap.config == config && available.size + staged.size < maxPoolSize) {
                staged.add(bitmap)
            } else {
                bitmap.recycle()
            }
        }

        @Synchronized
        fun promoteStaged() {
            for (i in 0 until staged.size) {
                val b = staged[i]
                if (!b.isRecycled && available.size < maxPoolSize) {
                    available.addLast(b)
                } else if (!b.isRecycled) {
                    b.recycle()
                }
            }
            staged.clear()
        }

        @Synchronized
        fun clear() {
            while (available.isNotEmpty()) {
                val b = available.removeLast()
                if (!b.isRecycled) b.recycle()
            }
            for (i in 0 until staged.size) {
                val b = staged[i]
                if (!b.isRecycled) b.recycle()
            }
            staged.clear()
        }
    }

    companion object {
        const val TILE_SIZE_PX = 512
    }
}
