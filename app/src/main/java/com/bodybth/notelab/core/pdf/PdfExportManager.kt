package com.bodybth.notelab.core.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.net.Uri
import com.bodybth.notelab.core.engine.StrokePaintHelper
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.storage.PageStorageManager
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

enum class ImageExportFormat(val extension: String, val mimeType: String) {
    PNG("png", "image/png"),
    JPG("jpg", "image/jpeg"),
}

data class ExportResult(
    val file: File,
    val mimeType: String,
    val suggestedFileName: String,
)

/**
 * On-demand PDF (vector) and Image export manager.
 *
 * CRITICAL MEMORY DISCIPLINE:
 * - Initializes PDFBox (`PDFBoxResourceLoader.init`) LAZILY only when PDF export is invoked.
 * - Opens every source PDF using `MemoryUsageSetting.setupTempFileOnly()` on `Dispatchers.IO`.
 * - Streams page-by-page and closes all [PDDocument]s immediately in `finally` blocks.
 */
class PdfExportManager(
    context: Context,
    private val pageStorage: PageStorageManager,
    private val pdfController: PdfDocumentController,
    private val imageAssetStore: com.bodybth.notelab.core.storage.ImageAssetStore? = null,
) {
    private val appContext = context.applicationContext
    private val exportsDir = File(appContext.cacheDir, "exports").apply { mkdirs() }

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInitialized() {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(appContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    /**
     * Exports the selected [pages] to a true vector PDF preserving original PDF pages via
     * [LayerUtility.importPageAsForm] and rendering annotations (strokes, shapes, rich text,
     * images, sticky notes) page-by-page to keep RAM flat.
     */
    suspend fun exportPagesToPdf(
        document: Document,
        pages: List<VirtualPage>,
        includeAnnotations: Boolean,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (pages.isEmpty()) throw IllegalArgumentException("No pages selected for export.")
            ensurePdfBoxInitialized()
            exportsDir.mkdirs()

            val safeName = sanitizeFileName(document.title)
            val outFile = File(exportsDir, "${safeName}_${System.currentTimeMillis()}.pdf")

            val outDoc = PDDocument(MemoryUsageSetting.setupTempFileOnly())
            val openedSources = HashMap<String, PDDocument>()
            try {
                val layerUtility = LayerUtility(outDoc)

                pages.forEachIndexed { idx, rawPage ->
                    val snapshot = if (includeAnnotations) {
                        pageStorage.loadPage(rawPage.id)
                    } else {
                        null
                    }
                    val visibleOrdered = if (snapshot != null) {
                        PdfVectorStrokeWriter.collectVisibleOrderedElements(snapshot.layers, snapshot.elements)
                    } else {
                        emptyList()
                    }

                    // For Infinite Canvas pages (width/height == 0), fit a clean vector page around visible elements
                    val page = if (rawPage.isInfinite) {
                        buildFittedInfiniteExportPage(rawPage, visibleOrdered.map { it.first })
                    } else {
                        rawPage
                    }

                    val totalW = PageGeometry.totalWidth(page)
                    val totalH = PageGeometry.totalHeight(page)
                    val outPage = PDPage(PDRectangle(totalW, totalH))
                    outDoc.addPage(outPage)

                    val pdfSource = page.pdfSourcePath ?: document.pdfSourceUri
                    val srcPageIdx = page.pdfSourcePageIndex
                    val importedForm = if (!rawPage.isInfinite && pdfSource != null && srcPageIdx != null) {
                        val srcDoc = openedSources.getOrPut(pdfSource) {
                            openSourcePdDocument(pdfSource)
                        }
                        if (srcPageIdx in 0 until srcDoc.numberOfPages) {
                            layerUtility.importPageAsForm(srcDoc, srcPageIdx)
                        } else {
                            null
                        }
                    } else {
                        null
                    }

                    PDPageContentStream(
                        outDoc,
                        outPage,
                        PDPageContentStream.AppendMode.OVERWRITE,
                        true,
                        true,
                    ).use { cs ->
                        if (importedForm != null) {
                            // Fill clean white background across full expanded margin sheet
                            cs.setNonStrokingColor(1f, 1f, 1f)
                            cs.addRect(0f, 0f, totalW, totalH)
                            cs.fill()

                            cs.saveGraphicsState()
                            val rawW = page.width.coerceAtLeast(1f)
                            val rawH = page.height.coerceAtLeast(1f)
                            val m = buildPdfFormPlacementMatrix(
                                rawW = rawW,
                                rawH = rawH,
                                rotation = page.rotation,
                                marginLeft = page.margins.left,
                                marginBottom = page.margins.bottom,
                            )
                            cs.transform(m)
                            cs.drawForm(importedForm)
                            cs.restoreGraphicsState()
                        } else if (!rawPage.isInfinite) {
                            // Traditional Notebook page or inserted template page: pure vector paper + lines
                            PdfVectorTemplateWriter.fillPaperBackground(cs, page)
                            PdfVectorTemplateWriter.writeTemplate(cs, page)
                        } else {
                            cs.setNonStrokingColor(1f, 1f, 1f)
                            cs.addRect(0f, 0f, totalW, totalH)
                            cs.fill()
                        }

                        if (snapshot != null && visibleOrdered.isNotEmpty()) {
                            PdfVectorStrokeWriter.writeVisibleLayers(
                                contentStream = cs,
                                page = page,
                                layers = snapshot.layers,
                                elements = snapshot.elements,
                                outDoc = outDoc,
                                outPage = outPage,
                                assetsDir = imageAssetStore?.assetsDir,
                            )
                        }
                    }
                    onProgress(idx + 1, pages.size)
                }

                outDoc.save(outFile)
            } finally {
                for (src in openedSources.values) {
                    runCatching { src.close() }
                }
                openedSources.clear()
                runCatching { outDoc.close() }
            }

            ExportResult(
                file = outFile,
                mimeType = "application/pdf",
                suggestedFileName = "$safeName.pdf",
            )
        }
    }

    /**
     * Exports a single [page] (PDF background + expanded margins + visible layers) to a PNG or JPG image.
     */
    suspend fun exportPageToImage(
        document: Document,
        page: VirtualPage,
        format: ImageExportFormat,
        scaleFactor: Float,
        includeAnnotations: Boolean,
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            exportsDir.mkdirs()

            val visibleOrdered = if (includeAnnotations) {
                val snap = pageStorage.loadPage(page.id)
                PdfVectorStrokeWriter.collectVisibleOrderedElements(snap.layers, snap.elements)
            } else {
                emptyList()
            }

            // Compute page dimensions (handle Infinite Canvas cleanly by computing element bounding box)
            val totalW: Float
            val totalH: Float
            val originOffsetX: Float
            val originOffsetY: Float

            if (page.isInfinite) {
                if (visibleOrdered.isEmpty()) {
                    totalW = 1200f
                    totalH = 1600f
                    originOffsetX = 600f
                    originOffsetY = 800f
                } else {
                    var minX = Float.POSITIVE_INFINITY
                    var minY = Float.POSITIVE_INFINITY
                    var maxX = Float.NEGATIVE_INFINITY
                    var maxY = Float.NEGATIVE_INFINITY
                    for ((el, _) in visibleOrdered) {
                        if (el.boundingBox.left < minX) minX = el.boundingBox.left
                        if (el.boundingBox.top < minY) minY = el.boundingBox.top
                        if (el.boundingBox.right > maxX) maxX = el.boundingBox.right
                        if (el.boundingBox.bottom > maxY) maxY = el.boundingBox.bottom
                    }
                    val pad = 64f
                    totalW = (maxX - minX + pad * 2f).coerceIn(400f, 3200f)
                    totalH = (maxY - minY + pad * 2f).coerceIn(400f, 3200f)
                    originOffsetX = -minX + pad
                    originOffsetY = -minY + pad
                }
            } else {
                totalW = PageGeometry.totalWidth(page)
                totalH = PageGeometry.totalHeight(page)
                originOffsetX = page.margins.left
                originOffsetY = page.margins.top
            }

            // Cap max dimension strictly so 3GB tablets never OOM on 2x huge pages
            val requestedScale = scaleFactor.coerceIn(1f, 2f) * 1.5f
            val maxAllowedDim = 2400f
            val effectiveScale = minOf(
                requestedScale,
                maxAllowedDim / max(totalW, totalH).coerceAtLeast(1f),
            )
            val bmpW = (totalW * effectiveScale).roundToInt().coerceIn(64, 2400)
            val bmpH = (totalH * effectiveScale).roundToInt().coerceIn(64, 2400)

            val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            try {
                val pdfSource = page.pdfSourcePath ?: document.pdfSourceUri
                val pdfPageIdx = page.pdfSourcePageIndex
                val isPdfBacked = !page.isInfinite && pdfSource != null && pdfPageIdx != null

                bitmap.eraseColor(if (!page.isInfinite && !isPdfBacked) page.paperTint.backgroundArgb else Color.WHITE)

                if (isPdfBacked) {
                    val cw = PageGeometry.effectiveContentWidth(page)
                    val ch = PageGeometry.effectiveContentHeight(page)
                    pdfController.renderFullPageForExport(
                        sourceUriOrPath = pdfSource!!,
                        pdfPageIndex = pdfPageIdx!!,
                        rotationDegrees = page.rotation,
                        targetBitmap = bitmap,
                        destLeftPx = originOffsetX * effectiveScale,
                        destTopPx = originOffsetY * effectiveScale,
                        destWidthPx = cw * effectiveScale,
                        destHeightPx = ch * effectiveScale,
                    )
                } else if (!page.isInfinite) {
                    val canvas = Canvas(bitmap)
                    val templateRenderer = com.bodybth.notelab.core.engine.TemplateRenderer()
                    canvas.save()
                    canvas.scale(effectiveScale, effectiveScale)
                    canvas.translate(originOffsetX, originOffsetY)
                    templateRenderer.drawTemplateLinesWorld(
                        canvas = canvas,
                        contentWidth = PageGeometry.effectiveContentWidth(page),
                        contentHeight = PageGeometry.effectiveContentHeight(page),
                        templateType = page.templateType,
                        paperTint = page.paperTint,
                        spacing = page.templateSpacing,
                        zoom = effectiveScale,
                    )
                    canvas.restore()
                }

                if (visibleOrdered.isNotEmpty()) {
                    val canvas = Canvas(bitmap)
                    val tempImgCache = imageAssetStore?.let { store ->
                        com.bodybth.notelab.core.engine.ImageBitmapCache(
                            memoryGovernor = com.bodybth.notelab.core.engine.MemoryGovernor(appContext),
                            assetStore = store,
                        )
                    }
                    try {
                        val paintHelper = StrokePaintHelper(imageBitmapCache = tempImgCache)
                        val path = Path()
                        val darkInk = !page.isInfinite && !isPdfBacked && page.paperTint.isDark
                        canvas.save()
                        canvas.scale(effectiveScale, effectiveScale)
                        canvas.translate(originOffsetX, originOffsetY)
                        for ((el, layerAlpha) in visibleOrdered) {
                            paintHelper.drawElement(canvas, el, path, darkPdfMode = darkInk, layerOpacity = layerAlpha)
                        }
                        canvas.restore()
                    } finally {
                        tempImgCache?.release()
                    }
                }

                val safeName = sanitizeFileName(document.title)
                val outFile = File(
                    exportsDir,
                    "${safeName}_p${page.orderIndex + 1}_${System.currentTimeMillis()}.${format.extension}",
                )
                val compressFormat = when (format) {
                    ImageExportFormat.PNG -> Bitmap.CompressFormat.PNG
                    ImageExportFormat.JPG -> Bitmap.CompressFormat.JPEG
                }
                FileOutputStream(outFile, false).use { fos ->
                    bitmap.compress(compressFormat, 92, fos)
                    fos.flush()
                }
                ExportResult(
                    file = outFile,
                    mimeType = format.mimeType,
                    suggestedFileName = "${safeName}_page${page.orderIndex + 1}.${format.extension}",
                )
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    suspend fun copyExportToDestinationUri(sourceFile: File, destUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val out = appContext.contentResolver.openOutputStream(destUri)
                    ?: throw IOException("Unable to open destination URI for writing.")
                out.use { os ->
                    FileInputStream(sourceFile).use { ins ->
                        ins.copyTo(os, bufferSize = 16 * 1024)
                    }
                    os.flush()
                }
            }
        }

    private fun openSourcePdDocument(sourceUriOrPath: String): PDDocument {
        val memSetting = MemoryUsageSetting.setupTempFileOnly()
        return if (sourceUriOrPath.startsWith("content://") || sourceUriOrPath.startsWith("file://")) {
            val ins = appContext.contentResolver.openInputStream(Uri.parse(sourceUriOrPath))
                ?: throw IOException("Source PDF is not accessible. Please relink the PDF first.")
            ins.use { PDDocument.load(it, memSetting) }
        } else {
            val file = File(sourceUriOrPath)
            if (!file.exists()) {
                throw IOException("Source PDF file not found.")
            }
            PDDocument.load(file, memSetting)
        }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.trim()
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .replace(Regex("\\s+"), "_")
            .take(48)
            .ifBlank { "NoteLab_Export" }

    companion object {
        private fun buildFittedInfiniteExportPage(
            rawPage: VirtualPage,
            elements: List<com.bodybth.notelab.core.model.Element>,
        ): VirtualPage {
            if (elements.isEmpty()) {
                return rawPage.copy(width = 595f, height = 842f, isInfinite = false)
            }
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (el in elements) {
                if (el.boundingBox.left < minX) minX = el.boundingBox.left
                if (el.boundingBox.top < minY) minY = el.boundingBox.top
                if (el.boundingBox.right > maxX) maxX = el.boundingBox.right
                if (el.boundingBox.bottom > maxY) maxY = el.boundingBox.bottom
            }
            val pad = 48f
            val contentW = (maxX - minX).coerceAtLeast(100f)
            val contentH = (maxY - minY).coerceAtLeast(100f)
            // Use margins to shift world origin so minX -> pad and minY -> pad cleanly
            return rawPage.copy(
                width = contentW + pad * 2f,
                height = contentH + pad * 2f,
                isInfinite = false,
                margins = com.bodybth.notelab.core.model.PageMargins(
                    left = -minX + pad,
                    top = -minY + pad,
                    right = 0f,
                    bottom = 0f,
                ),
            )
        }

        internal fun buildPdfFormPlacementMatrix(
            rawW: Float,
            rawH: Float,
            rotation: Int,
            marginLeft: Float,
            marginBottom: Float,
        ): Matrix = when (PageGeometry.normalizeRotation(rotation)) {
            90 -> Matrix(0f, -1f, 1f, 0f, marginLeft, marginBottom + rawW)
            180 -> Matrix(-1f, 0f, 0f, -1f, marginLeft + rawW, marginBottom + rawH)
            270 -> Matrix(0f, 1f, -1f, 0f, marginLeft + rawH, marginBottom)
            else -> Matrix.getTranslateInstance(marginLeft, marginBottom)
        }
    }
}
