package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import kotlin.math.roundToInt

/**
 * Pure PDFBox vector path writer that renders [StrokeElement]s directly as native PDF vector paths
 * (cubic Bézier curves degree-elevated from our Quadratic Bézier midpoint curves).
 *
 * - Pen: Crisp vector stroke with round caps/joins + exact opacity.
 * - Pencil (Matte Soft Vector): Multi-pass soft vector paths (zero bitmap rasterization).
 * - Highlighter: Vector stroke with [BlendMode.MULTIPLY] so underlying PDF text remains razor-sharp.
 */
object PdfVectorStrokeWriter {

    fun writeStrokes(
        contentStream: PDPageContentStream,
        page: VirtualPage,
        strokes: List<StrokeElement>,
    ) {
        if (strokes.isEmpty()) return

        // Cache graphics states by quantized (alpha, isMultiply) to keep exported PDF compact
        val gsCache = HashMap<Int, PDExtendedGraphicsState>()

        fun getGraphicsState(opacity: Float, multiply: Boolean): PDExtendedGraphicsState {
            val alphaBucket = (opacity.coerceIn(0.02f, 1f) * 100f).roundToInt()
            val key = (alphaBucket shl 1) or (if (multiply) 1 else 0)
            return gsCache.getOrPut(key) {
                PDExtendedGraphicsState().apply {
                    strokingAlphaConstant = alphaBucket / 100f
                    if (multiply) {
                        blendMode = BlendMode.MULTIPLY
                    }
                }
            }
        }

        contentStream.setLineCapStyle(1) // Round cap
        contentStream.setLineJoinStyle(1) // Round join

        for (stroke in strokes) {
            if (stroke.pointCount <= 0) continue
            val r = ((stroke.colorArgb shr 16) and 0xFF) / 255f
            val g = ((stroke.colorArgb shr 8) and 0xFF) / 255f
            val b = (stroke.colorArgb and 0xFF) / 255f
            val baseOpacity = stroke.opacity.coerceIn(0.05f, 1f)
            val width = stroke.widthWorld.coerceAtLeast(0.5f)

            when (stroke.toolType) {
                ToolType.PEN -> {
                    contentStream.saveGraphicsState()
                    contentStream.setGraphicsStateParameters(getGraphicsState(baseOpacity, multiply = false))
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

                    // Pass 1: Soft outer matte halo
                    contentStream.saveGraphicsState()
                    contentStream.setGraphicsStateParameters(
                        getGraphicsState(baseOpacity * (0.12f + s * 0.16f), multiply = false),
                    )
                    contentStream.setStrokingColor(mr, mg, mb)
                    contentStream.setLineWidth(width * (1.08f + s * 1.10f))
                    traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                    contentStream.stroke()
                    contentStream.restoreGraphicsState()

                    // Pass 2: Matte translucent body
                    contentStream.saveGraphicsState()
                    contentStream.setGraphicsStateParameters(
                        getGraphicsState(baseOpacity * (0.56f - s * 0.18f), multiply = false),
                    )
                    contentStream.setStrokingColor(mr, mg, mb)
                    contentStream.setLineWidth(width * (0.88f + s * 0.20f))
                    traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                    contentStream.stroke()
                    contentStream.restoreGraphicsState()

                    // Pass 3: Graphite micro-core
                    contentStream.saveGraphicsState()
                    contentStream.setGraphicsStateParameters(
                        getGraphicsState(baseOpacity * (0.48f - s * 0.10f), multiply = false),
                    )
                    contentStream.setStrokingColor(r, g, b)
                    contentStream.setLineWidth((width * (0.64f - s * 0.16f)).coerceAtLeast(0.5f))
                    traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                    contentStream.stroke()
                    contentStream.restoreGraphicsState()
                }

                ToolType.HIGHLIGHTER -> {
                    contentStream.saveGraphicsState()
                    contentStream.setGraphicsStateParameters(getGraphicsState(baseOpacity, multiply = true))
                    contentStream.setStrokingColor(r, g, b)
                    contentStream.setLineWidth(width)
                    traceSmoothPdfPath(contentStream, page, stroke.points, stroke.pointCount)
                    contentStream.stroke()
                    contentStream.restoreGraphicsState()
                }

                ToolType.ERASER, ToolType.HAND -> Unit
            }
        }
    }

    /**
     * Emits the exact C1-continuous Quadratic Bézier curve as degree-elevated PDF Cubic Bézier segments.
     */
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
}
