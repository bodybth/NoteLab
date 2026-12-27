package com.bodybth.notelab.core.engine

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ImageElement
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextAlignment
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Reusable [Paint] registry for zero-allocation stroke, vector shape, rich text (Arabic/English),
 * image asset, and collapsible sticky-note drawing across static TileCache, multi-page overlays,
 * and HW active layer.
 */
class StrokePaintHelper(
    var imageBitmapCache: ImageBitmapCache? = null,
) {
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

    private val richTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.SANS_SERIF
        isSubpixelText = true
    }

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val imageSrcRect = Rect()
    private val imageDstRectF = RectF()
    private val stickyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stickyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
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
        renderScale: Float = 1f,
    ) {
        when (element) {
            is StrokeElement -> {
                if (renderScale < 0.6f && element.pointCount > 4) {
                    val minWorldStep = 1.5f / renderScale.coerceAtLeast(0.05f)
                    StrokeSmoother.buildSmoothPathLod(element.points, element.pointCount, reusablePath, minWorldStep)
                } else {
                    StrokeSmoother.buildSmoothPath(element.points, element.pointCount, reusablePath)
                }
                drawStroke(canvas, reusablePath, element, darkPdfMode, layerOpacity, renderScale)
            }
            is ShapeElement -> {
                drawShape(canvas, element, layerOpacity)
            }
            is TextElement -> {
                drawText(canvas, element, layerOpacity)
            }
            is ImageElement -> {
                drawImage(canvas, element, layerOpacity)
            }
            is StickyNoteElement -> {
                drawStickyNote(canvas, element, layerOpacity)
            }
        }
    }

    fun drawStroke(
        canvas: Canvas,
        path: Path,
        stroke: StrokeElement,
        darkPdfMode: Boolean = false,
        layerOpacity: Float = 1f,
        renderScale: Float = 1f,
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
            renderScale = renderScale,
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
        richTextPaint.color = baseRgb or (toAlphaInt(effOpacity) shl 24)
        richTextPaint.textSize = textEl.fontSizeWorld.coerceAtLeast(6f)
        val styleBits = (if (textEl.isBold) Typeface.BOLD else 0) or (if (textEl.isItalic) Typeface.ITALIC else 0)
        richTextPaint.typeface = Typeface.create(Typeface.SANS_SERIF, styleBits)

        val boxW = textEl.widthWorld.coerceAtLeast(40f)
        val widthInt = boxW.roundToInt().coerceAtLeast(40)
        val layoutAlign = when (textEl.alignment) {
            TextAlignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val staticLayout = StaticLayout.Builder
            .obtain(textEl.text, 0, textEl.text.length, richTextPaint, widthInt)
            .setAlignment(layoutAlign)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .build()

        val unrotH = max(
            staticLayout.height.toFloat(),
            TextElement.computeUnrotatedHeight(textEl.text, boxW, textEl.fontSizeWorld),
        )
        val hasRot = abs(textEl.rotationDeg) >= 0.01f

        canvas.save()
        if (hasRot) {
            canvas.rotate(textEl.rotationDeg, textEl.x + boxW * 0.5f, textEl.y + unrotH * 0.5f)
        }

        if (textEl.backgroundColorArgb != 0) {
            val bgAlpha = (((textEl.backgroundColorArgb ushr 24) and 0xFF) / 255f) * effOpacity
            val bgRgb = textEl.backgroundColorArgb and 0x00FFFFFF
            shapeFillPaint.color = bgRgb or (toAlphaInt(bgAlpha) shl 24)
            shapeRectF.set(textEl.x - 6f, textEl.y - 4f, textEl.x + boxW + 6f, textEl.y + unrotH + 4f)
            canvas.drawRoundRect(shapeRectF, 6f, 6f, shapeFillPaint)
        }

        canvas.translate(textEl.x, textEl.y)
        staticLayout.draw(canvas)
        canvas.restore()
    }

    fun drawImage(
        canvas: Canvas,
        image: ImageElement,
        layerOpacity: Float = 1f,
    ) {
        val effOpacity = (image.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val w = image.widthWorld.coerceAtLeast(8f)
        val h = image.heightWorld.coerceAtLeast(8f)
        val hasRot = abs(image.rotationDeg) >= 0.01f

        canvas.save()
        if (hasRot) {
            canvas.rotate(image.rotationDeg, image.x + w * 0.5f, image.y + h * 0.5f)
        }

        val bitmap = imageBitmapCache?.getOrLoad(image.assetId)
        imageDstRectF.set(image.x, image.y, image.x + w, image.y + h)
        if (bitmap != null && !bitmap.isRecycled) {
            val crop = image.cropRect?.clamped()
            if (crop != null && !crop.isFullImage) {
                val sl = (crop.left * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
                val st = (crop.top * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
                val sr = (crop.right * bitmap.width).roundToInt().coerceIn(sl + 1, bitmap.width)
                val sb = (crop.bottom * bitmap.height).roundToInt().coerceIn(st + 1, bitmap.height)
                imageSrcRect.set(sl, st, sr, sb)
            } else {
                imageSrcRect.set(0, 0, bitmap.width, bitmap.height)
            }
            imagePaint.alpha = toAlphaInt(effOpacity)
            canvas.drawBitmap(bitmap, imageSrcRect, imageDstRectF, imagePaint)
        } else {
            // Subtle placeholder frame if asset file is missing or still unavailable
            stickyFillPaint.color = (0xFFE2E8F0.toInt() and 0x00FFFFFF) or (toAlphaInt(effOpacity * 0.65f) shl 24)
            canvas.drawRoundRect(imageDstRectF, 6f, 6f, stickyFillPaint)
            stickyStrokePaint.color = (0xFF94A3B8.toInt() and 0x00FFFFFF) or (toAlphaInt(effOpacity) shl 24)
            canvas.drawRoundRect(imageDstRectF, 6f, 6f, stickyStrokePaint)
        }
        canvas.restore()
    }

    fun drawStickyNote(
        canvas: Canvas,
        note: StickyNoteElement,
        layerOpacity: Float = 1f,
    ) {
        val effOpacity = (note.opacity * layerOpacity).coerceIn(0.01f, 1f)
        val alphaInt = toAlphaInt(effOpacity)
        val baseRgb = note.noteColorArgb and 0x00FFFFFF
        val borderRgb = darkenRgb(baseRgb, 0.28f)
        val headerRgb = darkenRgb(baseRgb, 0.13f)
        val textRgb = note.textColorArgb and 0x00FFFFFF

        if (note.isCollapsed) {
            val s = StickyNoteElement.COLLAPSED_BADGE_SIZE
            shapeRectF.set(note.x, note.y, note.x + s, note.y + s)
            stickyFillPaint.color = baseRgb or (alphaInt shl 24)
            canvas.drawRoundRect(shapeRectF, 8f, 8f, stickyFillPaint)

            stickyStrokePaint.color = borderRgb or (alphaInt shl 24)
            stickyStrokePaint.strokeWidth = 1.5f
            canvas.drawRoundRect(shapeRectF, 8f, 8f, stickyStrokePaint)

            // Miniature note lines on the left side
            val lineX0 = note.x + 7f
            val lineX1 = note.x + s - 16f
            stickyStrokePaint.color = textRgb or (toAlphaInt(effOpacity * 0.65f) shl 24)
            stickyStrokePaint.strokeWidth = 1.7f
            canvas.drawLine(lineX0, note.y + 12f, lineX1, note.y + 12f, stickyStrokePaint)
            canvas.drawLine(lineX0, note.y + 19f, lineX1, note.y + 19f, stickyStrokePaint)
            canvas.drawLine(lineX0, note.y + 26f, lineX0 + (lineX1 - lineX0) * 0.65f, note.y + 26f, stickyStrokePaint)

            // Crisp "+" expand affordance pill in bottom-right corner
            val plusCx = note.x + s - 11f
            val plusCy = note.y + s - 11f
            val plusR = 8f
            stickyFillPaint.color = headerRgb or (alphaInt shl 24)
            canvas.drawCircle(plusCx, plusCy, plusR, stickyFillPaint)
            stickyStrokePaint.color = textRgb or (alphaInt shl 24)
            stickyStrokePaint.strokeWidth = 1.8f
            canvas.drawLine(plusCx - 3.6f, plusCy, plusCx + 3.6f, plusCy, stickyStrokePaint)
            canvas.drawLine(plusCx, plusCy - 3.6f, plusCx, plusCy + 3.6f, stickyStrokePaint)
            return
        }

        // Expanded sticky note card anchored at exact (note.x, note.y)
        val w = note.widthWorld.coerceAtLeast(120f)
        val h = note.heightWorld.coerceAtLeast(90f)
        val headerH = StickyNoteElement.HEADER_HEIGHT

        shapeRectF.set(note.x, note.y, note.x + w, note.y + h)
        stickyFillPaint.color = baseRgb or (alphaInt shl 24)
        canvas.drawRoundRect(shapeRectF, 8f, 8f, stickyFillPaint)

        // Header bar
        shapeRectF.set(note.x, note.y, note.x + w, note.y + headerH)
        stickyFillPaint.color = headerRgb or (alphaInt shl 24)
        canvas.drawRoundRect(shapeRectF, 8f, 8f, stickyFillPaint)

        // Card border
        shapeRectF.set(note.x, note.y, note.x + w, note.y + h)
        stickyStrokePaint.color = borderRgb or (alphaInt shl 24)
        stickyStrokePaint.strokeWidth = 1.3f
        canvas.drawRoundRect(shapeRectF, 8f, 8f, stickyStrokePaint)

        // Direct on-canvas Collapse (−) button in top-right header
        val collapseBounds = note.collapseButtonBounds()
        shapeRectF.set(collapseBounds.left, collapseBounds.top, collapseBounds.right, collapseBounds.bottom)
        stickyFillPaint.color = borderRgb or (toAlphaInt(effOpacity * 0.25f) shl 24)
        canvas.drawRoundRect(shapeRectF, 5f, 5f, stickyFillPaint)
        val colCx = collapseBounds.centerX
        val colCy = collapseBounds.centerY
        stickyStrokePaint.color = textRgb or (alphaInt shl 24)
        stickyStrokePaint.strokeWidth = 2.0f
        canvas.drawLine(colCx - 4.5f, colCy, colCx + 4.5f, colCy, stickyStrokePaint)

        // Direct on-canvas Edit (✎) button beside Collapse
        val editBounds = note.editButtonBounds()
        shapeRectF.set(editBounds.left, editBounds.top, editBounds.right, editBounds.bottom)
        stickyFillPaint.color = borderRgb or (toAlphaInt(effOpacity * 0.20f) shl 24)
        canvas.drawRoundRect(shapeRectF, 5f, 5f, stickyFillPaint)
        val edCx = editBounds.centerX
        val edCy = editBounds.centerY
        stickyStrokePaint.color = textRgb or (alphaInt shl 24)
        stickyStrokePaint.strokeWidth = 1.7f
        canvas.drawLine(edCx - 4f, edCy + 4f, edCx + 4f, edCy - 4f, stickyStrokePaint)
        canvas.drawLine(edCx + 1.5f, edCy - 4f, edCx + 4.5f, edCy - 1f, stickyStrokePaint)

        val textPad = 8f
        val titleMaxW = (editBounds.left - (note.x + textPad) - 4f).roundToInt().coerceAtLeast(24)
        val bodyMaxW = (w - textPad * 2f).roundToInt().coerceAtLeast(32)

        // Title in header using user's chosen textColorArgb
        richTextPaint.color = textRgb or (alphaInt shl 24)
        richTextPaint.textSize = 12.5f
        richTextPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val titleText = note.title.ifBlank { "Note" }
        val titleLayout = StaticLayout.Builder
            .obtain(titleText, 0, titleText.length, richTextPaint, titleMaxW)
            .setMaxLines(1)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(note.x + textPad, note.y + 6f)
        titleLayout.draw(canvas)
        canvas.restore()

        // Body wrapped cleanly inside card clip using user's chosen textColorArgb
        if (note.body.isNotBlank()) {
            richTextPaint.color = textRgb or (alphaInt shl 24)
            richTextPaint.textSize = 12f
            richTextPaint.typeface = Typeface.SANS_SERIF
            val bodyLayout = StaticLayout.Builder
                .obtain(note.body, 0, note.body.length, richTextPaint, bodyMaxW)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(false)
                .build()
            canvas.save()
            canvas.clipRect(note.x + textPad, note.y + headerH + 4f, note.x + w - textPad, note.y + h - 6f)
            canvas.translate(note.x + textPad, note.y + headerH + 5f)
            bodyLayout.draw(canvas)
            canvas.restore()
        }
    }

    private fun darkenRgb(rgb: Int, factor: Float): Int {
        val scale = (1f - factor).coerceIn(0f, 1f)
        val r = (((rgb shr 16) and 0xFF) * scale).roundToInt().coerceIn(0, 255)
        val g = (((rgb shr 8) and 0xFF) * scale).roundToInt().coerceIn(0, 255)
        val b = ((rgb and 0xFF) * scale).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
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
        renderScale: Float = 1f,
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
                // Fast 1-pass matte LOD when zoomed out so 5,000-stroke rendering stays silky on Tab A7
                if (clampedWidth * renderScale < 1.5f) {
                    pencilBodyPaint.color = matteRgb or (toAlphaInt(clampedOpacity * 0.72f) shl 24)
                    pencilBodyPaint.strokeWidth = clampedWidth
                    canvas.drawPath(path, pencilBodyPaint)
                    return
                }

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

            ToolType.ERASER, ToolType.HAND, ToolType.SHAPES, ToolType.LASSO, ToolType.LASER, ToolType.TEXT, ToolType.PDF_SELECT -> Unit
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
