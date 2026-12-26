package com.bodybth.notelab.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-Kotlin safe image downsampling math ensuring high-res camera/gallery photos (e.g., 12MP+)
 * never exceed [DEFAULT_MAX_DIMENSION_PX] (`1600px`) on 3GB RAM tablets like Galaxy Tab A7.
 */
object ImageDownsampler {
    const val DEFAULT_MAX_DIMENSION_PX = 1600

    /**
     * Computes the largest power-of-2 `BitmapFactory.Options.inSampleSize` so that the decoded
     * bitmap is still large enough for crisp scaling down to [maxDimPx] while avoiding OOM spikes.
     */
    fun calculateInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxDimPx: Int = DEFAULT_MAX_DIMENSION_PX,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDimPx <= 0) return 1
        var inSampleSize = 1
        val maxSrc = max(srcWidth, srcHeight)
        while ((maxSrc / (inSampleSize * 2)) >= maxDimPx) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    /**
     * Computes exact final `(width, height)` preserving aspect ratio with max side `<= maxDimPx`.
     */
    fun computeTargetSize(
        srcWidth: Int,
        srcHeight: Int,
        maxDimPx: Int = DEFAULT_MAX_DIMENSION_PX,
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0) return 1 to 1
        val maxSide = max(srcWidth, srcHeight)
        if (maxSide <= maxDimPx) return srcWidth to srcHeight
        val scale = maxDimPx.toFloat() / maxSide.toFloat()
        val w = (srcWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (srcHeight * scale).roundToInt().coerceAtLeast(1)
        return w to h
    }
}

data class ImportedImageAsset(
    val assetId: String,
    val widthPx: Int,
    val heightPx: Int,
    val file: File,
)

/**
 * Manages compressed local image assets under `filesDir/assets/{assetId}.webp`.
 * Raw image bytes are NEVER stored inside `.nl` or `.wal` files.
 */
class ImageAssetStore(
    val assetsDir: File,
) {
    init {
        assetsDir.mkdirs()
    }

    fun resolveAssetFile(assetId: String): File? {
        val safeId = sanitizeAssetId(assetId)
        val webp = File(assetsDir, "$safeId.webp")
        if (webp.exists() && webp.length() > 0L) return webp
        val png = File(assetsDir, "$safeId.png")
        if (png.exists() && png.length() > 0L) return png
        val jpg = File(assetsDir, "$safeId.jpg")
        if (jpg.exists() && jpg.length() > 0L) return jpg
        return null
    }

    /**
     * Imports an external Gallery/Camera [Uri] with two-pass `inJustDecodeBounds` + `inSampleSize`
     * downsampling (`<= 1600px`), honoring EXIF orientation, and encodes as quality-90 WebP.
     */
    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        maxDimPx: Int = ImageDownsampler.DEFAULT_MAX_DIMENSION_PX,
    ): ImportedImageAsset = withContext(Dispatchers.IO) {
        val resolver = context.applicationContext.contentResolver

        // Pass 1: inspect dimensions only (zero pixel allocation)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { ins ->
            BitmapFactory.decodeStream(ins, null, boundsOpts)
        } ?: throw IOException("Unable to read image stream")

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) {
            throw IOException("Unsupported or corrupt image")
        }

        // Read EXIF orientation if present (built-in API 26+ android.media.ExifInterface)
        val exifOrientation = runCatching {
            resolver.openInputStream(uri)?.use { ins ->
                ExifInterface(ins).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        // Pass 2: decode safely with power-of-2 inSampleSize
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = ImageDownsampler.calculateInSampleSize(srcW, srcH, maxDimPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = resolver.openInputStream(uri)?.use { ins ->
            BitmapFactory.decodeStream(ins, null, decodeOpts)
        } ?: throw IOException("Failed to decode image")

        val oriented = applyExifOrientation(sampled, exifOrientation)
        if (oriented !== sampled) sampled.recycle()

        try {
            saveBitmapInternal(oriented, maxDimPx)
        } finally {
            if (!oriented.isRecycled) oriented.recycle()
        }
    }

    /**
     * Saves an in-memory [Bitmap] (e.g., from Slide Crop & Paste) as a compressed WebP asset.
     * Does NOT recycle the caller's [bitmap].
     */
    suspend fun saveBitmapAsAsset(
        bitmap: Bitmap,
        maxDimPx: Int = ImageDownsampler.DEFAULT_MAX_DIMENSION_PX,
    ): ImportedImageAsset = withContext(Dispatchers.IO) {
        saveBitmapInternal(bitmap, maxDimPx)
    }

    private fun saveBitmapInternal(
        source: Bitmap,
        maxDimPx: Int,
    ): ImportedImageAsset {
        assetsDir.mkdirs()
        val (targetW, targetH) = ImageDownsampler.computeTargetSize(source.width, source.height, maxDimPx)
        val finalBitmap = if (targetW != source.width || targetH != source.height) {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source
        }

        val assetId = "img_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val outFile = File(assetsDir, "$assetId.webp")
        val tmpFile = File(assetsDir, "$assetId.webp.tmp")

        try {
            FileOutputStream(tmpFile).use { fos ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                if (!finalBitmap.compress(format, 90, fos)) {
                    throw IOException("Failed to compress image asset")
                }
                fos.flush()
                fos.fd.sync()
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            return ImportedImageAsset(
                assetId = assetId,
                widthPx = finalBitmap.width,
                heightPx = finalBitmap.height,
                file = outFile,
            )
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        } finally {
            if (finalBitmap !== source && !finalBitmap.isRecycled) {
                finalBitmap.recycle()
            }
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun sanitizeAssetId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "")
}
