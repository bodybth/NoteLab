package com.bodybth.notelab.core.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.bodybth.notelab.core.model.PageGeometry
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Single-threaded wrapper around Android SDK [PdfRenderer].
 *
 * Architectural guarantees:
 * - Strictly serialized on a dedicated single-threaded dispatcher (`NoteLab-PdfRender`).
 * - Supports multi-source virtual pages (up to 3 simultaneously open [PdfRenderer] handles in an LRU
 *   so file descriptors never leak).
 * - Renders ONLY the requested clipped tile rect into a caller-supplied pooled [Bitmap] —
 *   NEVER allocates full high-res page bitmaps during viewing or zooming.
 * - Includes an aggressive low-res thumbnail cache (8 MB cap, RGB_565) for Document Overview grids
 *   spanning 150+ pages on 3GB tablets.
 */
class PdfDocumentController(context: Context) {
    private val appContext = context.applicationContext

    private val renderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NoteLab-PdfRender").apply { isDaemon = true }
    }
    val renderDispatcher = renderExecutor.asCoroutineDispatcher()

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

    // Tiny low-res thumbnail cache (8MB max) for Document Overview grids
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
     * (in rotated page-local world coordinates where `(0, 0)` is top-left of original PDF content)
     * into [targetBitmap].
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

        targetBitmap.eraseColor(Color.WHITE)

        try {
            handle.renderer.openPage(pdfPageIndex).use { page ->
                val rawW = page.width.toFloat()
                val rawH = page.height.toFloat()
                val matrix = Matrix()
                applyPageRotationMatrix(matrix, rawW, rawH, rotationDegrees)
                matrix.postTranslate(-srcLeftPt, -srcTopPt)
                matrix.postScale(scaleX, scaleY)

                page.render(
                    targetBitmap,
                    null,
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Renders or retrieves a low-res RGB_565 thumbnail for Document Overview grids.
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

        try {
            handle.renderer.openPage(pdfPageIndex).use { page ->
                val rawW = page.width.toFloat().coerceAtLeast(1f)
                val rawH = page.height.toFloat().coerceAtLeast(1f)
                val effW = if (rot == 90 || rot == 270) rawH else rawW
                val effH = if (rot == 90 || rot == 270) rawW else rawH

                val scale = maxDimensionPx / max(effW, effH)
                val bmpW = (effW * scale).roundToInt().coerceIn(32, maxDimensionPx)
                val bmpH = (effH * scale).roundToInt().coerceIn(32, maxDimensionPx)

                val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.RGB_565)
                bmp.eraseColor(Color.WHITE)

                val matrix = Matrix()
                applyPageRotationMatrix(matrix, rawW, rawH, rot)
                matrix.postScale(bmpW / effW, bmpH / effH)

                page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                thumbnailCache.put(key, bmp)
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Renders a single full PDF page into a caller-owned [targetBitmap] (used ONLY for Image Export).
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
        } catch (_: Exception) {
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
        }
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
        } catch (_: Exception) {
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
        } catch (_: Exception) {
            runCatching { pfd.close() }
            synchronized(missingSources) { missingSources.add(sourceUriOrPath) }
            null
        }
    }

    companion object {
        private const val MAX_OPEN_RENDERERS = 3

        /**
         * Maps raw unrotated PDF coordinates `[0..rawW, 0..rawH]` into clockwise-rotated coordinates
         * anchored at `(0, 0)` with size `(effW, effH)`.
         */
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
