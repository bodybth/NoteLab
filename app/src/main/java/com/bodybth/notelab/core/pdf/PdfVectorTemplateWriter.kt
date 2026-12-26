package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.engine.TemplateGeometry
import com.bodybth.notelab.core.engine.TemplateLine
import com.bodybth.notelab.core.engine.TemplateLineKind
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream

/**
 * Writes Traditional Notebook paper tints and all 5 procedural templates
 * (`Blank`, `Lined`, `Grid`, `Cornell`, `Isometric`) as crisp native PDF vector paths
 * (zero rasterization).
 */
object PdfVectorTemplateWriter {

    fun fillPaperBackground(
        contentStream: PDPageContentStream,
        page: VirtualPage,
    ) {
        val totalW = PageGeometry.totalWidth(page)
        val totalH = PageGeometry.totalHeight(page)
        val bg = page.paperTint.backgroundArgb
        val r = ((bg shr 16) and 0xFF) / 255f
        val g = ((bg shr 8) and 0xFF) / 255f
        val b = (bg and 0xFF) / 255f

        contentStream.saveGraphicsState()
        contentStream.setNonStrokingColor(r, g, b)
        contentStream.addRect(0f, 0f, totalW, totalH)
        contentStream.fill()
        contentStream.restoreGraphicsState()
    }

    fun writeTemplate(
        contentStream: PDPageContentStream,
        page: VirtualPage,
    ) {
        if (page.templateType == PageTemplateType.BLANK) return
        val cw = PageGeometry.effectiveContentWidth(page)
        val ch = PageGeometry.effectiveContentHeight(page)
        val lines = TemplateGeometry.buildLines(
            width = cw,
            height = ch,
            templateType = page.templateType,
            spacingPt = page.templateSpacing.spacingPt,
        )
        if (lines.isEmpty()) return

        val minor = ArrayList<TemplateLine>()
        val major = ArrayList<TemplateLine>()
        val margin = ArrayList<TemplateLine>()
        for (line in lines) {
            when (line.kind) {
                TemplateLineKind.MINOR -> minor.add(line)
                TemplateLineKind.MAJOR -> major.add(line)
                TemplateLineKind.MARGIN -> margin.add(line)
            }
        }

        contentStream.saveGraphicsState()
        contentStream.setLineCapStyle(0) // Butt cap

        if (minor.isNotEmpty()) {
            emitGroup(contentStream, page, minor, page.paperTint.minorLineArgb, 0.55f)
        }
        if (major.isNotEmpty()) {
            emitGroup(contentStream, page, major, page.paperTint.majorLineArgb, 0.9f)
        }
        if (margin.isNotEmpty()) {
            emitGroup(contentStream, page, margin, page.paperTint.marginLineArgb, 1.05f)
        }

        contentStream.restoreGraphicsState()
    }

    private fun emitGroup(
        cs: PDPageContentStream,
        page: VirtualPage,
        lines: List<TemplateLine>,
        argb: Int,
        lineWidthPt: Float,
    ) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f

        cs.setStrokingColor(r, g, b)
        cs.setLineWidth(lineWidthPt)
        for (line in lines) {
            cs.moveTo(
                PageGeometry.worldToPdfX(page, line.x1),
                PageGeometry.worldToPdfY(page, line.y1),
            )
            cs.lineTo(
                PageGeometry.worldToPdfX(page, line.x2),
                PageGeometry.worldToPdfY(page, line.y2),
            )
        }
        cs.stroke()
    }
}
