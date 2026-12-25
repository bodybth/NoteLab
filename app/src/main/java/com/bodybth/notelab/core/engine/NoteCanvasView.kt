package com.bodybth.notelab.core.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.storage.WalRecord
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated custom Android [View] hosting NoteLab's Phase 1 infinite canvas engine.
 *
 * CRITICAL ARCHITECTURE RULES:
 * - Zero Compose recomposition during `ACTION_MOVE`.
 * - Tool/color/settings updates are pushed imperatively from Compose/ViewModel.
 * - Zero object allocation in the `ACTION_MOVE` hot path (uses [FloatPointBuffer], [StrokeSmoother],
 *   reusable [android.graphics.Path], [android.graphics.Paint], [android.graphics.RectF]).
 */
class NoteCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface EngineListener {
        fun onWalEvent(pageId: String, record: WalRecord)
        fun onHistoryStateChanged(canUndo: Boolean, canRedo: Boolean)
        fun onViewportCommitted(viewportX: Float, viewportY: Float, zoom: Float)
    }

    private var renderer: CanvasRenderer? = null
    private var performanceMonitor: PerformanceMonitor? = null
    private var engineListener: EngineListener? = null

    private var pageId: String = ""
    private var layers: List<Layer> = emptyList()
    private val strokesById = LinkedHashMap<String, StrokeElement>(512)
    private val spatialGrid = SpatialGrid(cellSize = 256f)
    private val undoRedo = UndoRedoManager(maxHistory = 150)

    private val density = resources.displayMetrics.density

    private val viewport = ViewportState()
    private val activeStroke = ActiveStrokeState()
    private val eraserCursor = EraserCursorState()
    private val renderStats = RenderStats()
    private val smoother = StrokeSmoother(
        minDistanceScreenPx = StrokeSmoother.recommendedMinDistancePx(density),
    )
    private val eraseHitScratch = ArrayList<StrokeElement>(32)
    private val currentEraseRemoved = ArrayList<StrokeElement>(32)

    private var currentBrush: BrushConfig = UserSettings().penConfig
    private var activeTool: ToolType = ToolType.PEN
    private var eraserRadiusPx: Float = 18f
    private var minZoom: Float = 0.25f
    private var maxZoom: Float = 8.0f
    private var canvasBackgroundColor: Int = LIGHT_CANVAS_BG
    private var lastInputEventTimeMs: Long = 0L

    private val touchController = TouchInputController(
        object : TouchInputController.Callbacks {
            override fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                smoother.reset()
                smoother.shouldAcceptScreenPoint(screenX, screenY)

                val worldWidth = StrokePaintHelper.computeWorldWidth(
                    widthPx = currentBrush.widthPx,
                    zoom = viewport.zoom,
                    adaptiveWidth = currentBrush.adaptiveWidth,
                )
                activeStroke.isActive = true
                activeStroke.toolType = currentBrush.toolType
                activeStroke.colorArgb = currentBrush.colorArgb
                activeStroke.widthWorld = worldWidth
                activeStroke.opacity = currentBrush.opacity
                activeStroke.softness = currentBrush.softness
                activeStroke.pointBuffer.reset()
                activeStroke.pointBuffer.append(
                    viewport.screenToWorldX(screenX),
                    viewport.screenToWorldY(screenY),
                )
                invalidate()
            }

            override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                if (!activeStroke.isActive) return
                if (smoother.shouldAcceptScreenPoint(screenX, screenY)) {
                    activeStroke.pointBuffer.append(
                        viewport.screenToWorldX(screenX),
                        viewport.screenToWorldY(screenY),
                    )
                    invalidate()
                }
            }

            override fun onStrokeCommit(eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                if (!activeStroke.isActive || activeStroke.pointBuffer.pointCount == 0) {
                    activeStroke.isActive = false
                    return
                }
                val committedPoints = activeStroke.pointBuffer.toTrimmedArray()
                val pad = StrokePaintHelper.computeBoundsPadding(
                    toolType = activeStroke.toolType,
                    widthWorld = activeStroke.widthWorld,
                    softness = activeStroke.softness,
                )
                val layerId = layers.firstOrNull()?.id ?: Layer.createDefault(pageId).id
                val stroke = StrokeElement(
                    id = UUID.randomUUID().toString(),
                    layerId = layerId,
                    toolType = activeStroke.toolType,
                    colorArgb = activeStroke.colorArgb,
                    widthWorld = activeStroke.widthWorld,
                    opacity = activeStroke.opacity,
                    softness = activeStroke.softness,
                    adaptiveWidth = currentBrush.adaptiveWidth,
                    points = committedPoints,
                    boundingBox = StrokeElement.computeBounds(
                        points = committedPoints,
                        pointCount = committedPoints.size / 2,
                        padWorld = pad,
                    ),
                )

                activeStroke.isActive = false
                activeStroke.pointBuffer.reset()

                strokesById[stroke.id] = stroke
                spatialGrid.insert(stroke)
                renderer?.onStrokeCommitted(stroke)

                undoRedo.record(CanvasAction.AddStroke(stroke))
                notifyHistoryChanged()
                if (pageId.isNotEmpty()) {
                    engineListener?.onWalEvent(pageId, WalRecord.AddStroke(stroke))
                }
                invalidate()
            }

            override fun onStrokeCancel() {
                activeStroke.isActive = false
                activeStroke.pointBuffer.reset()
                invalidate()
            }

            override fun onEraseBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                currentEraseRemoved.clear()
                eraserCursor.isVisible = true
                eraserCursor.screenX = screenX
                eraserCursor.screenY = screenY
                eraserCursor.radiusScreenPx = eraserRadiusPx * density
                performEraseAt(screenX, screenY)
                invalidate()
            }

            override fun onEraseMove(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                eraserCursor.isVisible = true
                eraserCursor.screenX = screenX
                eraserCursor.screenY = screenY
                eraserCursor.radiusScreenPx = eraserRadiusPx * density
                performEraseAt(screenX, screenY)
                invalidate()
            }

            override fun onEraseEnd() {
                eraserCursor.isVisible = false
                if (currentEraseRemoved.isNotEmpty()) {
                    val removedCopy = currentEraseRemoved.toList()
                    currentEraseRemoved.clear()
                    undoRedo.record(CanvasAction.RemoveStrokes(removedCopy))
                    notifyHistoryChanged()
                    if (pageId.isNotEmpty()) {
                        engineListener?.onWalEvent(
                            pageId,
                            WalRecord.RemoveStrokes(removedCopy.map { it.id }),
                        )
                    }
                }
                invalidate()
            }

            override fun onPanBy(deltaScreenX: Float, deltaScreenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                viewport.viewportX -= deltaScreenX / viewport.zoom
                viewport.viewportY -= deltaScreenY / viewport.zoom
                invalidate()
            }

            override fun onPinchZoomPan(
                focusScreenX: Float,
                focusScreenY: Float,
                scaleFactor: Float,
                panDeltaX: Float,
                panDeltaY: Float,
                eventTimeMs: Long,
            ) {
                lastInputEventTimeMs = eventTimeMs
                // Anchor the exact world point under the 2-finger midpoint before scaling
                val prevFocusScreenX = focusScreenX - panDeltaX
                val prevFocusScreenY = focusScreenY - panDeltaY
                val focusWorldX = viewport.screenToWorldX(prevFocusScreenX)
                val focusWorldY = viewport.screenToWorldY(prevFocusScreenY)

                val newZoom = (viewport.zoom * scaleFactor).coerceIn(minZoom, maxZoom)
                viewport.zoom = newZoom
                viewport.viewportX = focusWorldX - focusScreenX / newZoom
                viewport.viewportY = focusWorldY - focusScreenY / newZoom
                invalidate()
            }

            override fun onViewportGestureEnd() {
                engineListener?.onViewportCommitted(
                    viewportX = viewport.viewportX,
                    viewportY = viewport.viewportY,
                    zoom = viewport.zoom,
                )
            }
        },
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setWillNotDraw(false)
    }

    fun attachDependencies(
        memoryGovernor: MemoryGovernor,
        performanceMonitor: PerformanceMonitor,
        listener: EngineListener,
    ) {
        if (renderer == null) {
            renderer = StandardDualLayerRenderer(memoryGovernor)
        }
        this.performanceMonitor = performanceMonitor
        this.engineListener = listener
    }

    fun loadPageSnapshot(
        snapshot: PageSnapshot,
        initialViewportX: Float,
        initialViewportY: Float,
        initialZoom: Float,
    ) {
        pageId = snapshot.pageId
        layers = snapshot.layers.ifEmpty { listOf(Layer.createDefault(snapshot.pageId)) }

        strokesById.clear()
        val strokeList = ArrayList<StrokeElement>(snapshot.elements.size)
        for (element in snapshot.elements) {
            if (element is StrokeElement) {
                strokesById[element.id] = element
                strokeList.add(element)
            }
        }
        spatialGrid.rebuild(strokeList)
        undoRedo.clear()
        activeStroke.isActive = false
        activeStroke.pointBuffer.reset()
        eraserCursor.isVisible = false

        viewport.viewportX = initialViewportX
        viewport.viewportY = initialViewportY
        viewport.zoom = initialZoom.coerceIn(minZoom, maxZoom)

        renderer?.onSceneReloaded()
        notifyHistoryChanged()
        invalidate()
    }

    fun buildCurrentSnapshot(): PageSnapshot {
        val currentLayers = layers.ifEmpty { listOf(Layer.createDefault(pageId)) }
        val elements: List<Element> = strokesById.values.toList()
        return PageSnapshot(
            pageId = pageId,
            layers = currentLayers,
            elements = elements,
        )
    }

    /**
     * Imperatively pushes tool & brush configuration directly into the engine (zero recomposition).
     */
    fun updateActiveTool(
        toolType: ToolType,
        brushConfig: BrushConfig,
        eraserRadiusPx: Float,
        zoomLocked: Boolean,
    ) {
        this.activeTool = toolType
        this.currentBrush = brushConfig
        this.eraserRadiusPx = eraserRadiusPx
        touchController.activeTool = toolType
        touchController.zoomLocked = zoomLocked
    }

    /**
     * Imperatively pushes user settings (anti-palm tuning, zoom limits, background theme).
     */
    fun updateUserSettings(settings: UserSettings) {
        touchController.antiPalmGraceMs = settings.antiPalmGraceMs
        touchController.antiPalmDistancePx = settings.antiPalmDistanceDp * density
        touchController.zoomLockBlocksPan = settings.zoomLockBlocksPan
        minZoom = settings.minZoom.coerceIn(0.1f, 1.0f)
        maxZoom = settings.maxZoom.coerceIn(2.0f, 16.0f)
        viewport.zoom = viewport.zoom.coerceIn(minZoom, maxZoom)

        val nextBg = if (settings.darkCanvasBackground) DARK_CANVAS_BG else LIGHT_CANVAS_BG
        if (nextBg != canvasBackgroundColor) {
            canvasBackgroundColor = nextBg
            renderer?.clearCache()
            invalidate()
        }
    }

    fun undo() {
        val delta = undoRedo.undo() ?: return
        applyUndoRedoDelta(delta)
    }

    fun redo() {
        val delta = undoRedo.redo() ?: return
        applyUndoRedoDelta(delta)
    }

    fun clearPage() {
        if (strokesById.isEmpty()) return
        val previous = strokesById.values.toList()
        strokesById.clear()
        spatialGrid.clear()
        renderer?.onSceneReloaded()
        undoRedo.record(CanvasAction.ClearPage(previous))
        notifyHistoryChanged()
        if (pageId.isNotEmpty()) {
            engineListener?.onWalEvent(pageId, WalRecord.ClearPage)
        }
        invalidate()
    }

    fun clearTileCache() {
        renderer?.clearCache()
        invalidate()
    }

    fun resetViewportToOrigin() {
        viewport.viewportX = -(width / (2f * viewport.zoom))
        viewport.viewportY = -(height / (2f * viewport.zoom))
        viewport.zoom = 1.0f
        engineListener?.onViewportCommitted(viewport.viewportX, viewport.viewportY, viewport.zoom)
        invalidate()
    }

    /**
     * Performance Stress Test: generates [count] (default 5,000) realistic multi-point strokes
     * distributed around the current viewport to benchmark TileCache, SpatialGrid culling, and RAM.
     */
    fun generateStressTestStrokes(count: Int = 5_000): Int {
        val rng = Random(System.currentTimeMillis())
        val layerId = layers.firstOrNull()?.id ?: Layer.createDefault(pageId).id
        val palette = intArrayOf(
            0xFF1A1C1E.toInt(),
            0xFF1565C0.toInt(),
            0xFFC62828.toInt(),
            0xFF2E7D32.toInt(),
            0xFF6A1B9A.toInt(),
            0xFFEF6C00.toInt(),
            0xFFFFEE58.toInt(),
        )
        val centerX = viewport.screenToWorldX(width * 0.5f)
        val centerY = viewport.screenToWorldY(height * 0.5f)
        val spread = 3_600f

        val added = ArrayList<StrokeElement>(count)
        for (i in 0 until count) {
            val tool = when (i % 10) {
                0 -> ToolType.HIGHLIGHTER
                1, 2 -> ToolType.PENCIL
                else -> ToolType.PEN
            }
            val startX = centerX + (rng.nextFloat() - 0.5f) * spread
            val startY = centerY + (rng.nextFloat() - 0.5f) * spread
            val pointCount = 14
            val pts = FloatArray(pointCount * 2)
            val baseAngle = rng.nextFloat() * (2f * PI.toFloat())
            val segLen = 9f + rng.nextFloat() * 10f
            var x = startX
            var y = startY
            for (p in 0 until pointCount) {
                pts[p * 2] = x
                pts[p * 2 + 1] = y
                val angle = baseAngle + sin(p * 0.55f) * 0.7f
                x += cos(angle) * segLen
                y += sin(angle) * segLen
            }
            val strokeWidth = when (tool) {
                ToolType.HIGHLIGHTER -> 18f
                ToolType.PENCIL -> 5f
                else -> 2.5f + rng.nextFloat() * 3f
            }
            val opacity = when (tool) {
                ToolType.HIGHLIGHTER -> 0.40f
                ToolType.PENCIL -> 0.85f
                else -> 1.0f
            }
            val softness = if (tool == ToolType.PENCIL) 0.65f else 0f
            val color = if (tool == ToolType.HIGHLIGHTER) 0xFFFFEE58.toInt() else palette[i % (palette.size - 1)]
            val pad = StrokePaintHelper.computeBoundsPadding(tool, strokeWidth, softness)

            val stroke = StrokeElement(
                id = UUID.randomUUID().toString(),
                layerId = layerId,
                toolType = tool,
                colorArgb = color,
                widthWorld = strokeWidth,
                opacity = opacity,
                softness = softness,
                adaptiveWidth = false,
                points = pts,
                boundingBox = StrokeElement.computeBounds(pts, pointCount, pad),
            )
            strokesById[stroke.id] = stroke
            spatialGrid.insert(stroke)
            added.add(stroke)
        }

        renderer?.onSceneReloaded()
        if (pageId.isNotEmpty()) {
            engineListener?.onWalEvent(pageId, WalRecord.RestoreStrokes(added))
        }
        invalidate()
        return strokesById.size
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        return touchController.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val activeRenderer = renderer ?: return
        activeRenderer.render(
            canvas = canvas,
            viewWidth = width,
            viewHeight = height,
            viewport = viewport,
            spatialGrid = spatialGrid,
            totalStrokes = strokesById.size,
            activeStroke = activeStroke,
            eraserCursor = eraserCursor,
            backgroundColor = canvasBackgroundColor,
            statsOut = renderStats,
        )
        performanceMonitor?.recordFrameDrawn(
            lastInputEventTimeMs = lastInputEventTimeMs,
            totalStrokes = renderStats.totalStrokes,
            visibleStrokes = renderStats.visibleStrokes,
        )
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        renderer?.release()
        renderer = null
    }

    private fun performEraseAt(screenX: Float, screenY: Float) {
        val worldX = viewport.screenToWorldX(screenX)
        val worldY = viewport.screenToWorldY(screenY)
        val worldRadius = (eraserRadiusPx * density) / viewport.zoom

        spatialGrid.hitTestStrokes(worldX, worldY, worldRadius, eraseHitScratch)
        if (eraseHitScratch.isEmpty()) return

        for (i in 0 until eraseHitScratch.size) {
            val hit = eraseHitScratch[i]
            if (strokesById.remove(hit.id) != null) {
                spatialGrid.remove(hit.id)
                currentEraseRemoved.add(hit)
            }
        }
        renderer?.onStrokesRemoved(eraseHitScratch)
    }

    private fun applyUndoRedoDelta(delta: UndoRedoDelta) {
        if (delta.clearAll) {
            strokesById.clear()
            spatialGrid.clear()
            renderer?.onSceneReloaded()
        } else {
            val removedForTileInvalidation = ArrayList<StrokeElement>(delta.strokeIdsToRemove.size)
            for (id in delta.strokeIdsToRemove) {
                val removed = strokesById.remove(id)
                if (removed != null) {
                    spatialGrid.remove(id)
                    removedForTileInvalidation.add(removed)
                }
            }
            if (removedForTileInvalidation.isNotEmpty()) {
                renderer?.onStrokesRemoved(removedForTileInvalidation)
            }
            for (stroke in delta.strokesToAdd) {
                strokesById[stroke.id] = stroke
                spatialGrid.insert(stroke)
                renderer?.onStrokeCommitted(stroke)
            }
        }
        notifyHistoryChanged()
        if (pageId.isNotEmpty()) {
            engineListener?.onWalEvent(pageId, delta.walRecord)
        }
        invalidate()
    }

    private fun notifyHistoryChanged() {
        engineListener?.onHistoryStateChanged(
            canUndo = undoRedo.canUndo,
            canRedo = undoRedo.canRedo,
        )
    }

    companion object {
        const val LIGHT_CANVAS_BG = 0xFFFAF9F5.toInt()
        const val DARK_CANVAS_BG = 0xFF16181D.toInt()
    }
}
