package com.bodybth.notelab.core.engine

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.floor

/**
 * Viewport transform state:
 *   `screenX = (worldX - viewportX) * zoom`
 *   `screenY = (worldY - viewportY) * zoom`
 * Where `(viewportX, viewportY)` is the world coordinate at screen top-left `(0, 0)`.
 */
class ViewportState(
    var viewportX: Float = -200f,
    var viewportY: Float = -200f,
    var zoom: Float = 1.0f,
) {
    fun screenToWorldX(screenX: Float): Float = viewportX + screenX / zoom
    fun screenToWorldY(screenY: Float): Float = viewportY + screenY / zoom

    fun worldToScreenX(worldX: Float): Float = (worldX - viewportX) * zoom
    fun worldToScreenY(worldY: Float): Float = (worldY - viewportY) * zoom
}

/**
 * Active in-progress stroke state owned and reused by [NoteCanvasView] (zero allocation).
 */
class ActiveStrokeState {
    var isActive: Boolean = false
    var toolType: ToolType = ToolType.PEN
    var colorArgb: Int = 0xFF1A1C1E.toInt()
    var widthWorld: Float = 3.5f
    var opacity: Float = 1.0f
    var softness: Float = 0f
    val pointBuffer: FloatPointBuffer = FloatPointBuffer(512)
}

class EraserCursorState {
    var isVisible: Boolean = false
    var screenX: Float = 0f
    var screenY: Float = 0f
    var radiusScreenPx: Float = 18f
}

class RenderStats {
    var totalStrokes: Int = 0
    var visibleStrokes: Int = 0
    var tilesDrawn: Int = 0
}

/**
 * Renderer abstraction allowing [StandardDualLayerRenderer] in Phase 1 and an optional
 * `FrontBufferedRenderer` toggle in Phase 6 without refactoring [NoteCanvasView].
 */
interface CanvasRenderer {
    fun render(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        spatialGrid: SpatialGrid,
        totalStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        backgroundColor: Int,
        statsOut: RenderStats,
    )

    fun onStrokeCommitted(stroke: StrokeElement)
    fun onStrokesRemoved(strokes: List<StrokeElement>)
    fun onSceneReloaded()
    fun clearCache()
    fun release()
}

/**
 * Phase 1 Dual-Layer Hardware-Accelerated Renderer:
 * - Static Layer: `512×512` tiled offscreen [TileCache] with dirty-tile invalidation.
 * - Active Layer: Draws the live in-progress stroke directly on the hardware-accelerated View Canvas
 *   for minimal input-to-draw latency.
 */
class StandardDualLayerRenderer(
    memoryGovernor: MemoryGovernor,
) : CanvasRenderer {
    private val paintHelper = StrokePaintHelper()
    private val tileCache = TileCache(memoryGovernor, paintHelper)

    private val srcRect = Rect(0, 0, TileCache.TILE_SIZE_PX, TileCache.TILE_SIZE_PX)
    private val dstRectF = RectF()
    private val tileDrawPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val activePath = Path()
    private val visibleStrokeScratch = ArrayList<StrokeElement>(256)

    private val eraserFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x26EF5350
    }
    private val eraserStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = 0xCCEF5350.toInt()
    }

    override fun render(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        spatialGrid: SpatialGrid,
        totalStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        backgroundColor: Int,
        statsOut: RenderStats,
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return

        tileCache.beginFrame()
        canvas.drawColor(backgroundColor)

        val worldLeft = viewport.screenToWorldX(0f)
        val worldTop = viewport.screenToWorldY(0f)
        val worldRight = viewport.screenToWorldX(viewWidth.toFloat())
        val worldBottom = viewport.screenToWorldY(viewHeight.toFloat())

        val lodIndex = TileCache.chooseLodIndex(viewport.zoom)
        val lodScale = TileCache.LOD_SCALES[lodIndex]
        val worldTileSize = TileCache.TILE_SIZE_PX / lodScale

        val minTx = floor(worldLeft / worldTileSize).toInt()
        val maxTx = floor(worldRight / worldTileSize).toInt()
        val minTy = floor(worldTop / worldTileSize).toInt()
        val maxTy = floor(worldBottom / worldTileSize).toInt()

        var tilesDrawn = 0
        for (tx in minTx..maxTx) {
            val tWorldLeft = tx * worldTileSize
            val tScreenLeft = viewport.worldToScreenX(tWorldLeft)
            val tScreenRight = viewport.worldToScreenX(tWorldLeft + worldTileSize)
            for (ty in minTy..maxTy) {
                val tWorldTop = ty * worldTileSize
                val tScreenTop = viewport.worldToScreenY(tWorldTop)
                val tScreenBottom = viewport.worldToScreenY(tWorldTop + worldTileSize)

                val tileBitmap = tileCache.getOrRenderTile(
                    lodIndex = lodIndex,
                    tileX = tx,
                    tileY = ty,
                    backgroundColor = backgroundColor,
                    spatialGrid = spatialGrid,
                )
                // Expand destination by 0.5px to avoid fractional hairline seams between tiles.
                dstRectF.set(
                    tScreenLeft - 0.5f,
                    tScreenTop - 0.5f,
                    tScreenRight + 0.5f,
                    tScreenBottom + 0.5f,
                )
                canvas.drawBitmap(tileBitmap, srcRect, dstRectF, tileDrawPaint)
                tilesDrawn++
            }
        }

        // Active Layer: draw in-progress stroke directly on HW View Canvas
        if (activeStroke.isActive && activeStroke.pointBuffer.pointCount > 0) {
            StrokeSmoother.buildSmoothPath(
                points = activeStroke.pointBuffer.rawArray,
                pointCount = activeStroke.pointBuffer.pointCount,
                outPath = activePath,
            )
            canvas.save()
            canvas.scale(viewport.zoom, viewport.zoom)
            canvas.translate(-viewport.viewportX, -viewport.viewportY)
            paintHelper.drawPathStyled(
                canvas = canvas,
                path = activePath,
                toolType = activeStroke.toolType,
                colorArgb = activeStroke.colorArgb,
                widthWorld = activeStroke.widthWorld,
                opacity = activeStroke.opacity,
                softness = activeStroke.softness,
            )
            canvas.restore()
        }

        // Eraser visual cursor
        if (eraserCursor.isVisible) {
            canvas.drawCircle(
                eraserCursor.screenX,
                eraserCursor.screenY,
                eraserCursor.radiusScreenPx,
                eraserFillPaint,
            )
            canvas.drawCircle(
                eraserCursor.screenX,
                eraserCursor.screenY,
                eraserCursor.radiusScreenPx,
                eraserStrokePaint,
            )
        }

        // Compute visible culled stroke count cheaply via SpatialGrid for PerformanceMonitor
        spatialGrid.queryRect(
            left = worldLeft,
            top = worldTop,
            right = worldRight,
            bottom = worldBottom,
            outStrokes = visibleStrokeScratch,
        )
        statsOut.totalStrokes = totalStrokes
        statsOut.visibleStrokes = visibleStrokeScratch.size + if (activeStroke.isActive) 1 else 0
        statsOut.tilesDrawn = tilesDrawn
    }

    override fun onStrokeCommitted(stroke: StrokeElement) {
        tileCache.invalidateWorldBounds(stroke.boundingBox)
    }

    override fun onStrokesRemoved(strokes: List<StrokeElement>) {
        for (i in strokes.indices) {
            tileCache.invalidateWorldBounds(strokes[i].boundingBox)
        }
    }

    override fun onSceneReloaded() {
        tileCache.clear()
    }

    override fun clearCache() {
        tileCache.clear()
    }

    override fun release() {
        tileCache.release()
    }
}
