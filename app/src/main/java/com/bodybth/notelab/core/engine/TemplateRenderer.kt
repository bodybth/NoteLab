package com.bodybth.notelab.core.engine

import android.graphics.Canvas
import android.graphics.Paint
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.TemplateSpacing
import kotlin.math.roundToInt

/**
 * Zero-bitmap-RAM procedural vector template renderer for Traditional Notebook pages and
 * inserted template pages inside PDFs.
 *
 * Packs precomputed segments into primitive `FloatArray`s per `(width, height, template, spacing)`
 * key (tiny LRU of 12 entries) and draws via `canvas.drawLines(...)` with reusable `Paint`s —
 * zero heap allocations during pan, zoom, or active drawing.
 */
class TemplateRenderer {
    private data class CacheKey(
        val widthPt: Int,
        val heightPt: Int,
        val templateType: PageTemplateType,
        val spacingCode: Int,
    )

    private class PackedLines(
        val minor: FloatArray,
        val major: FloatArray,
        val margin: FloatArray,
    )

    private val cache = object : LinkedHashMap<CacheKey, PackedLines>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, PackedLines>?): Boolean =
            size > 12
    }

    private val paperFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val minorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val majorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val marginLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }

    fun drawPaperFill(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        paperTint: PaperTint,
    ) {
        paperFillPaint.color = paperTint.backgroundArgb
        canvas.drawRect(left, top, right, bottom, paperFillPaint)
    }

    /**
     * Draws procedural vector template lines into `[0..contentWidth, 0..contentHeight]`
     * assuming the canvas transform is already in page-local world coordinates.
     *
     * [zoom] is used to keep lines crisp (~0.8px–1.5px screen minimum) even when zoomed out.
     */
    fun drawTemplateLinesWorld(
        canvas: Canvas,
        contentWidth: Float,
        contentHeight: Float,
        templateType: PageTemplateType,
        paperTint: PaperTint,
        spacing: TemplateSpacing,
        zoom: Float,
    ) {
        if (templateType == PageTemplateType.BLANK || contentWidth <= 1f || contentHeight <= 1f) {
            return
        }
        val packed = getOrBuildPacked(contentWidth, contentHeight, templateType, spacing)
        val safeZoom = zoom.coerceAtLeast(0.15f)
        val minWorldStroke = 0.75f / safeZoom

        if (packed.minor.isNotEmpty()) {
            minorLinePaint.color = paperTint.minorLineArgb
            minorLinePaint.strokeWidth = maxOf(0.75f, minWorldStroke)
            canvas.drawLines(packed.minor, minorLinePaint)
        }
        if (packed.major.isNotEmpty()) {
            majorLinePaint.color = paperTint.majorLineArgb
            majorLinePaint.strokeWidth = maxOf(1.15f, minWorldStroke * 1.3f)
            canvas.drawLines(packed.major, majorLinePaint)
        }
        if (packed.margin.isNotEmpty()) {
            marginLinePaint.color = paperTint.marginLineArgb
            marginLinePaint.strokeWidth = maxOf(1.35f, minWorldStroke * 1.5f)
            canvas.drawLines(packed.margin, marginLinePaint)
        }
    }

    private fun getOrBuildPacked(
        contentWidth: Float,
        contentHeight: Float,
        templateType: PageTemplateType,
        spacing: TemplateSpacing,
    ): PackedLines {
        val key = CacheKey(
            widthPt = contentWidth.roundToInt(),
            heightPt = contentHeight.roundToInt(),
            templateType = templateType,
            spacingCode = spacing.code,
        )
        cache[key]?.let { return it }

        val lines = TemplateGeometry.buildLines(
            width = contentWidth,
            height = contentHeight,
            templateType = templateType,
            spacingPt = spacing.spacingPt,
        )
        var minorCount = 0
        var majorCount = 0
        var marginCount = 0
        for (i in lines.indices) {
            when (lines[i].kind) {
                TemplateLineKind.MINOR -> minorCount++
                TemplateLineKind.MAJOR -> majorCount++
                TemplateLineKind.MARGIN -> marginCount++
            }
        }
        val minorArr = FloatArray(minorCount * 4)
        val majorArr = FloatArray(majorCount * 4)
        val marginArr = FloatArray(marginCount * 4)
        var mi = 0
        var ma = 0
        var mg = 0
        for (i in lines.indices) {
            val l = lines[i]
            when (l.kind) {
                TemplateLineKind.MINOR -> {
                    minorArr[mi++] = l.x1
                    minorArr[mi++] = l.y1
                    minorArr[mi++] = l.x2
                    minorArr[mi++] = l.y2
                }
                TemplateLineKind.MAJOR -> {
                    majorArr[ma++] = l.x1
                    majorArr[ma++] = l.y1
                    majorArr[ma++] = l.x2
                    majorArr[ma++] = l.y2
                }
                TemplateLineKind.MARGIN -> {
                    marginArr[mg++] = l.x1
                    marginArr[mg++] = l.y1
                    marginArr[mg++] = l.x2
                    marginArr[mg++] = l.y2
                }
            }
        }
        val packed = PackedLines(minorArr, majorArr, marginArr)
        cache[key] = packed
        return packed
    }
}
