package com.bodybth.notelab.core.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.LruCache
import com.bodybth.notelab.core.engine.PdfTileCache
import com.bodybth.notelab.core.model.PageGeometry
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure pixel-conversion & bitmap-copy helper for converting `ARGB_8888` PDF renders into
 * `RGB_565` memory-saver tiles without ever passing an `RGB_565` bitmap to `PdfRenderer.Page.render`.
 */
object PdfBitmapConverter {
    /**
     * Copies an `ARGB_8888` [sourceArgb] bitmap into a target [dest] bitmap (e.g. `RGB_565`)
     * using a caller-owned reusable [Canvas] to keep allocations at zero.
     */
    fun copyViaCanvas(sourceArgb: Bitmap, dest: Bitmap, reusableCanvas: Canvas) {
        reusableCanvas.setBitmap(dest)
        reusableCanvas.drawBitmap(sourceArgb, 0f, 0f, null)
        reusableCanvas.setBitmap(null)
    }

    /**
     * Pure-Kotlin ARGB_8888 -> RGB_565 packed pixel converter (JVM unit-testable).
     * Composites alpha over opaque white background before packing into 5-6-5 bits.
     */
    fun convertArgbPixelsToRgb565(argbPixels: IntArray, outRgb565: ShortArray) {
        val count = minOf(argbPixels.size, outRgb565.size)
        for (i in 0 until count) {
            val c = argbPixels[i]
            val a = (c ushr 24) and 0xFF
            var r = (c ushr 16) and 0xFF
            var g = (c ushr 8) and 0xFF
            var b = c and 0xFF
            if (a < 255) {
                val invA = 255 - a
                r = (r * a + 255 * invA) / 255
                g = (g * a + 255 * invA) / 255
                b = (b * a + 255 * invA) / 255
            }
            val rgb565 = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or (b ushr 3)
            outRgb565[i] = rgb565.toShort()
        }
    }
}

/**
 * Single-threaded wrapper around Android SDK [PdfRenderer].
 *
 * CRITICAL ANDROID CONSTRAINT:
 * - `PdfRenderer.Page.render()` strictly requires `Bitmap.Config.ARGB_8888`.
 * - When `Memory Saver (RGB_565)` is enabled, this controller renders into ONE single reusable
 *   `512×512` `ARGB_8888` scratch bitmap (~1 MB total) on the single-threaded render dispatcher,
 *   then blits it into the pooled `RGB_565` cache tile via [Canvas.drawBitmap].
 */
class PdfDocumentController(context: Context) {
    private val appContext = context.applicationContext

    private val renderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NoteLab-PdfRender").apply { isDaemon = true }
    }
    val renderDispatcher = renderExecutor.asCoroutineDispatcher()

    // Single reusable ARGB_8888 scratch bitmap + canvas accessed ONLY on renderDispatcher
    private var scratchArgbTile: Bitmap? = null
    private val scratchCopyCanvas = Canvas()

    private class OpenPdfHandle(
        val pfd: ParcelFileDescriptor,
        val renderer: PdfRenderer,
    ) {
        fun closeQuietly() {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    private val openRenderers = object : LinkedHashMap<String, OpenPdfHandle>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OpenPdfHandle>?): Boolean {
            if (size > MAX_OPEN_RENDERERS) {
                eldest?.value?.closeQuietly()
                return true
            }
            return false
        }
    }

    private val missingSources = HashSet<String>()

    // Tiny low-res thumbnail cache (8MB max, RGB_565) for Document Overview grids
    private val thumbnailCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun inspectPdfPages(sourceUriOrPath: String): List<Pair<Float, Float>>? =
        withContext(renderDispatcher) {
            val handle = openHandleLocked(sourceUriOrPath) ?: return@withContext null
            val count = handle.renderer.pageCount
            val dims = ArrayList<Pair<Float, Float>>(count)
            for (i in 0 until count) {
                handle.renderer.openPage(i).use { page ->
                    dims.add(page.width.toFloat() to page.height.toFloat())
                }
            }
            dims
        }

    suspend fun verifySourceAccessible(sourceUriOrPath: String): Boolean =
        withContext(renderDispatcher) {
            missingSources.remove(sourceUriOrPath)
            openHandleLocked(sourceUriOrPath) != null
        }

    fun isSourceMissing(sourceUriOrPath: String): Boolean =
        synchronized(missingSources) { missingSources.contains(sourceUriOrPath) }

    fun clearSourceMissing(sourceUriOrPath: String) {
        synchronized(missingSources) { missingSources.remove(sourceUriOrPath) }
    }

    /**
     * Renders ONLY the clipped world rect `[srcLeftPt..srcRightPt, srcTopPt..srcBottomPt]` of a PDF page
     * into [targetBitmap]. Safely supports both `ARGB_8888` (direct render) and `RGB_565`
     * (renders into the single reusable `512×512` `ARGB_8888` scratch bitmap, then copies into `RGB_565`).
     */
    suspend fun renderTile(
        sourceUriOrPath: String,
        pdfPageIndex: Int,
        rotationDegrees: Int,
        srcLeftPt: Float,
        srcTopPt: Float,
        srcRightPt: Float,
        srcBottomPt: Float,
        targetBitmap: Bitmap,
    ): Boolean = withContext(renderDispatcher) {
        val handle = openHandleLocked(sourceUriOrPath) ?: return@withContext false
        if (pdfPageIndex !in 0 until handle.renderer.pageCount) return@withContext false
        if (targetBitmap.isRecycled) return@withContext false

        val srcWidth = (srcRightPt - srcLeftPt).coerceAtLeast(1e-3f)
        val srcHeight = (srcBottomPt - srcTopPt).coerceAtLeast(1e-3f)
        val scaleX = targetBitmap.width / srcWidth
        val scaleY = targetBitmap.height / srcHeight

        val needsScratchConvert = targetBitmap.config != Bitmap.Config.ARGB_8888
        val renderTarget = if (needsScratchConvert) {
            obtainScratchArgbTile(targetBitmap.width, targetBitmap.height)
        } else {
            targetBitmap
        }
        renderTarget.eraseColor(Color.WHITE)

        try {
            handle.renderer.openPage(pdfPageIndex).use { page ->
                val rawW = page.width.toFloat()
                val rawH = page.height.toFloat()
                val matrix = Matrix()
                applyPageRotationMatrix(matrix, rawW, rawH, rotationDegrees)
                matrix.postTranslate(-srcLeftPt, -srcTopPt)
                matrix.postScale(scaleX, scaleY)

                page.render(
                    renderTarget,
                    null,
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                )
            }
            if (needsScratchConvert) {
                if (targetBitmap.isRecycled) return@withContext false
                PdfBitmapConverter.copyViaCanvas(renderTarget, targetBitmap, scratchCopyCanvas)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to render PDF tile (page=$pdfPageIndex, config=${targetBitmap.config})", e)
            false
        }
    }

    /**
     * Renders or retrieves a low-res RGB_565 thumbnail for Document Overview grids.
     * Renders via an `ARGB_8888` buffer first (required by PdfRenderer) and copies into compact `RGB_565`.
     */
    suspend fun getOrRenderThumbnail(
        sourceUriOrPath: String,
        pdfPageIndex: Int,
        rotationDegrees: Int,
        maxDimensionPx: Int = 220,
    ): Bitmap? = withContext(renderDispatcher) {
        val rot = PageGeometry.normalizeRotation(rotationDegrees)
        val key = "$sourceUriOrPath#$pdfPageIndex#$rot#$maxDimensionPx"
        thumbnailCache.get(key)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val handle = openHandleLocked(sourceUriOrPath) ?: return@withContext null
        if (pdfPageIndex !in 0 until handle.renderer.pageCount) return@withContext null

        var tempArgb: Bitmap? = null
        try {
            handle.renderer.openPage(pdfPageIndex).use { page ->
                val rawW = page.width.toFloat().coerceAtLeast(1f)
                val rawH = page.height.toFloat().coerceAtLeast(1f)
                val effW = if (rot == 90 || rot == 270) rawH else rawW
                val effH = if (rot == 90 || rot == 270) rawW else rawH

                val scale = maxDimensionPx / max(effW, effH)
                val bmpW = (effW * scale).roundToInt().coerceIn(32, maxDimensionPx)
                val bmpH = (effH * scale).roundToInt().coerceIn(32, maxDimensionPx)

                tempArgb = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                }
                val matrix = Matrix()
                applyPageRotationMatrix(matrix, rawW, rawH, rot)
                matrix.postScale(bmpW / effW, bmpH / effH)

                page.render(tempArgb!!, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                val compactRgb565 = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.RGB_565)
                PdfBitmapConverter.copyViaCanvas(tempArgb!!, compactRgb565, scratchCopyCanvas)
                thumbnailCache.put(key, compactRgb565)
                compactRgb565
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to render PDF thumbnail (page=$pdfPageIndex)", e)
            null
        } finally {
            tempArgb?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    /**
     * Renders a single full PDF page into a caller-owned `ARGB_8888` [targetBitmap] (Image Export only).
     */
    suspend fun renderFullPageForExport(
        sourceUriOrPath: String,
        pdfPageIndex: Int,
        rotationDegrees: Int,
        targetBitmap: Bitmap,
        destLeftPx: Float,
        destTopPx: Float,
        destWidthPx: Float,
        destHeightPx: Float,
    ): Boolean = withContext(renderDispatcher) {
        val handle = openHandleLocked(sourceUriOrPath) ?: return@withContext false
        if (pdfPageIndex !in 0 until handle.renderer.pageCount) return@withContext false

        try {
            handle.renderer.openPage(pdfPageIndex).use { page ->
                val rawW = page.width.toFloat().coerceAtLeast(1f)
                val rawH = page.height.toFloat().coerceAtLeast(1f)
                val rot = PageGeometry.normalizeRotation(rotationDegrees)
                val effW = if (rot == 90 || rot == 270) rawH else rawW
                val effH = if (rot == 90 || rot == 270) rawW else rawH

                val matrix = Matrix()
                applyPageRotationMatrix(matrix, rawW, rawH, rot)
                matrix.postScale(destWidthPx / effW, destHeightPx / effH)
                matrix.postTranslate(destLeftPx, destTopPx)

                page.render(targetBitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to render PDF page for image export (page=$pdfPageIndex)", e)
            false
        }
    }

    fun clearThumbnails() {
        thumbnailCache.evictAll()
    }

    suspend fun closeSource(sourceUriOrPath: String) = withContext(renderDispatcher) {
        openRenderers.remove(sourceUriOrPath)?.closeQuietly()
        synchronized(missingSources) { missingSources.remove(sourceUriOrPath) }
    }

    fun closeAll() {
        renderExecutor.execute {
            for (handle in openRenderers.values) {
                handle.closeQuietly()
            }
            openRenderers.clear()
            thumbnailCache.evictAll()
            scratchArgbTile?.let { if (!it.isRecycled) it.recycle() }
            scratchArgbTile = null
        }
    }

    private fun obtainScratchArgbTile(width: Int, height: Int): Bitmap {
        val existing = scratchArgbTile
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        existing?.let { if (!it.isRecycled) it.recycle() }
        val created = Bitmap.createBitmap(
            width.coerceAtLeast(PdfTileCache.TILE_SIZE_PX),
            height.coerceAtLeast(PdfTileCache.TILE_SIZE_PX),
            Bitmap.Config.ARGB_8888,
        )
        scratchArgbTile = created
        return created
    }

    private fun openHandleLocked(sourceUriOrPath: String): OpenPdfHandle? {
        openRenderers[sourceUriOrPath]?.let { return it }

        val pfd: ParcelFileDescriptor? = try {
            if (sourceUriOrPath.startsWith("content://") || sourceUriOrPath.startsWith("file://")) {
                appContext.contentResolver.openFileDescriptor(Uri.parse(sourceUriOrPath), "r")
            } else {
                val file = File(sourceUriOrPath)
                if (file.exists() && file.canRead()) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to open PDF descriptor for $sourceUriOrPath", e)
            null
        }

        if (pfd == null) {
            synchronized(missingSources) { missingSources.add(sourceUriOrPath) }
            return null
        }

        return try {
            val renderer = PdfRenderer(pfd)
            val handle = OpenPdfHandle(pfd, renderer)
            openRenderers[sourceUriOrPath] = handle
            synchronized(missingSources) { missingSources.remove(sourceUriOrPath) }
            handle
        } catch (e: Exception) {
            Log.e(TAG, "Unable to create PdfRenderer for $sourceUriOrPath", e)
            runCatching { pfd.close() }
            synchronized(missingSources) { missingSources.add(sourceUriOrPath) }
            null
        }
    }

    companion object {
        private const val TAG = "PdfDocumentController"
        private const val MAX_OPEN_RENDERERS = 3

        fun applyPageRotationMatrix(
            matrix: Matrix,
            rawW: Float,
            rawH: Float,
            rotationDegrees: Int,
        ) {
            when (PageGeometry.normalizeRotation(rotationDegrees)) {
                90 -> {
                    matrix.postRotate(90f)
                    matrix.postTranslate(rawH, 0f)
                }
                180 -> {
                    matrix.postRotate(180f)
                    matrix.postTranslate(rawW, rawH)
                }
                270 -> {
                    matrix.postRotate(270f)
                    matrix.postTranslate(0f, rawW)
                }
                else -> Unit
            }
        }
    }
}
