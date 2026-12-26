package com.bodybth.notelab.core.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.WorldBounds
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.min

/**
 * Dedicated magnified writing surface hosted inside [ZoomBoxPanel].
 *
 * Uses the exact same rendering pipeline (`NoteCanvasView.renderRegionIntoZoomBox`),
 * `StrokeSmoother`, `StrokePaintHelper`, `ShapeRecognizer` (Hold-to-Snap), Eraser,
 * and active page `UndoRedoManager` / `.wal` autosave.
 *
 * Includes a subtle shaded Auto-Advance zone on the right ~20% of the box: writing inside
 * that zone and lifting the stylus slides the target frame right after a brief ~400ms pause.
 */
class ZoomBoxCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var hostCanvasView: NoteCanvasView? = null
    var onAutoAdvanceRequested: (() -> Unit)? = null

    private var zoomBoxState: ZoomBoxState = ZoomBoxState()
    private var activeTool: ToolType = ToolType.PEN
    private var currentBrush: BrushConfig = UserSettings().penConfig
    private var eraserRadiusPx: Float = 18f
    private var autoShapeSnapEnabled: Boolean = true
    private var autoShapeSnapHoldMs: Long = 400L

    private val density = resources.displayMetrics.density
    private val paintHelper = StrokePaintHelper()
    private val smoother = StrokeSmoother(StrokeSmoother.recommendedMinDistancePx(density))
    private val activePath = Path()
    private val pointBuffer = FloatPointBuffer(256)

    private var isDrawing: Boolean = false
    private var isErasing: Boolean = false
    private var activeTarget: NoteCanvasView.PageTargetInfo? = null
    private var activeWidthWorld: Float = 3.5f
    private var snappedShape: ShapeElement? = null
    private var snappedOriginX: Float = 0f
    private var snappedOriginY: Float = 0f
    private var holdAnchorX: Float = 0f
    private var holdAnchorY: Float = 0f
    private var wroteInAutoAdvanceZone: Boolean = false

    private var eraserScreenX: Float = 0f
    private var eraserScreenY: Float = 0f

    private val autoAdvanceZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x1A2563EB
    }
    private val autoAdvanceBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = 0x552563EB
    }
    private val eraserFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x26EF5350
    }
    private val eraserStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = 0xCCEF5350.toInt()
    }

    private val shapeSnapRunnable = Runnable { attemptShapeSnap() }
    private val autoAdvanceRunnable = Runnable {
        if (zoomBoxState.autoAdvanceEnabled && !isDrawing && !isErasing) {
            onAutoAdvanceRequested?.invoke()
        }
    }

    fun updateState(
        state: ZoomBoxState,
        toolType: ToolType,
        brushConfig: BrushConfig,
        eraserRadiusPx: Float,
        autoShapeSnapEnabled: Boolean,
        autoShapeSnapHoldMs: Long,
    ) {
        this.zoomBoxState = state
        this.activeTool = toolType
        this.currentBrush = brushConfig
        this.eraserRadiusPx = eraserRadiusPx
        this.autoShapeSnapEnabled = autoShapeSnapEnabled
        this.autoShapeSnapHoldMs = autoShapeSnapHoldMs.coerceIn(200L, 1000L)
        invalidate()
    }

    private fun currentZoomScale(): Float {
        val b = zoomBoxState.targetBounds
        if (width <= 0 || height <= 0 || b.width <= 1f || b.height <= 1f) return 1f
        return min(width / b.width, height / b.height)
    }

    private fun screenToDocX(sx: Float): Float = zoomBoxState.targetBounds.left + sx / currentZoomScale()
    private fun screenToDocY(sy: Float): Float = zoomBoxState.targetBounds.top + sy / currentZoomScale()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val host = hostCanvasView ?: return false
        val sx = event.x
        val sy = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(autoAdvanceRunnable)
                removeCallbacks(shapeSnapRunnable)
                snappedShape = null
                wroteInAutoAdvanceZone = false

                val docX = screenToDocX(sx)
                val docY = screenToDocY(sy)
                val target = host.findTargetPageInfoForDocPoint(docX, docY) ?: return true

                if (activeTool == ToolType.ERASER) {
                    isErasing = true
                    isDrawing = false
                    eraserScreenX = sx
                    eraserScreenY = sy
                    host.beginExternalEraseBatch()
                    val worldR = (eraserRadiusPx * density) / currentZoomScale()
                    host.performExternalEraseAtDocPoint(docX, docY, worldR)
                    invalidate()
                    return true
                }

                if (target.blockedMessage != null || target.activeLayer == null) {
                    target.blockedMessage?.let { host.reportBlockedByLayerState(it) }
                    return true
                }

                activeTarget = target
                isDrawing = true
                isErasing = false
                smoother.reset()
                smoother.shouldAcceptScreenPoint(sx, sy)
                val zoomScale = currentZoomScale()
                activeWidthWorld = StrokePaintHelper.computeWorldWidth(
                    widthPx = currentBrush.widthPx,
                    zoom = zoomScale,
                    adaptiveWidth = currentBrush.adaptiveWidth,
                )
                pointBuffer.reset()
                pointBuffer.append(docX - target.originDocX, docY - target.originDocY)
                checkAutoAdvanceZone(sx)

                if (autoShapeSnapEnabled && currentBrush.toolType.isDrawingTool) {
                    holdAnchorX = sx
                    holdAnchorY = sy
                    postDelayed(shapeSnapRunnable, autoShapeSnapHoldMs)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val docX = screenToDocX(sx)
                val docY = screenToDocY(sy)
                if (isErasing) {
                    eraserScreenX = sx
                    eraserScreenY = sy
                    val worldR = (eraserRadiusPx * density) / currentZoomScale()
                    for (h in 0 until event.historySize) {
                        host.performExternalEraseAtDocPoint(
                            screenToDocX(event.getHistoricalX(h)),
                            screenToDocY(event.getHistoricalY(h)),
                            worldR,
                        )
                    }
                    host.performExternalEraseAtDocPoint(docX, docY, worldR)
                    invalidate()
                    return true
                }

                val target = activeTarget ?: return true
                val snapped = snappedShape
                if (snapped != null) {
                    val rawEndX = docX - target.originDocX
                    val rawEndY = docY - target.originDocY
                    snappedShape = snapped.copy(
                        endX = rawEndX,
                        endY = rawEndY,
                        boundingBox = ShapeElement.computeShapeBounds(
                            snapped.shapeType,
                            snapped.startX,
                            snapped.startY,
                            rawEndX,
                            rawEndY,
                            snapped.widthWorld,
                            snapped.rotationDeg,
                        ),
                    )
                    invalidate()
                    return true
                }

                if (!isDrawing) return true
                for (h in 0 until event.historySize) {
                    val hx = event.getHistoricalX(h)
                    val hy = event.getHistoricalY(h)
                    if (smoother.shouldAcceptScreenPoint(hx, hy)) {
                        pointBuffer.append(
                            screenToDocX(hx) - target.originDocX,
                            screenToDocY(hy) - target.originDocY,
                        )
                    }
                    checkAutoAdvanceZone(hx)
                }
                if (smoother.shouldAcceptScreenPoint(sx, sy)) {
                    pointBuffer.append(docX - target.originDocX, docY - target.originDocY)
                }
                checkAutoAdvanceZone(sx)

                if (autoShapeSnapEnabled && currentBrush.toolType.isDrawingTool) {
                    if (hypot((sx - holdAnchorX).toDouble(), (sy - holdAnchorY).toDouble()) > 8f * density) {
                        holdAnchorX = sx
                        holdAnchorY = sy
                        removeCallbacks(shapeSnapRunnable)
                        postDelayed(shapeSnapRunnable, autoShapeSnapHoldMs)
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(shapeSnapRunnable)
                if (isErasing) {
                    isErasing = false
                    host.finishExternalEraseBatch()
                    invalidate()
                    return true
                }
                val target = activeTarget
                val snapped = snappedShape
                snappedShape = null
                isDrawing = false
                activeTarget = null

                if (target != null && target.activeLayer != null) {
                    if (snapped != null) {
                        host.commitExternalElement(target.pageId, snapped)
                    } else if (pointBuffer.pointCount > 0) {
                        val pts = pointBuffer.toTrimmedArray()
                        val pad = StrokePaintHelper.computeBoundsPadding(
                            currentBrush.toolType,
                            activeWidthWorld,
                            currentBrush.softness,
                        )
                        val stroke = StrokeElement(
                            id = UUID.randomUUID().toString(),
                            layerId = target.activeLayer.id,
                            toolType = if (currentBrush.toolType.isDrawingTool) currentBrush.toolType else ToolType.PEN,
                            colorArgb = currentBrush.colorArgb,
                            widthWorld = activeWidthWorld,
                            opacity = currentBrush.opacity,
                            softness = currentBrush.softness,
                            adaptiveWidth = currentBrush.adaptiveWidth,
                            points = pts,
                            boundingBox = StrokeElement.computeBounds(pts, pts.size / 2, pad),
                        )
                        host.commitExternalElement(target.pageId, stroke)
                    }
                }
                pointBuffer.reset()

                if (zoomBoxState.autoAdvanceEnabled && wroteInAutoAdvanceZone) {
                    postDelayed(autoAdvanceRunnable, AUTO_ADVANCE_DELAY_MS)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(shapeSnapRunnable)
                if (isErasing) {
                    isErasing = false
                    host.finishExternalEraseBatch()
                }
                isDrawing = false
                snappedShape = null
                activeTarget = null
                pointBuffer.reset()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun checkAutoAdvanceZone(screenX: Float) {
        if (width > 0 && screenX >= width * (1f - AUTO_ADVANCE_ZONE_FRACTION)) {
            wroteInAutoAdvanceZone = true
        }
    }

    private fun attemptShapeSnap() {
        val target = activeTarget ?: return
        val layer = target.activeLayer ?: return
        if (!isDrawing || pointBuffer.pointCount < 5) return
        val rec = ShapeRecognizer.recognize(pointBuffer.rawArray, pointBuffer.pointCount) ?: return
        snappedOriginX = target.originDocX
        snappedOriginY = target.originDocY
        snappedShape = ShapeElement(
            id = UUID.randomUUID().toString(),
            layerId = layer.id,
            shapeType = rec.shapeType,
            colorArgb = currentBrush.colorArgb,
            widthWorld = activeWidthWorld,
            opacity = currentBrush.opacity,
            fillEnabled = false,
            startX = rec.startX,
            startY = rec.startY,
            endX = rec.endX,
            endY = rec.endY,
            rotationDeg = rec.rotationDeg,
        )
        pointBuffer.reset()
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val host = hostCanvasView ?: return
        val b = zoomBoxState.targetBounds
        host.renderRegionIntoZoomBox(canvas, width, height, b)

        val scale = currentZoomScale()
        val target = activeTarget

        // Active live stroke or snapped shape inside Zoom Box
        if (target != null && (isDrawing && pointBuffer.pointCount > 0 || snappedShape != null)) {
            canvas.save()
            canvas.scale(scale, scale)
            canvas.translate(target.originDocX - b.left, target.originDocY - b.top)
            val snapped = snappedShape
            if (snapped != null) {
                paintHelper.drawShape(canvas, snapped, target.activeLayer?.opacity ?: 1f)
            } else {
                StrokeSmoother.buildSmoothPath(pointBuffer.rawArray, pointBuffer.pointCount, activePath)
                paintHelper.drawPathStyled(
                    canvas = canvas,
                    path = activePath,
                    toolType = if (currentBrush.toolType.isDrawingTool) currentBrush.toolType else ToolType.PEN,
                    colorArgb = currentBrush.colorArgb,
                    widthWorld = activeWidthWorld,
                    opacity = currentBrush.opacity * (target.activeLayer?.opacity ?: 1f),
                    softness = currentBrush.softness,
                    darkPdfMode = target.isDarkPaper,
                )
            }
            canvas.restore()
        }

        // Right ~20% shaded Auto-Advance zone indicator
        if (zoomBoxState.autoAdvanceEnabled && width > 0) {
            val zoneLeft = width * (1f - AUTO_ADVANCE_ZONE_FRACTION)
            canvas.drawRect(zoneLeft, 0f, width.toFloat(), height.toFloat(), autoAdvanceZonePaint)
            canvas.drawLine(zoneLeft, 0f, zoneLeft, height.toFloat(), autoAdvanceBorderPaint)
        }

        if (isErasing) {
            val r = eraserRadiusPx * density
            canvas.drawCircle(eraserScreenX, eraserScreenY, r, eraserFillPaint)
            canvas.drawCircle(eraserScreenX, eraserScreenY, r, eraserStrokePaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(shapeSnapRunnable)
        removeCallbacks(autoAdvanceRunnable)
    }

    companion object {
        private const val AUTO_ADVANCE_ZONE_FRACTION = 0.20f
        private const val AUTO_ADVANCE_DELAY_MS = 400L
    }
}
