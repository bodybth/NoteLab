package com.bodybth.notelab.core.engine

import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Viewport transform state:
 *   `screenX = (worldX - viewportX) * zoom`
 *   `screenY = (worldY - viewportY) * zoom`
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
 * Coordinates in [pointBuffer] are stored in page-local anchored world coordinates.
 */
class ActiveStrokeState {
    var isActive: Boolean = false
    var targetPageId: String = ""
    var targetOriginDocX: Float = 0f
    var targetOriginDocY: Float = 0f
    var toolType: ToolType = ToolType.PEN
    var colorArgb: Int = 0xFF1A1C1E.toInt()
    var widthWorld: Float = 3.5f
    var opacity: Float = 1.0f
    var softness: Float = 0f
    var isDarkPaper: Boolean = false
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
 * Renderer abstraction supporting both Infinite Canvas (Phase 1) and Multi-Page PDFs (Phase 2).
 */
interface CanvasRenderer {
    fun renderInfiniteCanvas(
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

    fun renderMultiPageDocument(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        layoutEngine: DocumentLayoutEngine,
        primaryPdfSource: String?,
        pdfTileCache: PdfTileCache?,
        smartDarkMode: Boolean,
        pageGridProvider: (pageId: String) -> SpatialGrid?,
        totalLoadedStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        surroundColor: Int,
        statsOut: RenderStats,
    )

    fun onStrokeCommitted(stroke: StrokeElement)
    fun onStrokesRemoved(strokes: List<StrokeElement>)
    fun onSceneReloaded()
    fun clearCache()
    fun release()
}

/**
 * Phase 1 + Phase 2 Dual-Layer Hardware-Accelerated Renderer:
 * - Infinite Canvas mode: `512×512` static Ink [TileCache] + HW Active Layer.
 * - Multi-Page PDF mode: Viewport-only `512×512` [PdfTileCache] (with optional Smart Dark Mode
 *   inversion + 180° hue-rotation ColorMatrix applied ONLY to PDF background bitmaps) +
 *   expanded margin paper sheets + SpatialGrid-culled per-page strokes + HW Active Layer.
 */
class StandardDualLayerRenderer(
    memoryGovernor: MemoryGovernor,
) : CanvasRenderer {
    private val paintHelper = StrokePaintHelper()
    private val templateRenderer = TemplateRenderer()
    private val tileCache = TileCache(memoryGovernor, paintHelper)

    private val srcRect = Rect(0, 0, TileCache.TILE_SIZE_PX, TileCache.TILE_SIZE_PX)
    private val dstRectF = RectF()
    private val tileDrawPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pdfDarkPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = createSmartDarkColorFilter()
    }

    private val paperLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }
    private val paperDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF1A1C22.toInt()
    }
    private val pageShadowBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = 0x33000000
    }
    private val marginDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f
        color = 0x4464748B
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    private val activePath = Path()
    private val pageStrokePath = Path()
    private val visibleStrokeScratch = ArrayList<StrokeElement>(256)
    private val visiblePagesScratch = ArrayList<LaidOutPage>(16)

    private val eraserFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x26EF5350
    }
    private val eraserStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = 0xCCEF5350.toInt()
    }

    override fun renderInfiniteCanvas(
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

        drawActiveStroke(canvas, viewport, activeStroke, darkPdfMode = false)
        drawEraserCursor(canvas, eraserCursor)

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

    override fun renderMultiPageDocument(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        layoutEngine: DocumentLayoutEngine,
        primaryPdfSource: String?,
        pdfTileCache: PdfTileCache?,
        smartDarkMode: Boolean,
        pageGridProvider: (pageId: String) -> SpatialGrid?,
        totalLoadedStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        surroundColor: Int,
        statsOut: RenderStats,
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return

        pdfTileCache?.beginFrame()
        canvas.drawColor(surroundColor)

        val viewDocLeft = viewport.screenToWorldX(0f)
        val viewDocTop = viewport.screenToWorldY(0f)
        val viewDocRight = viewport.screenToWorldX(viewWidth.toFloat())
        val viewDocBottom = viewport.screenToWorldY(viewHeight.toFloat())

        layoutEngine.queryVisiblePages(
            left = viewDocLeft,
            top = viewDocTop,
            right = viewDocRight,
            bottom = viewDocBottom,
            outList = visiblePagesScratch,
        )

        val lodIndex = TileCache.chooseLodIndex(viewport.zoom)
        val lodScale = TileCache.LOD_SCALES[lodIndex]
        val worldTileSize = PdfTileCache.TILE_SIZE_PX / lodScale
        val pdfPaint = if (smartDarkMode) pdfDarkPaint else tileDrawPaint
        val paperPaint = if (smartDarkMode) paperDarkPaint else paperLightPaint

        var tilesDrawn = 0
        var visibleStrokesDrawn = 0

        for (pIdx in 0 until visiblePagesScratch.size) {
            val lp = visiblePagesScratch[pIdx]
            val page = lp.page

            val sheetLeft = viewport.worldToScreenX(lp.docBounds.left)
            val sheetTop = viewport.worldToScreenY(lp.docBounds.top)
            val sheetRight = viewport.worldToScreenX(lp.docBounds.right)
            val sheetBottom = viewport.worldToScreenY(lp.docBounds.bottom)

            val pdfSource = page.pdfSourcePath ?: primaryPdfSource
            val pdfPageIdx = page.pdfSourcePageIndex
            val isPdfBacked = pdfSource != null && pdfPageIdx != null && pdfTileCache != null
            val pageDarkInkMode = if (isPdfBacked) smartDarkMode else page.paperTint.isDark

            // 1. Draw full page sheet (including expanded margins) in screen coordinates
            if (isPdfBacked) {
                canvas.drawRect(sheetLeft, sheetTop, sheetRight, sheetBottom, paperPaint)
            } else {
                templateRenderer.drawPaperFill(
                    canvas = canvas,
                    left = sheetLeft,
                    top = sheetTop,
                    right = sheetRight,
                    bottom = sheetBottom,
                    paperTint = page.paperTint,
                )
            }
            canvas.drawRect(sheetLeft, sheetTop, sheetRight, sheetBottom, pageShadowBorderPaint)

            // 2. Render page content: PDF tiles for PDF pages, or procedural vector template for Notebook/inserted pages
            if (isPdfBacked) {
                val clipLeft = max(lp.contentDocBounds.left, viewDocLeft)
                val clipTop = max(lp.contentDocBounds.top, viewDocTop)
                val clipRight = min(lp.contentDocBounds.right, viewDocRight)
                val clipBottom = min(lp.contentDocBounds.bottom, viewDocBottom)

                if (clipLeft < clipRight && clipTop < clipBottom) {
                    val localVisLeft = lp.docToLocalX(clipLeft).coerceIn(0f, lp.contentWidth)
                    val localVisTop = lp.docToLocalY(clipTop).coerceIn(0f, lp.contentHeight)
                    val localVisRight = lp.docToLocalX(clipRight).coerceIn(0f, lp.contentWidth)
                    val localVisBottom = lp.docToLocalY(clipBottom).coerceIn(0f, lp.contentHeight)

                    val minTx = floor(localVisLeft / worldTileSize).toInt().coerceAtLeast(0)
                    val maxTx = floor((localVisRight - 0.01f) / worldTileSize).toInt().coerceAtLeast(minTx)
                    val minTy = floor(localVisTop / worldTileSize).toInt().coerceAtLeast(0)
                    val maxTy = floor((localVisBottom - 0.01f) / worldTileSize).toInt().coerceAtLeast(minTy)

                    canvas.save()
                    canvas.clipRect(
                        viewport.worldToScreenX(lp.contentDocBounds.left),
                        viewport.worldToScreenY(lp.contentDocBounds.top),
                        viewport.worldToScreenX(lp.contentDocBounds.right),
                        viewport.worldToScreenY(lp.contentDocBounds.bottom),
                    )
                    for (tx in minTx..maxTx) {
                        val tLocalLeft = tx * worldTileSize
                        val tLocalRight = tLocalLeft + worldTileSize
                        val tScreenLeft = viewport.worldToScreenX(lp.localToDocX(tLocalLeft))
                        val tScreenRight = viewport.worldToScreenX(lp.localToDocX(tLocalRight))
                        for (ty in minTy..maxTy) {
                            val tLocalTop = ty * worldTileSize
                            val tLocalBottom = tLocalTop + worldTileSize
                            val tScreenTop = viewport.worldToScreenY(lp.localToDocY(tLocalTop))
                            val tScreenBottom = viewport.worldToScreenY(lp.localToDocY(tLocalBottom))

                            val tileBmp = pdfTileCache!!.getOrRequestTile(
                                sourceUriOrPath = pdfSource!!,
                                pageId = page.id,
                                pdfPageIndex = pdfPageIdx!!,
                                rotationDegrees = page.rotation,
                                lodIndex = lodIndex,
                                tileX = tx,
                                tileY = ty,
                                srcLeftPt = tLocalLeft,
                                srcTopPt = tLocalTop,
                                srcRightPt = tLocalRight,
                                srcBottomPt = tLocalBottom,
                            )
                            if (tileBmp != null) {
                                dstRectF.set(
                                    tScreenLeft - 0.5f,
                                    tScreenTop - 0.5f,
                                    tScreenRight + 0.5f,
                                    tScreenBottom + 0.5f,
                                )
                                canvas.drawBitmap(tileBmp, srcRect, dstRectF, pdfPaint)
                                tilesDrawn++
                            }
                        }
                    }
                    canvas.restore()
                }
            } else {
                // Procedural vector template drawn directly on hardware canvas (zero bitmap RAM)
                canvas.save()
                canvas.clipRect(
                    viewport.worldToScreenX(lp.contentDocBounds.left),
                    viewport.worldToScreenY(lp.contentDocBounds.top),
                    viewport.worldToScreenX(lp.contentDocBounds.right),
                    viewport.worldToScreenY(lp.contentDocBounds.bottom),
                )
                canvas.scale(viewport.zoom, viewport.zoom)
                canvas.translate(lp.originDocX - viewport.viewportX, lp.originDocY - viewport.viewportY)
                templateRenderer.drawTemplateLinesWorld(
                    canvas = canvas,
                    contentWidth = lp.contentWidth,
                    contentHeight = lp.contentHeight,
                    templateType = page.templateType,
                    paperTint = page.paperTint,
                    spacing = page.templateSpacing,
                    zoom = viewport.zoom,
                )
                canvas.restore()
            }

            // 3. Draw subtle dashed boundary around original page edge if expanded margins exist
            if (page.margins.hasAnyMargin) {
                canvas.drawRect(
                    viewport.worldToScreenX(lp.contentDocBounds.left),
                    viewport.worldToScreenY(lp.contentDocBounds.top),
                    viewport.worldToScreenX(lp.contentDocBounds.right),
                    viewport.worldToScreenY(lp.contentDocBounds.bottom),
                    marginDividerPaint,
                )
            }

            // 4. Draw user ink strokes for this page (culled via SpatialGrid, UNAFFECTED by Smart Dark filter!)
            val pageGrid = pageGridProvider(page.id)
            if (pageGrid != null && pageGrid.size > 0) {
                val qLocalLeft = lp.docToLocalX(max(lp.docBounds.left, viewDocLeft))
                val qLocalTop = lp.docToLocalY(max(lp.docBounds.top, viewDocTop))
                val qLocalRight = lp.docToLocalX(min(lp.docBounds.right, viewDocRight))
                val qLocalBottom = lp.docToLocalY(min(lp.docBounds.bottom, viewDocBottom))

                pageGrid.queryRect(
                    left = qLocalLeft,
                    top = qLocalTop,
                    right = qLocalRight,
                    bottom = qLocalBottom,
                    outStrokes = visibleStrokeScratch,
                )
                if (visibleStrokeScratch.isNotEmpty()) {
                    canvas.save()
                    canvas.clipRect(sheetLeft, sheetTop, sheetRight, sheetBottom)
                    canvas.scale(viewport.zoom, viewport.zoom)
                    canvas.translate(lp.originDocX - viewport.viewportX, lp.originDocY - viewport.viewportY)
                    for (sIdx in 0 until visibleStrokeScratch.size) {
                        val stroke = visibleStrokeScratch[sIdx]
                        StrokeSmoother.buildSmoothPath(stroke.points, stroke.pointCount, pageStrokePath)
                        paintHelper.drawStroke(
                            canvas = canvas,
                            path = pageStrokePath,
                            stroke = stroke,
                            darkPdfMode = pageDarkInkMode,
                        )
                    }
                    canvas.restore()
                    visibleStrokesDrawn += visibleStrokeScratch.size
                }
            }
        }

        // 5. Active Layer: live in-progress stroke directly on HW View Canvas
        drawActiveStroke(canvas, viewport, activeStroke, darkPdfMode = activeStroke.isDarkPaper)
        drawEraserCursor(canvas, eraserCursor)

        statsOut.totalStrokes = totalLoadedStrokes
        statsOut.visibleStrokes = visibleStrokesDrawn + if (activeStroke.isActive) 1 else 0
        statsOut.tilesDrawn = tilesDrawn
    }

    private fun drawActiveStroke(
        canvas: Canvas,
        viewport: ViewportState,
        activeStroke: ActiveStrokeState,
        darkPdfMode: Boolean,
    ) {
        if (!activeStroke.isActive || activeStroke.pointBuffer.pointCount <= 0) return
        StrokeSmoother.buildSmoothPath(
            points = activeStroke.pointBuffer.rawArray,
            pointCount = activeStroke.pointBuffer.pointCount,
            outPath = activePath,
        )
        canvas.save()
        canvas.scale(viewport.zoom, viewport.zoom)
        canvas.translate(
            activeStroke.targetOriginDocX - viewport.viewportX,
            activeStroke.targetOriginDocY - viewport.viewportY,
        )
        paintHelper.drawPathStyled(
            canvas = canvas,
            path = activePath,
            toolType = activeStroke.toolType,
            colorArgb = activeStroke.colorArgb,
            widthWorld = activeStroke.widthWorld,
            opacity = activeStroke.opacity,
            softness = activeStroke.softness,
            darkPdfMode = darkPdfMode,
        )
        canvas.restore()
    }

    private fun drawEraserCursor(canvas: Canvas, eraserCursor: EraserCursorState) {
        if (!eraserCursor.isVisible) return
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

    companion object {
        /**
         * Smart Dark Mode ColorMatrix (applied ONLY to PDF background bitmaps):
         * Combines full RGB inversion with a 180-degree YIQ/hue rotation so white paper turns
         * into comfortable dark charcoal, black text turns crisp off-white, and colored diagrams/photos
         * preserve natural hues!
         */
        fun createSmartDarkColorFilter(): ColorMatrixColorFilter {
            // Invert matrix (slightly softened so white -> dark #1C1E24 instead of harsh #000000)
            val invert = ColorMatrix(
                floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 240f,
                    0f, -0.88f, 0f, 0f, 242f,
                    0f, 0f, -0.88f, 0f, 246f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            // 180-degree hue rotation matrix (exact orthonormal hue flip around luminance axis)
            val hue180 = ColorMatrix(
                floatArrayOf(
                    -0.574f, 1.430f, 0.144f, 0f, 0f,
                    0.426f, 0.430f, 0.144f, 0f, 0f,
                    0.426f, 1.430f, -0.856f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            val combined = ColorMatrix()
            combined.postConcat(invert)
            combined.postConcat(hue180)
            return ColorMatrixColorFilter(combined)
        }
    }
}
