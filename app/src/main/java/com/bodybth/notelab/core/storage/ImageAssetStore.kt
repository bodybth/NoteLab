package com.bodybth.notelab.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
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

    /**
     * Copies a one-shot, non-resettable [InputStream] into [destFile] in a single streaming pass
     * using a fixed 32KB buffer so Android content providers (Samsung Gallery, Photo Picker, SAF)
     * are NEVER opened more than once.
     */
    fun copyStreamSinglePass(
        inputStream: InputStream,
        destFile: File,
        bufferSize: Int = STREAM_BUFFER_BYTES,
    ): Long {
        destFile.parentFile?.mkdirs()
        val buf = ByteArray(bufferSize.coerceAtLeast(4096))
        var totalBytes = 0L
        FileOutputStream(destFile).use { fos ->
            while (true) {
                val read = inputStream.read(buf)
                if (read <= 0) break
                fos.write(buf, 0, read)
                totalBytes += read
            }
            fos.flush()
        }
        if (totalBytes <= 0L) {
            destFile.delete()
            throw IOException("Selected image file is empty.")
        }
        return totalBytes
    }

    const val STREAM_BUFFER_BYTES = 32 * 1024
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
     * Imports an external Gallery/Camera [Uri] by opening it **strictly ONCE**, streaming into a
     * local temp file under `cacheDir`, reading EXIF + bounds + downsampled decode strictly from
     * that local file (with API 28+ [ImageDecoder] fallback for HEIC/HEIF), and always deleting
     * the temporary file in `finally`.
     */
    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        maxDimPx: Int = ImageDownsampler.DEFAULT_MAX_DIMENSION_PX,
    ): ImportedImageAsset = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val cacheImportDir = File(appContext.cacheDir, "image_import").apply { mkdirs() }
        val tempFile = File(cacheImportDir, "import_${UUID.randomUUID()}.tmp")

        try {
            streamUriOnceToFile(appContext, uri, tempFile)
            importFromLocalFile(tempFile, maxDimPx)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    /**
     * Single-pass import from an already-opened non-resettable [InputStream] into a temp file.
     */
    suspend fun importFromInputStream(
        inputStream: InputStream,
        tempDir: File,
        maxDimPx: Int = ImageDownsampler.DEFAULT_MAX_DIMENSION_PX,
    ): ImportedImageAsset = withContext(Dispatchers.IO) {
        tempDir.mkdirs()
        val tempFile = File(tempDir, "import_${UUID.randomUUID()}.tmp")
        try {
            inputStream.use { ins ->
                ImageDownsampler.copyStreamSinglePass(ins, tempFile)
            }
            importFromLocalFile(tempFile, maxDimPx)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun streamUriOnceToFile(context: Context, uri: Uri, destFile: File) {
        // Fast path for direct file:// URIs (e.g., internal camera capture file)
        if (uri.scheme == "file" && !uri.path.isNullOrEmpty()) {
            val src = File(uri.path!!)
            if (!src.exists() || src.length() <= 0L) {
                throw IOException("Captured photo file not found.")
            }
            FileInputStream(src).use { ins ->
                ImageDownsampler.copyStreamSinglePass(ins, destFile)
            }
            return
        }

        val resolver = context.contentResolver
        var firstError: Throwable? = null

        // Attempt 1: standard ContentResolver.openInputStream (opened strictly ONCE)
        val openedStream = runCatching { resolver.openInputStream(uri) }
            .onFailure { firstError = it }
            .getOrNull()
        if (openedStream != null) {
            openedStream.use { ins ->
                ImageDownsampler.copyStreamSinglePass(ins, destFile)
            }
            return
        }

        // Attempt 2: fallback to ContentResolver.openFileDescriptor(uri, "r") for SAF/Gallery providers
        val pfd = runCatching { resolver.openFileDescriptor(uri, "r") }
            .onFailure { if (firstError == null) firstError = it }
            .getOrNull()
        if (pfd != null) {
            pfd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { ins ->
                    ImageDownsampler.copyStreamSinglePass(ins, destFile)
                }
            }
            return
        }

        val detail = firstError?.localizedMessage?.takeIf { it.isNotBlank() }
        throw IOException(
            if (detail != null) "Unable to read selected image ($detail)."
            else "Unable to read selected image. Please try another file or save it locally first.",
        )
    }

    private fun importFromLocalFile(
        localFile: File,
        maxDimPx: Int,
    ): ImportedImageAsset {
        // Pass 1: inspect dimensions on local file (zero pixel allocation)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(localFile.absolutePath, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight

        val decodedBitmap: Bitmap = if (srcW > 0 && srcH > 0) {
            // Read EXIF orientation safely from local file
            val exifOrientation = runCatching {
                ExifInterface(localFile.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            // Pass 2: decode downsampled on local file
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = ImageDownsampler.calculateInSampleSize(srcW, srcH, maxDimPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val sampled = BitmapFactory.decodeFile(localFile.absolutePath, decodeOpts)
                ?: decodeWithImageDecoderFallback(localFile, maxDimPx)
                ?: throw IOException("Unsupported or corrupt image format.")

            val oriented = applyExifOrientation(sampled, exifOrientation)
            if (oriented !== sampled && !sampled.isRecycled) sampled.recycle()
            oriented
        } else {
            // BitmapFactory could not parse header (e.g., HEIC/HEIF or exotic container): use API 28+ ImageDecoder
            decodeWithImageDecoderFallback(localFile, maxDimPx)
                ?: throw IOException("Unsupported or corrupt image format.")
        }

        try {
            return saveBitmapInternal(decodedBitmap, maxDimPx)
        } finally {
            if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
        }
    }

    private fun decodeWithImageDecoderFallback(localFile: File, maxDimPx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val source = ImageDecoder.createSource(localFile)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val size = info.size
                val (tw, th) = ImageDownsampler.computeTargetSize(size.width, size.height, maxDimPx)
                decoder.setTargetSize(tw, th)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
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
