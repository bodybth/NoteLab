package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure PDFBox vector writer rendering [StrokeElement]s, [ShapeElement]s, and [TextElement]s
 * directly as native PDF vector paths & searchable PDF text across visible [Layer]s in ascending
 * `orderIndex` order, honoring per-layer opacity.
 */
object PdfVectorStrokeWriter {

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
    ) {
        val ordered = collectVisibleOrderedElements(layers, elements)
        if (ordered.isEmpty()) return

        val gsCache = HashMap<Int, PDExtendedGraphicsState>()
        contentStream.setLineCapStyle(1)
        contentStream.setLineJoinStyle(1)

        for ((element, layerOpacity) in ordered) {
            when (element) {
                is StrokeElement -> writeSingleStroke(contentStream, page, element, layerOpacity, gsCache)
                is ShapeElement -> writeSingleShape(contentStream, page, element, layerOpacity, gsCache)
                is TextElement -> writeSingleText(contentStream, page, element, layerOpacity, gsCache)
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

            ToolType.ERASER, ToolType.HAND, ToolType.SHAPES, ToolType.LASSO, ToolType.LASER -> Unit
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
     * Emits [TextElement] as real searchable PDF vector text using [PDType1Font.HELVETICA].
     */
    private fun writeSingleText(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        textEl: TextElement,
        layerOpacity: Float,
        gsCache: HashMap<Int, PDExtendedGraphicsState>,
    ) {
        val effOpacity = (textEl.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val r = ((textEl.colorArgb shr 16) and 0xFF) / 255f
        val g = ((textEl.colorArgb shr 8) and 0xFF) / 255f
        val b = (textEl.colorArgb and 0xFF) / 255f
        val fontSize = textEl.fontSizeWorld.coerceAtLeast(6f)
        val lines = TextElement.wrapLines(textEl.text, textEl.widthWorld, fontSize)
        val lineHeight = fontSize * TextElement.LINE_HEIGHT_MULTIPLIER
        val unrotH = TextElement.computeUnrotatedHeight(textEl.text, textEl.widthWorld, fontSize)

        val cxWorld = textEl.x + textEl.widthWorld * 0.5f
        val cyWorld = textEl.y + unrotH * 0.5f
        val cxPdf = PageGeometry.worldToPdfX(page, cxWorld)
        val cyPdf = PageGeometry.worldToPdfY(page, cyWorld)

        contentStream.saveGraphicsState()
        contentStream.setGraphicsStateParameters(
            getGraphicsState(gsCache, effOpacity, multiply = false, isFill = true),
        )
        contentStream.setNonStrokingColor(r, g, b)
        if (abs(textEl.rotationDeg) >= 0.01f) {
            // PDF Y-axis points upward, so clockwise screen rotation is negative radians in PDF space
            val radPdf = -Math.toRadians(textEl.rotationDeg.toDouble())
            contentStream.transform(Matrix.getTranslateInstance(cxPdf, cyPdf))
            contentStream.transform(Matrix.getRotateInstance(radPdf, 0f, 0f))
            contentStream.transform(Matrix.getTranslateInstance(-cxPdf, -cyPdf))
        }

        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA, fontSize)
        var baselineWorldY = textEl.y + fontSize
        for (line in lines) {
            val safe = sanitizeForWinAnsi(line)
            if (safe.isNotEmpty()) {
                val tx = PageGeometry.worldToPdfX(page, textEl.x)
                val ty = PageGeometry.worldToPdfY(page, baselineWorldY)
                contentStream.setTextMatrix(Matrix.getTranslateInstance(tx, ty))
                contentStream.showText(safe)
            }
            baselineWorldY += lineHeight
        }
        contentStream.endText()
        contentStream.restoreGraphicsState()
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
