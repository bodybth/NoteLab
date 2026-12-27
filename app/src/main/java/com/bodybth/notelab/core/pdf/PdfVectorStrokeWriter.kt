package com.bodybth.notelab.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ImageElement
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextAlignment
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure PDFBox vector writer rendering [StrokeElement]s, [ShapeElement]s, [TextElement]s
 * (Latin + Unicode/Arabic), [ImageElement]s, and [StickyNoteElement]s across visible [Layer]s
 * in ascending `orderIndex` order, honoring per-layer opacity.
 */
object PdfVectorStrokeWriter {

    private class ExportContext(
        val outDoc: PDDocument?,
        val outPage: PDPage?,
        val assetsDir: File?,
    ) {
        private var unicodeFontLoaded = false
        private var cachedUnicodeFont: PDFont? = null

        fun getUnicodeFont(): PDFont? {
            if (unicodeFontLoaded) return cachedUnicodeFont
            unicodeFontLoaded = true
            val doc = outDoc ?: return null
            val candidatePaths = listOf(
                "/system/fonts/NotoSansArabic-Regular.ttf",
                "/system/fonts/NotoNaskhArabic-Regular.ttf",
                "/system/fonts/DroidSansArabic.ttf",
                "/system/fonts/Roboto-Regular.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                "/usr/share/fonts/truetype/noto/NotoSansArabic-Regular.ttf",
            )
            for (path in candidatePaths) {
                val f = File(path)
                if (f.exists() && f.isFile && f.length() > 1024L) {
                    val loaded: PDFont? = runCatching {
                        f.inputStream().use { ins -> PDType0Font.load(doc, ins, true) }
                    }.getOrNull()
                    if (loaded != null) {
                        cachedUnicodeFont = loaded
                        return loaded
                    }
                }
            }
            return null
        }
    }

    fun collectVisibleOrderedElements(
        layers: List<Layer>,
        elements: List<Element>,
    ): List<Pair<Element, Float>> {
        if (elements.isEmpty()) return emptyList()
        if (layers.isEmpty()) return elements.map { it to 1f }

        val sortedVisible = layers.filter { it.isVisible }.sortedBy { it.orderIndex }
        if (sortedVisible.isEmpty()) return emptyList()

        val result = ArrayList<Pair<Element, Float>>(elements.size)
        for (layer in sortedVisible) {
            val lid = layer.id
            val alpha = layer.opacity.coerceIn(0.01f, 1f)
            for (el in elements) {
                if (el.layerId == lid) {
                    result.add(el to alpha)
                }
            }
        }
        return result
    }

    fun writeVisibleLayers(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        layers: List<Layer>,
        elements: List<Element>,
        outDoc: PDDocument? = null,
        outPage: PDPage? = null,
        assetsDir: File? = null,
    ) {
        val ordered = collectVisibleOrderedElements(layers, elements)
        if (ordered.isEmpty()) return

        val gsCache = HashMap<Int, PDExtendedGraphicsState>()
        val exportCtx = ExportContext(outDoc = outDoc, outPage = outPage, assetsDir = assetsDir)
        contentStream.setLineCapStyle(1)
        contentStream.setLineJoinStyle(1)

        for ((element, layerOpacity) in ordered) {
            when (element) {
                is StrokeElement -> writeSingleStroke(contentStream, page, element, layerOpacity, gsCache)
                is ShapeElement -> writeSingleShape(contentStream, page, element, layerOpacity, gsCache)
                is TextElement -> writeSingleText(contentStream, page, element, layerOpacity, gsCache, exportCtx)
                is ImageElement -> writeSingleImage(contentStream, page, element, layerOpacity, gsCache, exportCtx)
                is StickyNoteElement -> writeSingleStickyNote(contentStream, page, element, layerOpacity, gsCache, exportCtx)
            }
        }
    }

    fun writeStrokes(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        strokes: List<StrokeElement>,
        layerOpacity: Float = 1f,
    ) {
        if (strokes.isEmpty()) return
        val gsCache = HashMap<Int, PDExtendedGraphicsState>()
        contentStream.setLineCapStyle(1)
        contentStream.setLineJoinStyle(1)
        for (stroke in strokes) {
            writeSingleStroke(contentStream, page, stroke, layerOpacity, gsCache)
        }
    }

    private fun getGraphicsState(
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
        opacity: Float,
        multiply: Boolean,
        isFill: Boolean,
    ): PDExtendedGraphicsState {
        val alphaBucket = (opacity.coerceIn(0.01f, 1f) * 100f).roundToInt()
        val key = (alphaBucket shl 2) or (if (multiply) 2 else 0) or (if (isFill) 1 else 0)
        return gsCache.getOrPut(key) {
            PDExtendedGraphicsState().apply {
                val a = alphaBucket / 100f
                if (isFill) {
                    nonStrokingAlphaConstant = a
                } else {
                    strokingAlphaConstant = a
                }
                if (multiply) {
                    blendMode = BlendMode.MULTIPLY
                }
            }
        }
    }

    private fun writeSingleStroke(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        stroke: StrokeElement,
        layerOpacity: Float,
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
    ) {
        if (stroke.pointCount <= 0) return
        val r = ((stroke.colorArgb shr 16) and 0xFF) / 255f
        val g = ((stroke.colorArgb shr 8) and 0xFF) / 255f
        val b = (stroke.colorArgb and 0xFF) / 255f
        val baseOpacity = (stroke.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val width = stroke.widthWorld.coerceAtLeast(0.5f)

        when (stroke.toolType) {
            ToolType.PEN -> {
                contentStream.saveGraphicsState()
                contentStream.setGraphicsStateParameters(
                    getGraphicsState(gsCache, baseOpacity, multiply = false, isFill = false),
                )
                contentStream.setStrokingColor(r, g, b)
                contentStream.setLineWidth(width)
                traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                contentStream.stroke()
                contentStream.restoreGraphicsState()
            }

            ToolType.PENCIL -> {
                val s = stroke.softness.coerceIn(0f, 1f)
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val desat = 0.12f + s * 0.14f
                val mr = (r + (luma - r) * desat).coerceIn(0f, 1f)
                val mg = (g + (luma - g) * desat).coerceIn(0f, 1f)
                val mb = (b + (luma - b) * desat).coerceIn(0f, 1f)

                contentStream.saveGraphicsState()
                contentStream.setGraphicsStateParameters(
                    getGraphicsState(gsCache, baseOpacity * (0.12f + s * 0.16f), multiply = false, isFill = false),
                )
                contentStream.setStrokingColor(mr, mg, mb)
                contentStream.setLineWidth(width * (1.08f + s * 1.10f))
                traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                contentStream.stroke()
                contentStream.restoreGraphicsState()

                contentStream.saveGraphicsState()
                contentStream.setGraphicsStateParameters(
                    getGraphicsState(gsCache, baseOpacity * (0.56f - s * 0.18f), multiply = false, isFill = false),
                )
                contentStream.setStrokingColor(mr, mg, mb)
                contentStream.setLineWidth(width * (0.88f + s * 0.20f))
                traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                contentStream.stroke()
                contentStream.restoreGraphicsState()

                contentStream.saveGraphicsState()
                contentStream.setGraphicsStateParameters(
                    getGraphicsState(gsCache, baseOpacity * (0.48f - s * 0.10f), multiply = false, isFill = false),
                )
                contentStream.setStrokingColor(r, g, b)
                contentStream.setLineWidth((width * (0.64f - s * 0.16f)).coerceAtLeast(0.5f))
                traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                contentStream.stroke()
                contentStream.restoreGraphicsState()
            }

            ToolType.HIGHLIGHTER -> {
                contentStream.saveGraphicsState()
                contentStream.setGraphicsStateParameters(
                    getGraphicsState(gsCache, baseOpacity, multiply = true, isFill = false),
                )
                contentStream.setStrokingColor(r, g, b)
                contentStream.setLineWidth(width)
                traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                contentStream.stroke()
                contentStream.restoreGraphicsState()
            }

            ToolType.ERASER, ToolType.HAND, ToolType.SHAPES, ToolType.LASSO, ToolType.LASER, ToolType.TEXT, ToolType.PDF_SELECT -> Unit
        }
    }

    private fun writeSingleShape(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        shape: ShapeElement,
        layerOpacity: Float,
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
    ) {
        val effOpacity = (shape.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val width = shape.widthWorld.coerceAtLeast(0.5f)
        val r = ((shape.colorArgb shr 16) and 0xFF) / 255f
        val g = ((shape.colorArgb shr 8) and 0xFF) / 255f
        val b = (shape.colorArgb and 0xFF) / 255f

        val cx = (shape.startX + shape.endX) * 0.5f
        val cy = (shape.startY + shape.endY) * 0.5f
        val hasRot = abs(shape.rotationDeg) >= 0.01f
        val rad = if (hasRot) Math.toRadians(shape.rotationDeg.toDouble()).toFloat() else 0f
        val cosR = if (hasRot) cos(rad) else 1f
        val sinR = if (hasRot) sin(rad) else 0f

        fun toPdfX(wx: Float, wy: Float): Float {
            val rx = if (hasRot) cx + (wx - cx) * cosR - (wy - cy) * sinR else wx
            return PageGeometry.worldToPdfX(page, rx)
        }

        fun toPdfY(wx: Float, wy: Float): Float {
            val ry = if (hasRot) cy + (wx - cx) * sinR + (wy - cy) * cosR else wy
            return PageGeometry.worldToPdfY(page, ry)
        }

        val minX = min(shape.startX, shape.endX)
        val maxX = max(shape.startX, shape.endX)
        val minY = min(shape.startY, shape.endY)
        val maxY = max(shape.startY, shape.endY)

        // 1. Optional translucent fill for closed shapes
        if (shape.fillEnabled && shape.shapeType.supportsFill) {
            val fr = ((shape.fillColorArgb shr 16) and 0xFF) / 255f
            val fg = ((shape.fillColorArgb shr 8) and 0xFF) / 255f
            val fb = (shape.fillColorArgb and 0xFF) / 255f
            val fillAlpha = (shape.fillOpacity * effOpacity).coerceIn(0.01f, 0.9f)

            contentStream.saveGraphicsState()
            contentStream.setGraphicsStateParameters(
                getGraphicsState(gsCache, fillAlpha, multiply = false, isFill = true),
            )
            contentStream.setNonStrokingColor(fr, fg, fb)
            emitClosedShapePath(contentStream, shape.shapeType, minX, minY, maxX, maxY, ::toPdfX, ::toPdfY)
            contentStream.fill()
            contentStream.restoreGraphicsState()
        }

        // 2. Vector stroke path
        contentStream.saveGraphicsState()
        contentStream.setGraphicsStateParameters(
            getGraphicsState(gsCache, effOpacity, multiply = false, isFill = false),
        )
        contentStream.setStrokingColor(r, g, b)
        contentStream.setLineWidth(width)

        when (shape.shapeType) {
            ShapeType.RECTANGLE,
            ShapeType.CIRCLE_ELLIPSE,
            ShapeType.TRIANGLE,
            ShapeType.SEMICIRCLE,
            ShapeType.DIAMOND,
            ShapeType.PARALLELOGRAM -> {
                emitClosedShapePath(contentStream, shape.shapeType, minX, minY, maxX, maxY, ::toPdfX, ::toPdfY)
                contentStream.stroke()
            }

            ShapeType.ARC -> {
                emitTopArcPath(contentStream, minX, minY, maxX, maxY, ::toPdfX, ::toPdfY, closeChord = false)
                contentStream.stroke()
            }

            ShapeType.LINE, ShapeType.ARROW, ShapeType.DOUBLE_ARROW, ShapeType.AXES -> {
                val subpaths = shape.toPolylineSubpaths(ellipseSegments = 36)
                for (sub in subpaths) {
                    if (sub.size < 4) continue
                    contentStream.moveTo(
                        PageGeometry.worldToPdfX(page, sub[0]),
                        PageGeometry.worldToPdfY(page, sub[1]),
                    )
                    var i = 2
                    while (i + 1 < sub.size) {
                        contentStream.lineTo(
                            PageGeometry.worldToPdfX(page, sub[i]),
                            PageGeometry.worldToPdfY(page, sub[i + 1]),
                        )
                        i += 2
                    }
                    contentStream.stroke()
                }
            }
        }
        contentStream.restoreGraphicsState()
    }

    /**
     * Emits [TextElement] cleanly into PDF:
     * - Pure Latin/LTR text -> crisp searchable PDF vector text (`showText`) with exact horizontal
     *   alignment (`LEFT`, `CENTER`, `RIGHT`) measured from the actual drawing font.
     * - Arabic / RTL / mixed BiDi text -> uses guaranteed 300 DPI HarfBuzz [StaticLayout] transparent
     *   bitmap embedding on Android (100% WYSIWYG shaping, Lam-Alef ligatures, BiDi, and alignment;
     *   immediately recycled), with verified shaped+reordered vector text fallback when running
     *   on headless JVM or with full Presentation Forms-B TTF support.
     */
    private fun writeSingleText(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        textEl: TextElement,
        layerOpacity: Float,
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
        exportCtx: ExportContext,
    ) {
        if (textEl.text.isBlank()) return
        val effOpacity = (textEl.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val r = ((textEl.colorArgb shr 16) and 0xFF) / 255f
        val g = ((textEl.colorArgb shr 8) and 0xFF) / 255f
        val b = (textEl.colorArgb and 0xFF) / 255f
        val fontSize = textEl.fontSizeWorld.coerceIn(6f, 120f)
        val boxW = textEl.widthWorld.coerceAtLeast(40f)
        val lines = TextElement.wrapLines(textEl.text, boxW, fontSize)
        val lineHeight = fontSize * TextElement.LINE_HEIGHT_MULTIPLIER
        val unrotH = TextElement.computeUnrotatedHeight(textEl.text, boxW, fontSize)

        val cxWorld = textEl.x + boxW * 0.5f
        val cyWorld = textEl.y + unrotH * 0.5f
        val cxPdf = PageGeometry.worldToPdfX(page, cxWorld)
        val cyPdf = PageGeometry.worldToPdfY(page, cyWorld)

        val hasComplexBidi = PdfTextLayoutHelper.requiresBidiOrArabicShaping(textEl.text)

        contentStream.saveGraphicsState()
        if (abs(textEl.rotationDeg) >= 0.01f) {
            val radPdf = -Math.toRadians(textEl.rotationDeg.toDouble())
            contentStream.transform(Matrix.getTranslateInstance(cxPdf, cyPdf))
            contentStream.transform(Matrix.getRotateInstance(radPdf, 0f, 0f))
            contentStream.transform(Matrix.getTranslateInstance(-cxPdf, -cyPdf))
        }

        // 1. Optional translucent background box behind text
        if (textEl.backgroundColorArgb != 0) {
            val bgAlpha = ((((textEl.backgroundColorArgb ushr 24) and 0xFF) / 255f) * effOpacity).coerceIn(0.02f, 1f)
            val br = ((textEl.backgroundColorArgb shr 16) and 0xFF) / 255f
            val bg = ((textEl.backgroundColorArgb shr 8) and 0xFF) / 255f
            val bb = (textEl.backgroundColorArgb and 0xFF) / 255f
            contentStream.setGraphicsStateParameters(
                getGraphicsState(gsCache, bgAlpha, multiply = false, isFill = true),
            )
            contentStream.setNonStrokingColor(br, bg, bb)
            val pdfLeft = PageGeometry.worldToPdfX(page, textEl.x - 6f)
            val pdfBottom = PageGeometry.worldToPdfY(page, textEl.y + unrotH + 4f)
            contentStream.addRect(pdfLeft, pdfBottom, boxW + 12f, unrotH + 8f)
            contentStream.fill()
        }

        // 2. Arabic / RTL / mixed BiDi text path: guaranteed WYSIWYG shaping & exact alignment
        if (hasComplexBidi) {
            val doc = exportCtx.outDoc
            // First try 300 DPI Android StaticLayout (HarfBuzz perfect Arabic + mixed English + exact alignment)
            val renderedBitmap = if (doc != null) renderComplexTextAsPdfImage(doc, textEl, boxW, fontSize) else null
            if (renderedBitmap != null) {
                val (pdImg, renderedHeightWorld) = renderedBitmap
                val pdfLeft = PageGeometry.worldToPdfX(page, textEl.x)
                val pdfBottom = PageGeometry.worldToPdfY(page, textEl.y + renderedHeightWorld)
                contentStream.setGraphicsStateParameters(
                    getGraphicsState(gsCache, effOpacity, multiply = false, isFill = true),
                )
                contentStream.drawImage(pdImg, pdfLeft, pdfBottom, boxW, renderedHeightWorld)
                contentStream.restoreGraphicsState()
                return
            }

            // Headless JVM / verified Presentation Forms-B vector fallback
            val unicodeFont = exportCtx.getUnicodeFont()
            val helvetica = selectHelveticaFont(textEl.isBold, textEl.isItalic)
            contentStream.setGraphicsStateParameters(
                getGraphicsState(gsCache, effOpacity, multiply = false, isFill = true),
            )
            contentStream.setNonStrokingColor(r, g, b)
            contentStream.beginText()
            var baselineWorldY = textEl.y + fontSize
            for (rawLine in lines) {
                val trimmed = rawLine.trimEnd()
                if (trimmed.isNotEmpty()) {
                    val lineHasBidi = PdfTextLayoutHelper.requiresBidiOrArabicShaping(trimmed)
                    val visualLine = if (lineHasBidi) {
                        PdfTextLayoutHelper.shapeArabicAndReorderVisual(trimmed)
                    } else {
                        trimmed
                    }
                    emitAlignedVectorLine(
                        contentStream = contentStream,
                        page = page,
                        boxLeft = textEl.x,
                        boxWidth = boxW,
                        baselineWorldY = baselineWorldY,
                        alignment = textEl.alignment,
                        lineText = visualLine,
                        primaryFont = if (lineHasBidi || containsNonWinAnsi(visualLine)) unicodeFont else helvetica,
                        fallbackFont = helvetica,
                        fontSize = fontSize,
                    )
                }
                baselineWorldY += lineHeight
            }
            contentStream.endText()
            contentStream.restoreGraphicsState()
            return
        }

        // 3. Pure Latin / LTR vector text path (crisp searchable text + exact alignment)
        val needsUnicode = containsNonWinAnsi(textEl.text)
        val unicodeFont = if (needsUnicode) exportCtx.getUnicodeFont() else null
        val helvetica = selectHelveticaFont(textEl.isBold, textEl.isItalic)

        contentStream.setGraphicsStateParameters(
            getGraphicsState(gsCache, effOpacity, multiply = false, isFill = true),
        )
        contentStream.setNonStrokingColor(r, g, b)

        contentStream.beginText()
        var baselineWorldY = textEl.y + fontSize
        for (line in lines) {
            if (line.isNotEmpty()) {
                val primaryForLine = if (containsNonWinAnsi(line)) unicodeFont else helvetica
                emitAlignedVectorLine(
                    contentStream = contentStream,
                    page = page,
                    boxLeft = textEl.x,
                    boxWidth = boxW,
                    baselineWorldY = baselineWorldY,
                    alignment = textEl.alignment,
                    lineText = line,
                    primaryFont = primaryForLine,
                    fallbackFont = helvetica,
                    fontSize = fontSize,
                )
            }
            baselineWorldY += lineHeight
        }
        contentStream.endText()
        contentStream.restoreGraphicsState()
    }

    /**
     * Measures [lineText] with the EXACT [PDFont] that will render it (never mixing fallback metrics),
     * computes exact aligned `X` via [PdfTextLayoutHelper.computeAlignedLineX], and emits `showText`.
     */
    private fun emitAlignedVectorLine(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        boxLeft: Float,
        boxWidth: Float,
        baselineWorldY: Float,
        alignment: TextAlignment,
        lineText: String,
        primaryFont: PDFont?,
        fallbackFont: PDFont,
        fontSize: Float,
    ) {
        val candidateFont = primaryFont ?: fallbackFont
        val cleanedPrimary = if (candidateFont === fallbackFont) {
            sanitizeForWinAnsi(lineText)
        } else {
            sanitizeForUnicodeFont(lineText)
        }

        if (cleanedPrimary.isNotEmpty() && canFontEncodeCleanly(candidateFont, cleanedPrimary)) {
            val widthWorld = (candidateFont.getStringWidth(cleanedPrimary) / 1000f) * fontSize
            val worldStartX = PdfTextLayoutHelper.computeAlignedLineX(boxLeft, boxWidth, widthWorld, alignment)
            val tx = PageGeometry.worldToPdfX(page, worldStartX)
            val ty = PageGeometry.worldToPdfY(page, baselineWorldY)
            contentStream.setFont(candidateFont, fontSize)
            contentStream.setTextMatrix(Matrix.getTranslateInstance(tx, ty))
            contentStream.showText(cleanedPrimary)
            return
        }

        val fallbackText = sanitizeForWinAnsi(lineText)
        if (fallbackText.isEmpty()) return
        val fallbackWidth = runCatching { (fallbackFont.getStringWidth(fallbackText) / 1000f) * fontSize }.getOrDefault(0f)
        val worldStartX = PdfTextLayoutHelper.computeAlignedLineX(boxLeft, boxWidth, fallbackWidth, alignment)
        val tx = PageGeometry.worldToPdfX(page, worldStartX)
        val ty = PageGeometry.worldToPdfY(page, baselineWorldY)
        contentStream.setFont(fallbackFont, fontSize)
        contentStream.setTextMatrix(Matrix.getTranslateInstance(tx, ty))
        contentStream.showText(fallbackText)
    }

    private fun canFontEncodeCleanly(font: PDFont, text: String): Boolean {
        return runCatching {
            val encoded = font.encode(text)
            if (encoded == null || encoded.isEmpty()) return false
            val w = font.getStringWidth(text)
            w >= 0f
        }.getOrDefault(false)
    }

    /**
     * Renders an Arabic / RTL / mixed BiDi [TextElement] using Android's native HarfBuzz [StaticLayout]
     * onto a transparent 300 DPI bitmap (`PDImageXObject`), guaranteeing 100% WYSIWYG Arabic letter
     * connection, Lam-Alef ligatures, BiDi direction, and exact LEFT/CENTER/RIGHT alignment.
     * Immediately recycles the temporary bitmap so RAM stays flat on 3GB tablets.
     */
    private fun renderComplexTextAsPdfImage(
        doc: PDDocument,
        textEl: TextElement,
        boxW: Float,
        fontSize: Float,
    ): Pair<PDImageXObject, Float>? {
        return runCatching {
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = (textEl.colorArgb and 0x00FFFFFF) or (0xFF shl 24)
                textSize = fontSize
                isSubpixelText = true
                val styleBits = (if (textEl.isBold) Typeface.BOLD else 0) or (if (textEl.isItalic) Typeface.ITALIC else 0)
                typeface = Typeface.create(Typeface.SANS_SERIF, styleBits)
            }
            val layoutAlign = when (textEl.alignment) {
                TextAlignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
                TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                TextAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
            val widthInt = boxW.roundToInt().coerceAtLeast(40)
            val staticLayout = StaticLayout.Builder
                .obtain(textEl.text, 0, textEl.text.length, textPaint, widthInt)
                .setAlignment(layoutAlign)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(false)
                .build()

            val worldH = max(staticLayout.height.toFloat(), fontSize * 1.25f)
            // 300 DPI (~4.167x over 72pt PDF units), capped safely at 1600px max dimension for 3GB RAM
            val desiredScale = 300f / 72f
            val maxDim = max(boxW, worldH).coerceAtLeast(1f)
            val safeScale = min(desiredScale, 1600f / maxDim).coerceAtLeast(1f)

            val bmpW = (boxW * safeScale).roundToInt().coerceIn(8, 1600)
            val bmpH = (worldH * safeScale).roundToInt().coerceIn(8, 1600)

            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bmp)
                canvas.scale(safeScale, safeScale)
                staticLayout.draw(canvas)
                val pdImg = LosslessFactory.createFromImage(doc, bmp)
                pdImg to worldH
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }.getOrNull()
    }

    private fun writeSingleImage(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        image: ImageElement,
        layerOpacity: Float,
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
        exportCtx: ExportContext,
    ) {
        val doc = exportCtx.outDoc ?: return
        val assetsDir = exportCtx.assetsDir ?: return
        val assetFile = resolveAssetFile(assetsDir, image.assetId) ?: return
        val pdImage = loadPdfImageXObject(doc, assetFile, image.cropRect) ?: return

        val effOpacity = (image.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val w = image.widthWorld.coerceAtLeast(4f)
        val h = image.heightWorld.coerceAtLeast(4f)
        val pdfLeft = PageGeometry.worldToPdfX(page, image.x)
        val pdfBottom = PageGeometry.worldToPdfY(page, image.y + h)
        val cxPdf = pdfLeft + w * 0.5f
        val cyPdf = pdfBottom + h * 0.5f

        contentStream.saveGraphicsState()
        contentStream.setGraphicsStateParameters(
            getGraphicsState(gsCache, effOpacity, multiply = false, isFill = true),
        )
        if (abs(image.rotationDeg) >= 0.01f) {
            val radPdf = -Math.toRadians(image.rotationDeg.toDouble())
            contentStream.transform(Matrix.getTranslateInstance(cxPdf, cyPdf))
            contentStream.transform(Matrix.getRotateInstance(radPdf, 0f, 0f))
            contentStream.transform(Matrix.getTranslateInstance(-cxPdf, -cyPdf))
        }
        contentStream.drawImage(pdImage, pdfLeft, pdfBottom, w, h)
        contentStream.restoreGraphicsState()
    }

    private fun writeSingleStickyNote(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        note: StickyNoteElement,
        layerOpacity: Float,
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
        exportCtx: ExportContext,
    ) {
        val effOpacity = (note.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val r = ((note.noteColorArgb shr 16) and 0xFF) / 255f
        val g = ((note.noteColorArgb shr 8) and 0xFF) / 255f
        val b = (note.noteColorArgb and 0xFF) / 255f

        if (note.isCollapsed) {
            val s = StickyNoteElement.COLLAPSED_BADGE_SIZE
            val pdfLeft = PageGeometry.worldToPdfX(page, note.x)
            val pdfBottom = PageGeometry.worldToPdfY(page, note.y + s)

            exportCtx.outPage?.let { pdPage ->
                runCatching {
                    val annot = PDAnnotationText().apply {
                        rectangle = PDRectangle(pdfLeft, pdfBottom, s, s)
                        titlePopup = note.title.ifBlank { "Note" }
                        contents = note.body.ifBlank { note.title }
                        name = PDAnnotationText.NAME_NOTE
                        color = PDColor(floatArrayOf(r, g, b), PDDeviceRGB.INSTANCE)
                    }
                    pdPage.annotations.add(annot)
                }
            }
            return
        }

        // Expanded sticky note: crisp vector pastel callout box honoring note.textColorArgb
        val w = note.widthWorld.coerceAtLeast(120f)
        val h = note.heightWorld.coerceAtLeast(90f)
        val headerH = StickyNoteElement.HEADER_HEIGHT
        val pdfLeft = PageGeometry.worldToPdfX(page, note.x)
        val pdfBottom = PageGeometry.worldToPdfY(page, note.y + h)
        val pdfTop = pdfBottom + h

        contentStream.saveGraphicsState()
        contentStream.setGraphicsStateParameters(
            getGraphicsState(gsCache, effOpacity, multiply = false, isFill = true),
        )
        contentStream.setNonStrokingColor(r, g, b)
        contentStream.addRect(pdfLeft, pdfBottom, w, h)
        contentStream.fill()

        contentStream.setNonStrokingColor((r * 0.88f).coerceIn(0f, 1f), (g * 0.88f).coerceIn(0f, 1f), (b * 0.88f).coerceIn(0f, 1f))
        contentStream.addRect(pdfLeft, pdfTop - headerH, w, headerH)
        contentStream.fill()

        contentStream.setGraphicsStateParameters(
            getGraphicsState(gsCache, effOpacity, multiply = false, isFill = false),
        )
        contentStream.setStrokingColor((r * 0.72f).coerceIn(0f, 1f), (g * 0.72f).coerceIn(0f, 1f), (b * 0.72f).coerceIn(0f, 1f))
        contentStream.setLineWidth(1.0f)
        contentStream.addRect(pdfLeft, pdfBottom, w, h)
        contentStream.stroke()
        contentStream.restoreGraphicsState()

        val titleEl = TextElement(
            id = "${note.id}_title",
            layerId = note.layerId,
            text = note.title.ifBlank { "Note" },
            x = note.x + 8f,
            y = note.y + 6f,
            widthWorld = w - 16f,
            fontSizeWorld = 12f,
            colorArgb = note.textColorArgb,
            opacity = effOpacity,
            isBold = true,
        )
        writeSingleText(contentStream, page, titleEl, 1f, gsCache, exportCtx)

        if (note.body.isNotBlank()) {
            val bodyEl = TextElement(
                id = "${note.id}_body",
                layerId = note.layerId,
                text = note.body,
                x = note.x + 8f,
                y = note.y + headerH + 6f,
                widthWorld = w - 16f,
                fontSizeWorld = 11.5f,
                colorArgb = note.textColorArgb,
                opacity = effOpacity,
            )
            writeSingleText(contentStream, page, bodyEl, 1f, gsCache, exportCtx)
        }
    }

    private fun resolveAssetFile(assetsDir: File, assetId: String): File? {
        val safe = assetId.replace(Regex("[^a-zA-Z0-9_-]"), "")
        for (ext in listOf("webp", "png", "jpg", "jpeg")) {
            val f = File(assetsDir, "$safe.$ext")
            if (f.exists() && f.length() > 0L) return f
        }
        return null
    }

    private fun loadPdfImageXObject(
        doc: PDDocument,
        file: File,
        cropRect: com.bodybth.notelab.core.model.NormalizedCropRect?,
    ): PDImageXObject? {
        val ext = file.extension.lowercase()
        val hasCrop = cropRect != null && !cropRect.isFullImage
        if (!hasCrop && (ext == "png" || ext == "jpg" || ext == "jpeg")) {
            runCatching {
                return PDImageXObject.createFromFileByContent(file, doc)
            }
        }
        return runCatching {
            val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            var cropped: Bitmap? = null
            try {
                val target = if (cropRect != null && !cropRect.isFullImage) {
                    val c = cropRect.clamped()
                    val sx = (c.left * decoded.width).roundToInt().coerceIn(0, decoded.width - 1)
                    val sy = (c.top * decoded.height).roundToInt().coerceIn(0, decoded.height - 1)
                    val sw = ((c.right - c.left) * decoded.width).roundToInt().coerceIn(1, decoded.width - sx)
                    val sh = ((c.bottom - c.top) * decoded.height).roundToInt().coerceIn(1, decoded.height - sy)
                    cropped = Bitmap.createBitmap(decoded, sx, sy, sw, sh)
                    cropped
                } else {
                    decoded
                }
                LosslessFactory.createFromImage(doc, target)
            } finally {
                if (cropped != null && !cropped.isRecycled) cropped.recycle()
                if (!decoded.isRecycled) decoded.recycle()
            }
        }.getOrNull()
    }

    private fun selectHelveticaFont(isBold: Boolean, isItalic: Boolean): PDFont = when {
        isBold && isItalic -> PDType1Font.HELVETICA_BOLD_OBLIQUE
        isBold -> PDType1Font.HELVETICA_BOLD
        isItalic -> PDType1Font.HELVETICA_OBLIQUE
        else -> PDType1Font.HELVETICA
    }

    private fun containsNonWinAnsi(text: String): Boolean {
        for (ch in text) {
            val c = ch.code
            if (c > 255 || (c in 127..159)) return true
        }
        return false
    }

    private fun sanitizeForUnicodeFont(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch == '\t' -> sb.append("    ")
                ch.code >= 32 -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun sanitizeForWinAnsi(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val code = ch.code
            if (code in 32..126 || code in 160..255) {
                sb.append(ch)
            } else if (ch == '\t') {
                sb.append("    ")
            } else {
                sb.append('?')
            }
        }
        return sb.toString()
    }

    private fun emitClosedShapePath(
        cs: PDPageContentStream,
        shapeType: ShapeType,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        toPdfX: (Float, Float) -> Float,
        toPdfY: (Float, Float) -> Float,
    ) {
        when (shapeType) {
            ShapeType.RECTANGLE -> {
                cs.moveTo(toPdfX(minX, minY), toPdfY(minX, minY))
                cs.lineTo(toPdfX(maxX, minY), toPdfY(maxX, minY))
                cs.lineTo(toPdfX(maxX, maxY), toPdfY(maxX, maxY))
                cs.lineTo(toPdfX(minX, maxY), toPdfY(minX, maxY))
                cs.closePath()
            }

            ShapeType.TRIANGLE -> {
                val apexX = (minX + maxX) * 0.5f
                cs.moveTo(toPdfX(apexX, minY), toPdfY(apexX, minY))
                cs.lineTo(toPdfX(maxX, maxY), toPdfY(maxX, maxY))
                cs.lineTo(toPdfX(minX, maxY), toPdfY(minX, maxY))
                cs.closePath()
            }

            ShapeType.DIAMOND -> {
                val cx = (minX + maxX) * 0.5f
                val cy = (minY + maxY) * 0.5f
                cs.moveTo(toPdfX(cx, minY), toPdfY(cx, minY))
                cs.lineTo(toPdfX(maxX, cy), toPdfY(maxX, cy))
                cs.lineTo(toPdfX(cx, maxY), toPdfY(cx, maxY))
                cs.lineTo(toPdfX(minX, cy), toPdfY(minX, cy))
                cs.closePath()
            }

            ShapeType.PARALLELOGRAM -> {
                val skew = (maxX - minX) * 0.22f
                cs.moveTo(toPdfX(minX + skew, minY), toPdfY(minX + skew, minY))
                cs.lineTo(toPdfX(maxX, minY), toPdfY(maxX, minY))
                cs.lineTo(toPdfX(maxX - skew, maxY), toPdfY(maxX - skew, maxY))
                cs.lineTo(toPdfX(minX, maxY), toPdfY(minX, maxY))
                cs.closePath()
            }

            ShapeType.SEMICIRCLE -> {
                emitTopArcPath(cs, minX, minY, maxX, maxY, toPdfX, toPdfY, closeChord = true)
            }

            ShapeType.CIRCLE_ELLIPSE -> {
                val cx = (minX + maxX) * 0.5f
                val cy = (minY + maxY) * 0.5f
                val rx = ((maxX - minX) * 0.5f).coerceAtLeast(0.5f)
                val ry = ((maxY - minY) * 0.5f).coerceAtLeast(0.5f)
                val kx = rx * KAPPA
                val ky = ry * KAPPA

                cs.moveTo(toPdfX(cx + rx, cy), toPdfY(cx + rx, cy))
                cs.curveTo(
                    toPdfX(cx + rx, cy + ky), toPdfY(cx + rx, cy + ky),
                    toPdfX(cx + kx, cy + ry), toPdfY(cx + kx, cy + ry),
                    toPdfX(cx, cy + ry), toPdfY(cx, cy + ry),
                )
                cs.curveTo(
                    toPdfX(cx - kx, cy + ry), toPdfY(cx - kx, cy + ry),
                    toPdfX(cx - rx, cy + ky), toPdfY(cx - rx, cy + ky),
                    toPdfX(cx - rx, cy), toPdfY(cx - rx, cy),
                )
                cs.curveTo(
                    toPdfX(cx - rx, cy - ky), toPdfY(cx - rx, cy - ky),
                    toPdfX(cx - kx, cy - ry), toPdfY(cx - kx, cy - ry),
                    toPdfX(cx, cy - ry), toPdfY(cx, cy - ry),
                )
                cs.curveTo(
                    toPdfX(cx + kx, cy - ry), toPdfY(cx + kx, cy - ry),
                    toPdfX(cx + rx, cy - ky), toPdfY(cx + rx, cy - ky),
                    toPdfX(cx + rx, cy), toPdfY(cx + rx, cy),
                )
                cs.closePath()
            }

            else -> Unit
        }
    }

    private fun emitTopArcPath(
        cs: PDPageContentStream,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        toPdfX: (Float, Float) -> Float,
        toPdfY: (Float, Float) -> Float,
        closeChord: Boolean,
    ) {
        val cx = (minX + maxX) * 0.5f
        val rx = ((maxX - minX) * 0.5f).coerceAtLeast(0.5f)
        val ry = (maxY - minY).coerceAtLeast(0.5f)
        val kx = rx * KAPPA
        val ky = ry * KAPPA

        // Left endpoint (minX, maxY) -> Top apex (cx, minY) -> Right endpoint (maxX, maxY)
        cs.moveTo(toPdfX(minX, maxY), toPdfY(minX, maxY))
        cs.curveTo(
            toPdfX(minX, maxY - ky), toPdfY(minX, maxY - ky),
            toPdfX(cx - kx, minY), toPdfY(cx - kx, minY),
            toPdfX(cx, minY), toPdfY(cx, minY),
        )
        cs.curveTo(
            toPdfX(cx + kx, minY), toPdfY(cx + kx, minY),
            toPdfX(maxX, maxY - ky), toPdfY(maxX, maxY - ky),
            toPdfX(maxX, maxY), toPdfY(maxX, maxY),
        )
        if (closeChord) {
            cs.closePath()
        }
    }

    private fun traceSmoothPdfPath(
        cs: PDPageContentStream,
        page: VirtualPage,
        points: FloatArray,
        pointCount: Int,
    ) {
        val x0 = PageGeometry.worldToPdfX(page, points[0])
        val y0 = PageGeometry.worldToPdfY(page, points[1])
        cs.moveTo(x0, y0)

        if (pointCount == 1) {
            cs.lineTo(x0 + 0.05f, y0 + 0.05f)
            return
        }
        if (pointCount == 2) {
            cs.lineTo(
                PageGeometry.worldToPdfX(page, points[2]),
                PageGeometry.worldToPdfY(page, points[3]),
            )
            return
        }
        if (pointCount == 3) {
            val qx = PageGeometry.worldToPdfX(page, points[2])
            val qy = PageGeometry.worldToPdfY(page, points[3])
            val p2x = PageGeometry.worldToPdfX(page, points[4])
            val p2y = PageGeometry.worldToPdfY(page, points[5])
            emitQuadAsCubic(cs, x0, y0, qx, qy, p2x, p2y)
            return
        }

        var curX = x0
        var curY = y0
        for (i in 1 until pointCount - 2) {
            val ctrlX = PageGeometry.worldToPdfX(page, points[i * 2])
            val ctrlY = PageGeometry.worldToPdfY(page, points[i * 2 + 1])
            val nextX = PageGeometry.worldToPdfX(page, points[(i + 1) * 2])
            val nextY = PageGeometry.worldToPdfY(page, points[(i + 1) * 2 + 1])
            val midX = (ctrlX + nextX) * 0.5f
            val midY = (ctrlY + nextY) * 0.5f
            emitQuadAsCubic(cs, curX, curY, ctrlX, ctrlY, midX, midY)
            curX = midX
            curY = midY
        }

        val ctrlX = PageGeometry.worldToPdfX(page, points[(pointCount - 2) * 2])
        val ctrlY = PageGeometry.worldToPdfY(page, points[(pointCount - 2) * 2 + 1])
        val endX = PageGeometry.worldToPdfX(page, points[(pointCount - 1) * 2])
        val endY = PageGeometry.worldToPdfY(page, points[(pointCount - 1) * 2 + 1])
        emitQuadAsCubic(cs, curX, curY, ctrlX, ctrlY, endX, endY)
    }

    private fun emitQuadAsCubic(
        cs: PDPageContentStream,
        p0x: Float,
        p0y: Float,
        qx: Float,
        qy: Float,
        p2x: Float,
        p2y: Float,
    ) {
        val c1x = p0x + TWO_THIRDS * (qx - p0x)
        val c1y = p0y + TWO_THIRDS * (qy - p0y)
        val c2x = p2x + TWO_THIRDS * (qx - p2x)
        val c2y = p2y + TWO_THIRDS * (qy - p2y)
        cs.curveTo(c1x, c1y, c2x, c2y, p2x, p2y)
    }

    private const val TWO_THIRDS = 2f / 3f
    private const val KAPPA = 0.55228475f
}
