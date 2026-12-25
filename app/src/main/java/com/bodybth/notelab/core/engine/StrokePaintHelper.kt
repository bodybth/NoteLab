package com.bodybth.notelab.core.engine

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Reusable [Paint] registry for zero-allocation stroke drawing across both the static TileCache,
 * multi-page PDF overlay, and the hardware-accelerated active stroke layer.
 */
class StrokePaintHelper {
    private val penPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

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

    /**
     * Used when Smart Dark Mode is enabled on a PDF page so highlighters glow cleanly over dark
     * inverted backgrounds instead of turning black under MULTIPLY.
     */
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

    fun drawStroke(
        canvas: Canvas,
        path: Path,
        stroke: StrokeElement,
        darkPdfMode: Boolean = false,
    ) {
        drawPathStyled(
            canvas = canvas,
            path = path,
            toolType = stroke.toolType,
            colorArgb = stroke.colorArgb,
            widthWorld = stroke.widthWorld,
            opacity = stroke.opacity,
            softness = stroke.softness,
            darkPdfMode = darkPdfMode,
        )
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
        val clampedOpacity = opacity.coerceIn(0.05f, 1f)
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

            ToolType.ERASER, ToolType.HAND -> Unit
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
