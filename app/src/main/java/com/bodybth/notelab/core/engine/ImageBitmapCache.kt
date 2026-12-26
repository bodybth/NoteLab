package com.bodybth.notelab.core.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.bodybth.notelab.core.storage.ImageAssetStore
import com.bodybth.notelab.core.storage.ImageDownsampler
import java.io.File

/**
 * Memory-governed LRU cache for decoded [ImageElement] bitmaps (12–16 MB ceiling on 3GB tablets).
 * Bitmaps are loaded on-demand from [ImageAssetStore] and evicted immediately on [onTrimMemory]
 * or tab virtualization.
 */
class ImageBitmapCache(
    private val memoryGovernor: MemoryGovernor,
    private val assetStore: ImageAssetStore,
) {
    private val lru = object : LruCache<String, Bitmap>(memoryGovernor.imageCacheBudgetBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
    }

    private val trimCallback: (Int) -> Unit = { targetBytes ->
        if (targetBytes <= 0) {
            lru.evictAll()
        } else {
            lru.trimToSize(targetBytes)
        }
    }

    init {
        memoryGovernor.registerImageCache(
            usageProvider = { lru.size().toLong() },
            onTrim = trimCallback,
        )
    }

    fun getOrLoad(assetId: String): Bitmap? {
        val cached = lru.get(assetId)
        if (cached != null && !cached.isRecycled) return cached

        val file = assetStore.resolveAssetFile(assetId) ?: return null
        val decoded = decodeBounded(file) ?: return null
        lru.put(assetId, decoded)
        return decoded
    }

    fun evictAll() {
        lru.evictAll()
    }

    fun trimToSize(maxBytes: Int) {
        if (maxBytes <= 0) lru.evictAll() else lru.trimToSize(maxBytes)
    }

    fun usedBytes(): Long = lru.size().toLong()

    fun release() {
        memoryGovernor.unregisterImageCache(trimCallback)
        lru.evictAll()
    }

    private fun decodeBounded(file: File): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = ImageDownsampler.calculateInSampleSize(
                    bounds.outWidth,
                    bounds.outHeight,
                    ImageDownsampler.DEFAULT_MAX_DIMENSION_PX,
                )
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }
}
