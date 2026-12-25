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
 * Reusable [Paint] registry for zero-allocation stroke drawing across both the static TileCache
 * and the hardware-accelerated active stroke layer.
 *
 * Rendering profiles:
 * - PEN: Crisp anti-aliased vector stroke (Cap.ROUND, Join.ROUND).
 * - PENCIL (Matte Soft Vector): 100% vector multi-pass soft-edge graphite/colored-pencil render
 *   (soft feathered halo + matte body + subtle graphite micro-stipple core scaled by `softness`).
 * - HIGHLIGHTER: Wide translucent stroke using BlendMode.MULTIPLY (API 29+) / PorterDuff.Mode.MULTIPLY.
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

    private val highlighterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

    // Small cache for Pencil grain DashPathEffect so we don't allocate per stroke on identical widths.
    private var cachedGrainKey: Int = -1
    private var cachedGrainEffect: DashPathEffect? = null

    fun drawStroke(
        canvas: Canvas,
        path: Path,
        stroke: StrokeElement,
    ) {
        drawPathStyled(
            canvas = canvas,
            path = path,
            toolType = stroke.toolType,
            colorArgb = stroke.colorArgb,
            widthWorld = stroke.widthWorld,
            opacity = stroke.opacity,
            softness = stroke.softness,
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
                // Slightly soften/mute the color slightly for matte graphite/colored-pencil feel
                val matteRgb = softenToMatteRgb(baseRgb, s)

                // Pass 1: Soft outer feathered halo scaled by softness
                val haloWidth = clampedWidth * (1.08f + s * 1.10f)
                val haloAlpha = clampedOpacity * (0.12f + s * 0.16f)
                pencilHaloPaint.color = matteRgb or (toAlphaInt(haloAlpha) shl 24)
                pencilHaloPaint.strokeWidth = haloWidth
                canvas.drawPath(path, pencilHaloPaint)

                // Pass 2: Matte translucent body (softer edges, lower saturation than pen)
                val bodyWidth = clampedWidth * (0.88f + s * 0.20f)
                val bodyAlpha = clampedOpacity * (0.56f - s * 0.18f)
                pencilBodyPaint.color = matteRgb or (toAlphaInt(bodyAlpha) shl 24)
                pencilBodyPaint.strokeWidth = bodyWidth
                canvas.drawPath(path, pencilBodyPaint)

                // Pass 3: Fine graphite tooth/micro-grain core (vector DashPathEffect, zero bitmaps)
                val coreWidth = (clampedWidth * (0.64f - s * 0.16f)).coerceAtLeast(0.6f)
                val coreAlpha = clampedOpacity * (0.48f - s * 0.10f)
                pencilGrainPaint.color = baseRgb or (toAlphaInt(coreAlpha) shl 24)
                pencilGrainPaint.strokeWidth = coreWidth
                pencilGrainPaint.pathEffect = getOrCreateGrainEffect(clampedWidth, s)
                canvas.drawPath(path, pencilGrainPaint)
            }

            ToolType.HIGHLIGHTER -> {
                highlighterPaint.color = baseRgb or (toAlphaInt(clampedOpacity) shl 24)
                highlighterPaint.strokeWidth = clampedWidth
                canvas.drawPath(path, highlighterPaint)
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
        /**
         * Computes the world stroke width from configured brush thickness and viewport zoom.
         * When [adaptiveWidth] is enabled, thickness scales smoothly inversely with zoom so
         * perceived stroke width remains balanced while writing zoomed in or out.
         */
        fun computeWorldWidth(widthPx: Float, zoom: Float, adaptiveWidth: Boolean): Float {
            if (!adaptiveWidth) return widthPx.coerceAtLeast(0.5f)
            val clampedZoom = zoom.coerceIn(0.25f, 8.0f)
            // Power 0.8 gives a balanced natural feel: finer detail zoomed in without becoming invisible.
            return (widthPx / clampedZoom.pow(0.8f)).coerceIn(0.5f, 200f)
        }

        /**
         * Computes the conservative bounding box half-padding needed for a stroke (accounting for
         * Pencil's soft outer halo).
         */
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
