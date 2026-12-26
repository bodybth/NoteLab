package com.bodybth.notelab.core.engine

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Reusable [Paint] registry for zero-allocation stroke, vector shape, and vector text drawing
 * across the static TileCache, multi-page PDF/Notebook overlay, and HW active layer.
 */
class StrokePaintHelper {
    private val penPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    private val shapeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isDither = true
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.SANS_SERIF
        isSubpixelText = true
    }

    private val shapePath = Path()
    private val shapeRectF = RectF()

    private val pencilHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    private val pencilBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    private val pencilGrainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    private val highlighterMultiplyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = BlendMode.MULTIPLY
        } else {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        }
    }

    private val highlighterDarkModePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = BlendMode.SCREEN
        } else {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
    }

    private var cachedGrainKey: Int = -1
    private var cachedGrainEffect: DashPathEffect? = null

    fun drawElement(
        canvas: Canvas,
        element: Element,
        reusablePath: Path,
        darkPdfMode: Boolean = false,
        layerOpacity: Float = 1f,
    ) {
        when (element) {
            is StrokeElement -> {
                StrokeSmoother.buildSmoothPath(element.points, element.pointCount, reusablePath)
                drawStroke(canvas, reusablePath, element, darkPdfMode, layerOpacity)
            }
            is ShapeElement -> {
                drawShape(canvas, element, layerOpacity)
            }
            is TextElement -> {
                drawText(canvas, element, layerOpacity)
            }
        }
    }

    fun drawStroke(
        canvas: Canvas,
        path: Path,
        stroke: StrokeElement,
        darkPdfMode: Boolean = false,
        layerOpacity: Float = 1f,
    ) {
        drawPathStyled(
            canvas = canvas,
            path = path,
            toolType = stroke.toolType,
            colorArgb = stroke.colorArgb,
            widthWorld = stroke.widthWorld,
            opacity = stroke.opacity * layerOpacity,
            softness = stroke.softness,
            darkPdfMode = darkPdfMode,
        )
    }

    fun drawShape(
        canvas: Canvas,
        shape: ShapeElement,
        layerOpacity: Float = 1f,
    ) {
        val effOpacity = (shape.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val effWidth = shape.widthWorld.coerceAtLeast(0.5f)
        val baseRgb = shape.colorArgb and 0x00FFFFFF

        val hasRot = abs(shape.rotationDeg) >= 0.01f
        val cx = (shape.startX + shape.endX) * 0.5f
        val cy = (shape.startY + shape.endY) * 0.5f

        if (hasRot) {
            canvas.save()
            canvas.rotate(shape.rotationDeg, cx, cy)
        }

        val minX = min(shape.startX, shape.endX)
        val maxX = max(shape.startX, shape.endX)
        val minY = min(shape.startY, shape.endY)
        val maxY = max(shape.startY, shape.endY)

        // Optional translucent fill for closed shapes
        if (shape.fillEnabled && shape.shapeType.supportsFill) {
            val fillRgb = shape.fillColorArgb and 0x00FFFFFF
            val fillAlpha = (shape.fillOpacity * effOpacity).coerceIn(0.01f, 0.9f)
            shapeFillPaint.color = fillRgb or (toAlphaInt(fillAlpha) shl 24)
            when (shape.shapeType) {
                ShapeType.RECTANGLE -> canvas.drawRect(minX, minY, maxX, maxY, shapeFillPaint)
                ShapeType.CIRCLE_ELLIPSE -> {
                    shapeRectF.set(minX, minY, maxX, maxY)
                    canvas.drawOval(shapeRectF, shapeFillPaint)
                }
                ShapeType.TRIANGLE -> {
                    buildTrianglePath(minX, minY, maxX, maxY)
                    canvas.drawPath(shapePath, shapeFillPaint)
                }
                ShapeType.SEMICIRCLE -> {
                    buildSemicirclePath(minX, minY, maxX, maxY, closeChord = true)
                    canvas.drawPath(shapePath, shapeFillPaint)
                }
                ShapeType.DIAMOND -> {
                    buildDiamondPath(minX, minY, maxX, maxY)
                    canvas.drawPath(shapePath, shapeFillPaint)
                }
                ShapeType.PARALLELOGRAM -> {
                    buildParallelogramPath(minX, minY, maxX, maxY)
                    canvas.drawPath(shapePath, shapeFillPaint)
                }
                else -> Unit
            }
        }

        penPaint.color = baseRgb or (toAlphaInt(effOpacity) shl 24)
        penPaint.strokeWidth = effWidth

        when (shape.shapeType) {
            ShapeType.RECTANGLE -> canvas.drawRect(minX, minY, maxX, maxY, penPaint)
            ShapeType.CIRCLE_ELLIPSE -> {
                shapeRectF.set(minX, minY, maxX, maxY)
                canvas.drawOval(shapeRectF, penPaint)
            }
            ShapeType.TRIANGLE -> {
                buildTrianglePath(minX, minY, maxX, maxY)
                canvas.drawPath(shapePath, penPaint)
            }
            ShapeType.SEMICIRCLE -> {
                buildSemicirclePath(minX, minY, maxX, maxY, closeChord = true)
                canvas.drawPath(shapePath, penPaint)
            }
            ShapeType.ARC -> {
                buildSemicirclePath(minX, minY, maxX, maxY, closeChord = false)
                canvas.drawPath(shapePath, penPaint)
            }
            ShapeType.DIAMOND -> {
                buildDiamondPath(minX, minY, maxX, maxY)
                canvas.drawPath(shapePath, penPaint)
            }
            ShapeType.PARALLELOGRAM -> {
                buildParallelogramPath(minX, minY, maxX, maxY)
                canvas.drawPath(shapePath, penPaint)
            }
            ShapeType.LINE, ShapeType.ARROW, ShapeType.DOUBLE_ARROW, ShapeType.AXES -> {
                val subpaths = ShapeElement.buildUnrotatedSubpaths(
                    shapeType = shape.shapeType,
                    startX = shape.startX,
                    startY = shape.startY,
                    endX = shape.endX,
                    endY = shape.endY,
                    widthWorld = effWidth,
                    ellipseSegments = 24,
                )
                for (sub in subpaths) {
                    if (sub.size < 4) continue
                    shapePath.reset()
                    shapePath.moveTo(sub[0], sub[1])
                    var i = 2
                    while (i + 1 < sub.size) {
                        shapePath.lineTo(sub[i], sub[i + 1])
                        i += 2
                    }
                    canvas.drawPath(shapePath, penPaint)
                }
            }
        }

        if (hasRot) {
            canvas.restore()
        }
    }

    fun drawText(
        canvas: Canvas,
        textEl: TextElement,
        layerOpacity: Float = 1f,
    ) {
        val effOpacity = (textEl.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val baseRgb = textEl.colorArgb and 0x00FFFFFF
        textPaint.color = baseRgb or (toAlphaInt(effOpacity) shl 24)
        textPaint.textSize = textEl.fontSizeWorld.coerceAtLeast(6f)

        val lines = TextElement.wrapLines(textEl.text, textEl.widthWorld, textEl.fontSizeWorld)
        val lineHeight = textEl.fontSizeWorld.coerceAtLeast(6f) * TextElement.LINE_HEIGHT_MULTIPLIER
        val unrotH = TextElement.computeUnrotatedHeight(textEl.text, textEl.widthWorld, textEl.fontSizeWorld)
        val hasRot = abs(textEl.rotationDeg) >= 0.01f

        if (hasRot) {
            canvas.save()
            canvas.rotate(textEl.rotationDeg, textEl.x + textEl.widthWorld * 0.5f, textEl.y + unrotH * 0.5f)
        }

        var baselineY = textEl.y + textEl.fontSizeWorld
        for (line in lines) {
            if (line.isNotEmpty()) {
                canvas.drawText(line, textEl.x, baselineY, textPaint)
            }
            baselineY += lineHeight
        }

        if (hasRot) {
            canvas.restore()
        }
    }

    private fun buildTrianglePath(minX: Float, minY: Float, maxX: Float, maxY: Float) {
        shapePath.reset()
        shapePath.moveTo((minX + maxX) * 0.5f, minY)
        shapePath.lineTo(maxX, maxY)
        shapePath.lineTo(minX, maxY)
        shapePath.close()
    }

    private fun buildSemicirclePath(
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        closeChord: Boolean,
    ) {
        val ry = (maxY - minY).coerceAtLeast(1f)
        shapeRectF.set(minX, minY, maxX, maxY + ry)
        shapePath.reset()
        shapePath.arcTo(shapeRectF, 180f, 180f, true)
        if (closeChord) {
            shapePath.close()
        }
    }

    private fun buildDiamondPath(minX: Float, minY: Float, maxX: Float, maxY: Float) {
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        shapePath.reset()
        shapePath.moveTo(cx, minY)
        shapePath.lineTo(maxX, cy)
        shapePath.lineTo(cx, maxY)
        shapePath.lineTo(minX, cy)
        shapePath.close()
    }

    private fun buildParallelogramPath(minX: Float, minY: Float, maxX: Float, maxY: Float) {
        val skew = (maxX - minX) * 0.22f
        shapePath.reset()
        shapePath.moveTo(minX + skew, minY)
        shapePath.lineTo(maxX, minY)
        shapePath.lineTo(maxX - skew, maxY)
        shapePath.lineTo(minX, maxY)
        shapePath.close()
    }

    fun drawPathStyled(
        canvas: Canvas,
        path: Path,
        toolType: ToolType,
        colorArgb: Int,
        widthWorld: Float,
        opacity: Float,
        softness: Float,
        darkPdfMode: Boolean = false,
    ) {
        val clampedOpacity = opacity.coerceIn(0.01f, 1f)
        val clampedWidth = widthWorld.coerceAtLeast(0.5f)
        val baseRgb = colorArgb and 0x00FFFFFF

        when (toolType) {
            ToolType.PEN -> {
                penPaint.color = baseRgb or (toAlphaInt(clampedOpacity) shl 24)
                penPaint.strokeWidth = clampedWidth
                canvas.drawPath(path, penPaint)
            }

            ToolType.PENCIL -> {
                val s = softness.coerceIn(0f, 1f)
                val matteRgb = softenToMatteRgb(baseRgb, s)

                val haloWidth = clampedWidth * (1.08f + s * 1.10f)
                val haloAlpha = clampedOpacity * (0.12f + s * 0.16f)
                pencilHaloPaint.color = matteRgb or (toAlphaInt(haloAlpha) shl 24)
                pencilHaloPaint.strokeWidth = haloWidth
                canvas.drawPath(path, pencilHaloPaint)

                val bodyWidth = clampedWidth * (0.88f + s * 0.20f)
                val bodyAlpha = clampedOpacity * (0.56f - s * 0.18f)
                pencilBodyPaint.color = matteRgb or (toAlphaInt(bodyAlpha) shl 24)
                pencilBodyPaint.strokeWidth = bodyWidth
                canvas.drawPath(path, pencilBodyPaint)

                val coreWidth = (clampedWidth * (0.64f - s * 0.16f)).coerceAtLeast(0.6f)
                val coreAlpha = clampedOpacity * (0.48f - s * 0.10f)
                pencilGrainPaint.color = baseRgb or (toAlphaInt(coreAlpha) shl 24)
                pencilGrainPaint.strokeWidth = coreWidth
                pencilGrainPaint.pathEffect = getOrCreateGrainEffect(clampedWidth, s)
                canvas.drawPath(path, pencilGrainPaint)
            }

            ToolType.HIGHLIGHTER -> {
                val hlPaint = if (darkPdfMode) highlighterDarkModePaint else highlighterMultiplyPaint
                val effOpacity = if (darkPdfMode) (clampedOpacity * 0.85f).coerceIn(0.18f, 0.55f) else clampedOpacity
                hlPaint.color = baseRgb or (toAlphaInt(effOpacity) shl 24)
                hlPaint.strokeWidth = clampedWidth
                canvas.drawPath(path, hlPaint)
            }

            ToolType.ERASER, ToolType.HAND, ToolType.SHAPES, ToolType.LASSO, ToolType.LASER -> Unit
        }
    }

    private fun getOrCreateGrainEffect(widthWorld: Float, softness: Float): DashPathEffect {
        val quantWidth = (widthWorld * 4f).roundToInt().coerceIn(2, 400)
        val quantSoft = (softness * 10f).roundToInt().coerceIn(0, 10)
        val key = (quantWidth shl 5) or quantSoft
        if (key == cachedGrainKey && cachedGrainEffect != null) {
            return cachedGrainEffect!!
        }
        val dash = (quantWidth * 0.22f).coerceAtLeast(1.1f)
        val gap = (quantWidth * (0.10f + softness * 0.14f)).coerceAtLeast(0.65f)
        val effect = DashPathEffect(floatArrayOf(dash, gap, dash * 0.6f, gap * 0.8f), 0f)
        cachedGrainKey = key
        cachedGrainEffect = effect
        return effect
    }

    private fun softenToMatteRgb(rgb: Int, softness: Float): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        val luma = (0.299f * r + 0.587f * g + 0.114f * b)
        val desatFactor = 0.12f + softness * 0.14f
        val nr = (r + (luma - r) * desatFactor).roundToInt().coerceIn(0, 255)
        val ng = (g + (luma - g) * desatFactor).roundToInt().coerceIn(0, 255)
        val nb = (b + (luma - b) * desatFactor).roundToInt().coerceIn(0, 255)
        return (nr shl 16) or (ng shl 8) or nb
    }

    private fun toAlphaInt(opacity: Float): Int =
        (opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

    companion object {
        fun computeWorldWidth(widthPx: Float, zoom: Float, adaptiveWidth: Boolean): Float {
            if (!adaptiveWidth) return widthPx.coerceAtLeast(0.5f)
            val clampedZoom = zoom.coerceIn(0.25f, 8.0f)
            return (widthPx / clampedZoom.pow(0.8f)).coerceIn(0.5f, 200f)
        }

        fun computeBoundsPadding(toolType: ToolType, widthWorld: Float, softness: Float): Float {
            return when (toolType) {
                ToolType.PENCIL -> widthWorld * (0.60f + softness.coerceIn(0f, 1f) * 0.65f) + 1.5f
                else -> widthWorld * 0.55f + 1.0f
            }
        }

        fun isDarkColor(argb: Int): Boolean {
            val r = Color.red(argb)
            val g = Color.green(argb)
            val b = Color.blue(argb)
            val luminance = 0.299f * r + 0.587f * g + 0.114f * b
            return luminance < 140f
        }
    }
}
