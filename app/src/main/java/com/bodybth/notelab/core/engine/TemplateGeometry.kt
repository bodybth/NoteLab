package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.PageTemplateType
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class TemplateLineKind {
    MINOR,
    MAJOR,
    MARGIN,
}

data class TemplateLine(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val kind: TemplateLineKind,
)

data class CornellMetrics(
    val headerBottomY: Float,
    val summaryTopY: Float,
    val cueRightX: Float,
)

/**
 * Pure-Kotlin procedural vector geometry generator for all 5 NoteLab notebook templates.
 * Zero bitmap RAM, 100% vector-accurate for both on-screen Canvas rendering and PDFBox vector export.
 */
object TemplateGeometry {
    private const val SQRT_3 = 1.7320508f
    private const val COS_30 = 0.8660254f // sqrt(3) / 2
    private const val TAN_30 = 0.57735026f // 1 / sqrt(3)

    fun cornellMetrics(width: Float, height: Float): CornellMetrics = CornellMetrics(
        headerBottomY = height * 0.11f,
        summaryTopY = height * 0.82f,
        cueRightX = width * 0.30f,
    )

    fun buildLines(
        width: Float,
        height: Float,
        templateType: PageTemplateType,
        spacingPt: Float,
    ): List<TemplateLine> {
        if (width <= 1f || height <= 1f) return emptyList()
        val spacing = spacingPt.coerceIn(8f, 120f)
        return when (templateType) {
            PageTemplateType.BLANK -> emptyList()
            PageTemplateType.LINED -> buildLined(width, height, spacing)
            PageTemplateType.GRID -> buildGrid(width, height, spacing)
            PageTemplateType.CORNELL -> buildCornell(width, height, spacing)
            PageTemplateType.ISOMETRIC -> buildIsometric(width, height, spacing)
        }
    }

    private fun buildLined(width: Float, height: Float, spacing: Float): List<TemplateLine> {
        val out = ArrayList<TemplateLine>(64)
        // Left vertical margin rule (~12% from left)
        val marginX = (width * 0.12f).coerceIn(28f, width * 0.25f)
        out.add(TemplateLine(marginX, 0f, marginX, height, TemplateLineKind.MARGIN))

        // Horizontal ruled lines starting below a comfortable header gap
        val startY = max(spacing * 2f, 44f)
        var y = startY
        while (y <= height - spacing * 0.4f) {
            out.add(TemplateLine(0f, y, width, y, TemplateLineKind.MINOR))
            y += spacing
        }
        return out
    }

    private fun buildGrid(width: Float, height: Float, spacing: Float): List<TemplateLine> {
        val out = ArrayList<TemplateLine>(128)
        var col = 1
        var x = spacing
        while (x < width - 0.5f) {
            val kind = if (col % 5 == 0) TemplateLineKind.MAJOR else TemplateLineKind.MINOR
            out.add(TemplateLine(x, 0f, x, height, kind))
            col++
            x = col * spacing
        }

        var row = 1
        var y = spacing
        while (y < height - 0.5f) {
            val kind = if (row % 5 == 0) TemplateLineKind.MAJOR else TemplateLineKind.MINOR
            out.add(TemplateLine(0f, y, width, y, kind))
            row++
            y = row * spacing
        }
        return out
    }

    private fun buildCornell(width: Float, height: Float, spacing: Float): List<TemplateLine> {
        val out = ArrayList<TemplateLine>(64)
        val m = cornellMetrics(width, height)

        // Structural Cornell dividers
        out.add(TemplateLine(0f, m.headerBottomY, width, m.headerBottomY, TemplateLineKind.MARGIN))
        out.add(TemplateLine(0f, m.summaryTopY, width, m.summaryTopY, TemplateLineKind.MARGIN))
        out.add(TemplateLine(m.cueRightX, m.headerBottomY, m.cueRightX, m.summaryTopY, TemplateLineKind.MARGIN))

        // Ruled lines inside right notes region
        var y = m.headerBottomY + spacing
        while (y < m.summaryTopY - spacing * 0.25f) {
            out.add(TemplateLine(m.cueRightX, y, width, y, TemplateLineKind.MINOR))
            y += spacing
        }

        // Ruled lines inside bottom summary section
        var sy = m.summaryTopY + spacing
        while (sy < height - spacing * 0.25f) {
            out.add(TemplateLine(0f, sy, width, sy, TemplateLineKind.MINOR))
            sy += spacing
        }

        return out
    }

    /**
     * Exact equilateral-triangle Isometric grid with vertical lines, +30° lines, and 150° (-30°) lines,
     * analytically clipped to the `[0..width, 0..height]` page rectangle.
     */
    private fun buildIsometric(width: Float, height: Float, spacing: Float): List<TemplateLine> {
        val out = ArrayList<TemplateLine>(192)
        val dx = spacing * COS_30 // horizontal pitch between vertical columns

        // 1. Vertical lines (x = k * dx)
        var k = 1
        var x = dx
        while (x < width - 0.5f) {
            out.add(TemplateLine(x, 0f, x, height, TemplateLineKind.MINOR))
            k++
            x = k * dx
        }

        // 2. +30° lines: y = TAN_30 * x + c, c = m * spacing
        // At x in [0, width], y spans [c, c + TAN_30 * width].
        // Intersects [0, height] iff c + TAN_30 * width > 0 and c < height.
        val minMPlus = floor((-TAN_30 * width) / spacing).toInt()
        val maxMPlus = ceil(height / spacing).toInt()
        for (m in minMPlus..maxMPlus) {
            val c = m * spacing
            clipLineToRect(
                slope = TAN_30,
                intercept = c,
                width = width,
                height = height,
                kind = TemplateLineKind.MINOR,
                out = out,
            )
        }

        // 3. 150° (-30°) lines: y = -TAN_30 * x + c, c = m * spacing
        // At x in [0, width], y spans [c - TAN_30 * width, c].
        // Intersects [0, height] iff c > 0 and c - TAN_30 * width < height.
        val minMMinus = 0
        val maxMMinus = ceil((height + TAN_30 * width) / spacing).toInt()
        for (m in minMMinus..maxMMinus) {
            val c = m * spacing
            clipLineToRect(
                slope = -TAN_30,
                intercept = c,
                width = width,
                height = height,
                kind = TemplateLineKind.MINOR,
                out = out,
            )
        }

        return out
    }

    /**
     * Analytically clips line `y = slope * x + intercept` (with `slope != 0`) against `[0, width] x [0, height]`.
     */
    private fun clipLineToRect(
        slope: Float,
        intercept: Float,
        width: Float,
        height: Float,
        kind: TemplateLineKind,
        out: MutableList<TemplateLine>,
    ) {
        val xForY0 = -intercept / slope
        val xForYH = (height - intercept) / slope

        val xMinByY = min(xForY0, xForYH)
        val xMaxByY = max(xForY0, xForYH)

        val xStart = max(0f, xMinByY)
        val xEnd = min(width, xMaxByY)
        if (xEnd - xStart <= 0.5f) return

        val yStart = (slope * xStart + intercept).coerceIn(0f, height)
        val yEnd = (slope * xEnd + intercept).coerceIn(0f, height)
        out.add(TemplateLine(xStart, yStart, xEnd, yEnd, kind))
    }

    /** Utility used by tests to verify geometric spacing invariant. */
    fun isometricColumnPitch(spacingPt: Float): Float = spacingPt * (sqrt(3f) / 2f)
}
