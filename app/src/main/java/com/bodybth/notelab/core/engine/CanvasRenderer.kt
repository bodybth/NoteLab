package com.bodybth.notelab.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.LaserMode
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    var layerOpacity: Float = 1.0f
    val pointBuffer: FloatPointBuffer = FloatPointBuffer(512)
}

/**
 * Active live shape preview state (used by Hold-to-Snap AND the dedicated Shapes tool).
 */
class ActiveShapePreviewState {
    var isActive: Boolean = false
    var targetPageId: String = ""
    var targetOriginDocX: Float = 0f
    var targetOriginDocY: Float = 0f
    var layerOpacity: Float = 1.0f
    var shape: ShapeElement? = null
}

/**
 * Transient Phase 4 overlay bundle drawn on the hardware-accelerated active canvas pass.
 */
class Phase4OverlayState(
    val activeShape: ActiveShapePreviewState = ActiveShapePreviewState(),
    val lasso: LassoController = LassoController(),
    val laser: LaserPointerState = LaserPointerState(),
) {
    var lassoOriginDocX: Float = 0f
    var lassoOriginDocY: Float = 0f
    var lassoDarkPaper: Boolean = false
    var laserColorArgb: Int = 0xFFE53935.toInt()
    var laserMode: LaserMode = LaserMode.TRAIL
    var nowMs: Long = 0L

    // Direct collapsed sticky-note drag preview (drawn in active overlay for 60 FPS movement)
    var draggedStickyNote: com.bodybth.notelab.core.model.StickyNoteElement? = null
    var draggedStickyOriginDocX: Float = 0f
    var draggedStickyOriginDocY: Float = 0f
    var draggedStickyLayerOpacity: Float = 1f

    // Phase 5.2: PDF text selection highlight rects & drag handles (in page-local anchored world coords)
    var pdfTextSelectPageId: String? = null
    var pdfTextSelectOriginDocX: Float = 0f
    var pdfTextSelectOriginDocY: Float = 0f
    var pdfTextSelectRects: List<WorldBounds> = emptyList()
    var pdfTextStartHandleWorld: Pair<Float, Float>? = null
    var pdfTextEndHandleWorld: Pair<Float, Float>? = null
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
    var hasPendingTiles: Boolean = false
}

/**
 * Renderer abstraction supporting Infinite Canvas (Phase 1), Multi-Page PDFs/Notebooks (Phases 2–3),
 * and Pro Drawing Tools + Multi-Layer Compositing (Phase 4–5).
 */
interface CanvasRenderer {
    fun renderInfiniteCanvas(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        spatialGrid: SpatialGrid,
        elementsSnapshotProvider: () -> List<Element>,
        layers: List<Layer>,
        layersVersion: Int,
        totalStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        overlay: Phase4OverlayState,
        hiddenElementIds: Set<String>,
        backgroundColor: Int,
        statsOut: RenderStats,
        computeVisibleCount: Boolean = false,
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
        pageLayersProvider: (pageId: String) -> List<Layer>?,
        totalLoadedStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        overlay: Phase4OverlayState,
        hiddenElementIds: Set<String>,
        surroundColor: Int,
        statsOut: RenderStats,
    )

    fun onStrokeCommitted(stroke: StrokeElement) = onElementCommitted(stroke)
    fun onStrokesRemoved(strokes: List<StrokeElement>) = onElementsRemoved(strokes)
    fun onElementCommitted(element: Element)
    fun onElementsRemoved(elements: List<Element>)
    fun invalidateWorldBounds(bounds: WorldBounds)
    fun onSceneReloaded()
    fun clearCache()
    fun release()
}

/**
 * Dual-Layer Hardware-Accelerated Renderer:
 * - Infinite Canvas mode: single async `512×512` [TileCache] compositing all visible layers on a
 *   dedicated background worker thread + HW Active Layer (strictly `< 4ms` UI-thread `onDraw()`).
 * - Multi-Page PDF / Notebook mode: Viewport-only [PdfTileCache] or procedural vector templates +
 *   multi-layer SpatialGrid-culled elements + HW Active Layer & Phase 4 transient overlays.
 */
class StandardDualLayerRenderer(
    memoryGovernor: MemoryGovernor,
    imageBitmapCache: ImageBitmapCache? = null,
    onTileReady: () -> Unit = {},
) : CanvasRenderer {
    val paintHelper = StrokePaintHelper(imageBitmapCache)
    val templateRenderer = TemplateRenderer()
    private val tileCache = TileCache(memoryGovernor, imageBitmapCache, onTileReady)

    private var sceneGeneration: Long = 1L
    private var snapshotDirty: Boolean = true
    private var lastSnapshotBg: Int = 0
    private var lastSnapshotLayersVersion: Int = -1
    private var lastSnapshotHiddenIds: Set<String> = emptySet()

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
    private val pageElementPath = Path()
    private val lassoPath = Path()
    private val visibleElementScratch = ArrayList<Element>(256)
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

    private val lassoLoopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = 0xFF2563EB.toInt()
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val lassoLoopFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x1A2563EB
    }
    private val lassoBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = 0xFF2563EB.toInt()
        pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
    }
    private val lassoHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }
    private val lassoHandleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = 0xFF2563EB.toInt()
    }

    private val laserGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val laserCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val laserDotGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val laserDotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pdfSelectFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x552563EB
    }
    private val pdfSelectHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF2563EB.toInt()
    }

    override fun renderInfiniteCanvas(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        spatialGrid: SpatialGrid,
        elementsSnapshotProvider: () -> List<Element>,
        layers: List<Layer>,
        layersVersion: Int,
        totalStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        overlay: Phase4OverlayState,
        hiddenElementIds: Set<String>,
        backgroundColor: Int,
        statsOut: RenderStats,
        computeVisibleCount: Boolean,
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return

        tileCache.beginFrame()
        canvas.drawColor(backgroundColor)

        if (
            snapshotDirty ||
            lastSnapshotBg != backgroundColor ||
            lastSnapshotLayersVersion != layersVersion ||
            lastSnapshotHiddenIds != hiddenElementIds
        ) {
            if (!snapshotDirty) {
                sceneGeneration++
            }
            val hiddenCopy = if (hiddenElementIds.isEmpty()) emptySet() else HashSet(hiddenElementIds)
            tileCache.publishSceneSnapshot(
                TileSceneSnapshot(
                    generation = sceneGeneration,
                    elements = elementsSnapshotProvider(),
                    layers = ArrayList(layers),
                    hiddenElementIds = hiddenCopy,
                    backgroundColor = backgroundColor,
                    layersVersion = layersVersion,
                ),
            )
            snapshotDirty = false
            lastSnapshotBg = backgroundColor
            lastSnapshotLayersVersion = layersVersion
            lastSnapshotHiddenIds = hiddenCopy
        }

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
        val centerTx = ((worldLeft + worldRight) * 0.5f) / worldTileSize
        val centerTy = ((worldTop + worldBottom) * 0.5f) / worldTileSize

        // Cancel stale off-screen and outdated-LOD background tile jobs immediately
        tileCache.updateViewport(
            lodIndex = lodIndex,
            minTx = minTx,
            maxTx = maxTx,
            minTy = minTy,
            maxTy = maxTy,
            centerTx = centerTx,
            centerTy = centerTy,
        )

        var tilesDrawn = 0
        var hasPendingTiles = false

        // ZERO stroke iteration on UI thread: ONLY blit cached/fallback bitmaps and enqueue async work.
        for (tx in minTx..maxTx) {
            val tWorldLeft = tx * worldTileSize
            val tScreenLeft = viewport.worldToScreenX(tWorldLeft)
            val tScreenRight = viewport.worldToScreenX(tWorldLeft + worldTileSize)
            for (ty in minTy..maxTy) {
                val tWorldTop = ty * worldTileSize
                val tScreenTop = viewport.worldToScreenY(tWorldTop)
                val tScreenBottom = viewport.worldToScreenY(tWorldTop + worldTileSize)

                dstRectF.set(
                    tScreenLeft - 0.5f,
                    tScreenTop - 0.5f,
                    tScreenRight + 0.5f,
                    tScreenBottom + 0.5f,
                )

                val lookup = tileCache.getCachedTileForDraw(
                    lodIndex = lodIndex,
                    tileX = tx,
                    tileY = ty,
                    backgroundColor = backgroundColor,
                    layersVersion = layersVersion,
                    generation = sceneGeneration,
                )
                if (lookup != null) {
                    canvas.drawBitmap(lookup.bitmap, srcRect, dstRectF, tileDrawPaint)
                    tilesDrawn++
                    if (!lookup.isFresh) {
                        tileCache.requestTileAsync(lodIndex, tx, ty, centerTx, centerTy, sceneGeneration)
                        hasPendingTiles = true
                    }
                } else {
                    val fallback = tileCache.findCoarserFallbackTile(
                        lodIndex = lodIndex,
                        tileX = tx,
                        tileY = ty,
                        backgroundColor = backgroundColor,
                    )
                    if (fallback != null) {
                        canvas.drawBitmap(fallback.bitmap, fallback.srcRect, dstRectF, tileDrawPaint)
                    }
                    tileCache.requestTileAsync(lodIndex, tx, ty, centerTx, centerTy, sceneGeneration)
                    hasPendingTiles = true
                }
            }
        }

        drawActiveStroke(canvas, viewport, activeStroke, darkPdfMode = false)
        drawActiveShapePreview(canvas, viewport, overlay.activeShape)
        drawDraggedStickyOverlay(canvas, viewport, overlay)
        drawLassoOverlay(canvas, viewport, overlay)
        drawLaserOverlay(canvas, viewport, overlay)
        drawEraserCursor(canvas, eraserCursor)

        statsOut.totalStrokes = totalStrokes
        statsOut.tilesDrawn = tilesDrawn
        statsOut.hasPendingTiles = hasPendingTiles
        if (computeVisibleCount) {
            spatialGrid.queryRectElements(
                left = worldLeft,
                top = worldTop,
                right = worldRight,
                bottom = worldBottom,
                outElements = visibleElementScratch,
            )
            statsOut.visibleStrokes = visibleElementScratch.size + if (activeStroke.isActive || overlay.activeShape.isActive) 1 else 0
        } else {
            statsOut.visibleStrokes = if (activeStroke.isActive || overlay.activeShape.isActive) 1 else 0
        }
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
        pageLayersProvider: (pageId: String) -> List<Layer>?,
        totalLoadedStrokes: Int,
        activeStroke: ActiveStrokeState,
        eraserCursor: EraserCursorState,
        overlay: Phase4OverlayState,
        hiddenElementIds: Set<String>,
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
        var visibleElementsDrawn = 0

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

            // 1. Draw full page sheet (including expanded margins)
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

            // 2. Render PDF tiles or procedural vector template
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

            // 4. Draw user ink strokes & shapes across visible layers in ascending orderIndex
            val pageGrid = pageGridProvider(page.id)
            if (pageGrid != null && pageGrid.size > 0) {
                val qLocalLeft = lp.docToLocalX(max(lp.docBounds.left, viewDocLeft))
                val qLocalTop = lp.docToLocalY(max(lp.docBounds.top, viewDocTop))
                val qLocalRight = lp.docToLocalX(min(lp.docBounds.right, viewDocRight))
                val qLocalBottom = lp.docToLocalY(min(lp.docBounds.bottom, viewDocBottom))

                pageGrid.queryRectElements(
                    left = qLocalLeft,
                    top = qLocalTop,
                    right = qLocalRight,
                    bottom = qLocalBottom,
                    outElements = visibleElementScratch,
                )
                if (visibleElementScratch.isNotEmpty()) {
                    val pageLayers = pageLayersProvider(page.id).orEmpty()
                    canvas.save()
                    canvas.clipRect(sheetLeft, sheetTop, sheetRight, sheetBottom)
                    canvas.scale(viewport.zoom, viewport.zoom)
                    canvas.translate(lp.originDocX - viewport.viewportX, lp.originDocY - viewport.viewportY)

                    if (pageLayers.size <= 1) {
                        val singleLayer = pageLayers.firstOrNull()
                        if (singleLayer == null || singleLayer.isVisible) {
                            val layerAlpha = singleLayer?.opacity ?: 1f
                            for (eIdx in 0 until visibleElementScratch.size) {
                                val el = visibleElementScratch[eIdx]
                                if (hiddenElementIds.isNotEmpty() && el.id in hiddenElementIds) continue
                                paintHelper.drawElement(canvas, el, pageElementPath, pageDarkInkMode, layerAlpha, viewport.zoom)
                                visibleElementsDrawn++
                            }
                        }
                    } else {
                        for (lIdx in pageLayers.indices) {
                            val layer = pageLayers[lIdx]
                            if (!layer.isVisible) continue
                            val lid = layer.id
                            val layerAlpha = layer.opacity
                            for (eIdx in 0 until visibleElementScratch.size) {
                                val el = visibleElementScratch[eIdx]
                                if (el.layerId != lid) continue
                                if (hiddenElementIds.isNotEmpty() && el.id in hiddenElementIds) continue
                                paintHelper.drawElement(canvas, el, pageElementPath, pageDarkInkMode, layerAlpha, viewport.zoom)
                                visibleElementsDrawn++
                            }
                        }
                    }
                    canvas.restore()
                }
            }
        }

        // 5. Active Layer & Phase 4–5 transient overlays
        drawPdfTextSelectionOverlay(canvas, viewport, overlay)
        drawActiveStroke(canvas, viewport, activeStroke, darkPdfMode = activeStroke.isDarkPaper)
        drawActiveShapePreview(canvas, viewport, overlay.activeShape)
        drawDraggedStickyOverlay(canvas, viewport, overlay)
        drawLassoOverlay(canvas, viewport, overlay)
        drawLaserOverlay(canvas, viewport, overlay)
        drawEraserCursor(canvas, eraserCursor)

        statsOut.totalStrokes = totalLoadedStrokes
        statsOut.visibleStrokes = visibleElementsDrawn + if (activeStroke.isActive || overlay.activeShape.isActive) 1 else 0
        statsOut.tilesDrawn = tilesDrawn
        statsOut.hasPendingTiles = false
    }

    internal fun drawActiveStrokeDirect(
        canvas: Canvas,
        viewport: ViewportState,
        activeStroke: ActiveStrokeState,
        darkPdfMode: Boolean,
    ) = drawActiveStroke(canvas, viewport, activeStroke, darkPdfMode)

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
            opacity = activeStroke.opacity * activeStroke.layerOpacity,
            softness = activeStroke.softness,
            darkPdfMode = darkPdfMode,
        )
        canvas.restore()
    }

    private fun drawActiveShapePreview(
        canvas: Canvas,
        viewport: ViewportState,
        preview: ActiveShapePreviewState,
    ) {
        val shape = preview.shape
        if (!preview.isActive || shape == null) return
        canvas.save()
        canvas.scale(viewport.zoom, viewport.zoom)
        canvas.translate(
            preview.targetOriginDocX - viewport.viewportX,
            preview.targetOriginDocY - viewport.viewportY,
        )
        paintHelper.drawShape(canvas, shape, preview.layerOpacity)
        canvas.restore()
    }

    private fun drawLassoOverlay(
        canvas: Canvas,
        viewport: ViewportState,
        overlay: Phase4OverlayState,
    ) {
        val lasso = overlay.lasso
        // 1. Freehand dashed loop while drawing
        if (lasso.isDrawingLoop && lasso.loopPointCount >= 2) {
            lassoPath.reset()
            val x0 = viewport.worldToScreenX(overlay.lassoOriginDocX + lasso.loopPoints[0])
            val y0 = viewport.worldToScreenY(overlay.lassoOriginDocY + lasso.loopPoints[1])
            lassoPath.moveTo(x0, y0)
            for (i in 1 until lasso.loopPointCount) {
                val sx = viewport.worldToScreenX(overlay.lassoOriginDocX + lasso.loopPoints[i * 2])
                val sy = viewport.worldToScreenY(overlay.lassoOriginDocY + lasso.loopPoints[i * 2 + 1])
                lassoPath.lineTo(sx, sy)
            }
            lassoPath.close()
            canvas.drawPath(lassoPath, lassoLoopFillPaint)
            canvas.drawPath(lassoPath, lassoLoopPaint)
            return
        }

        if (!lasso.hasSelection) return

        // 2. During live transform drag, render transformed elements smoothly via canvas matrix (zero alloc)
        if (lasso.isTransforming || lasso.hasPendingTransform()) {
            canvas.save()
            canvas.scale(viewport.zoom, viewport.zoom)
            canvas.translate(
                overlay.lassoOriginDocX - viewport.viewportX,
                overlay.lassoOriginDocY - viewport.viewportY,
            )
            val pivotX = lasso.baseBounds.centerX
            val pivotY = lasso.baseBounds.centerY
            canvas.translate(pivotX + lasso.translateX, pivotY + lasso.translateY)
            if (lasso.rotationRad != 0f) {
                canvas.rotate(Math.toDegrees(lasso.rotationRad.toDouble()).toFloat())
            }
            if (lasso.scale != 1f) {
                canvas.scale(lasso.scale, lasso.scale)
            }
            canvas.translate(-pivotX, -pivotY)
            for (el in lasso.originalElements) {
                paintHelper.drawElement(canvas, el, pageElementPath, overlay.lassoDarkPaper, 1f)
            }
            canvas.restore()
        }

        // 3. Draw selection bounding box + 4 corner scale handles + top rotation knob
        val b = lasso.currentBounds
        val sLeft = viewport.worldToScreenX(overlay.lassoOriginDocX + b.left)
        val sTop = viewport.worldToScreenY(overlay.lassoOriginDocY + b.top)
        val sRight = viewport.worldToScreenX(overlay.lassoOriginDocX + b.right)
        val sBottom = viewport.worldToScreenY(overlay.lassoOriginDocY + b.bottom)
        val sCenterX = (sLeft + sRight) * 0.5f
        val sCenterY = (sTop + sBottom) * 0.5f

        canvas.save()
        if (lasso.rotationRad != 0f) {
            canvas.rotate(Math.toDegrees(lasso.rotationRad.toDouble()).toFloat(), sCenterX, sCenterY)
        }
        canvas.drawRect(sLeft, sTop, sRight, sBottom, lassoBoxPaint)

        val handleR = 11f
        val rotStemY = sTop - 36f
        canvas.drawLine(sCenterX, sTop, sCenterX, rotStemY, lassoHandleStrokePaint)
        canvas.drawCircle(sCenterX, rotStemY, handleR, lassoHandleFillPaint)
        canvas.drawCircle(sCenterX, rotStemY, handleR, lassoHandleStrokePaint)

        drawCornerHandle(canvas, sLeft, sTop, handleR)
        drawCornerHandle(canvas, sRight, sTop, handleR)
        drawCornerHandle(canvas, sLeft, sBottom, handleR)
        drawCornerHandle(canvas, sRight, sBottom, handleR)
        canvas.restore()
    }

    private fun drawCornerHandle(canvas: Canvas, x: Float, y: Float, r: Float) {
        canvas.drawCircle(x, y, r, lassoHandleFillPaint)
        canvas.drawCircle(x, y, r, lassoHandleStrokePaint)
    }

    private fun drawLaserOverlay(
        canvas: Canvas,
        viewport: ViewportState,
        overlay: Phase4OverlayState,
    ) {
        val laser = overlay.laser
        val now = overlay.nowMs
        val baseRgb = overlay.laserColorArgb and 0x00FFFFFF

        if (overlay.laserMode == LaserMode.TRAIL && laser.trailCount >= 2) {
            val dur = laser.trailDurationMs.toFloat().coerceAtLeast(1f)
            for (i in 1 until laser.trailCount) {
                if (laser.isBreak(i)) continue
                val age = (now - laser.pointTime(i)).coerceAtLeast(0L)
                val life = (1f - age / dur).coerceIn(0f, 1f)
                if (life <= 0.01f) continue

                val x0 = viewport.worldToScreenX(laser.pointX(i - 1))
                val y0 = viewport.worldToScreenY(laser.pointY(i - 1))
                val x1 = viewport.worldToScreenX(laser.pointX(i))
                val y1 = viewport.worldToScreenY(laser.pointY(i))

                val glowAlpha = (life * 0.45f * 255f).roundToInt().coerceIn(0, 255)
                laserGlowPaint.color = baseRgb or (glowAlpha shl 24)
                laserGlowPaint.strokeWidth = 14f * (0.4f + 0.6f * life)
                canvas.drawLine(x0, y0, x1, y1, laserGlowPaint)

                val coreAlpha = (life * 0.95f * 255f).roundToInt().coerceIn(0, 255)
                laserCorePaint.color = 0x00FFFFFF or (coreAlpha shl 24)
                laserCorePaint.strokeWidth = 5f * (0.4f + 0.6f * life)
                canvas.drawLine(x0, y0, x1, y1, laserCorePaint)
            }
        }

        if (laser.isDotActive) {
            val sx = viewport.worldToScreenX(laser.dotX)
            val sy = viewport.worldToScreenY(laser.dotY)
            laserDotGlowPaint.color = baseRgb or (0x55 shl 24)
            canvas.drawCircle(sx, sy, 22f, laserDotGlowPaint)
            laserDotGlowPaint.color = baseRgb or (0xBB shl 24)
            canvas.drawCircle(sx, sy, 11f, laserDotGlowPaint)
            laserDotCorePaint.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(sx, sy, 5.5f, laserDotCorePaint)
        }
    }

    private fun drawDraggedStickyOverlay(
        canvas: Canvas,
        viewport: ViewportState,
        overlay: Phase4OverlayState,
    ) {
        val note = overlay.draggedStickyNote ?: return
        canvas.save()
        canvas.scale(viewport.zoom, viewport.zoom)
        canvas.translate(
            overlay.draggedStickyOriginDocX - viewport.viewportX,
            overlay.draggedStickyOriginDocY - viewport.viewportY,
        )
        paintHelper.drawElement(
            canvas = canvas,
            element = note,
            reusablePath = activePath,
            darkPdfMode = false,
            layerOpacity = overlay.draggedStickyLayerOpacity,
            renderScale = viewport.zoom,
        )
        canvas.restore()
    }

    private fun drawPdfTextSelectionOverlay(
        canvas: Canvas,
        viewport: ViewportState,
        overlay: Phase4OverlayState,
    ) {
        val rects = overlay.pdfTextSelectRects
        if (rects.isEmpty()) return
        val ox = overlay.pdfTextSelectOriginDocX
        val oy = overlay.pdfTextSelectOriginDocY
        for (i in rects.indices) {
            val r = rects[i]
            val sl = viewport.worldToScreenX(ox + r.left)
            val st = viewport.worldToScreenY(oy + r.top)
            val sr = viewport.worldToScreenX(ox + r.right)
            val sb = viewport.worldToScreenY(oy + r.bottom)
            canvas.drawRoundRect(sl, st, sr, sb, 4f, 4f, pdfSelectFillPaint)
        }
        overlay.pdfTextStartHandleWorld?.let { (wx, wy) ->
            val sx = viewport.worldToScreenX(ox + wx)
            val sy = viewport.worldToScreenY(oy + wy)
            canvas.drawCircle(sx, sy, 9f, pdfSelectHandlePaint)
            canvas.drawCircle(sx, sy, 4f, lassoHandleFillPaint)
        }
        overlay.pdfTextEndHandleWorld?.let { (wx, wy) ->
            val sx = viewport.worldToScreenX(ox + wx)
            val sy = viewport.worldToScreenY(oy + wy)
            canvas.drawCircle(sx, sy, 9f, pdfSelectHandlePaint)
            canvas.drawCircle(sx, sy, 4f, lassoHandleFillPaint)
        }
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

    /**
     * Generates a lightweight `96×96` preview bitmap for a single [Layer] while the Layers Panel
     * is open. Caller MUST call `bitmap.recycle()` when the panel closes to keep RAM at zero.
     */
    fun renderLayerThumbnail(
        layer: Layer,
        elements: Collection<Element>,
        pageBounds: WorldBounds?,
        sizePx: Int = 96,
        darkBg: Boolean = false,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if (darkBg) 0xFF1F232B.toInt() else 0xFFFFFFFF.toInt())

        val layerElements = elements.filter { it.layerId == layer.id }
        if (layerElements.isEmpty()) return bmp

        val contentBounds = pageBounds ?: WorldBounds.unionAll(layerElements.map { it.boundingBox })
        val bw = contentBounds.width.coerceAtLeast(10f)
        val bh = contentBounds.height.coerceAtLeast(10f)
        val pad = 6f
        val avail = (sizePx - pad * 2f).coerceAtLeast(8f)
        val scale = min(avail / bw, avail / bh)
        val offsetX = pad + (avail - bw * scale) * 0.5f - contentBounds.left * scale
        val offsetY = pad + (avail - bh * scale) * 0.5f - contentBounds.top * scale

        c.save()
        c.translate(offsetX, offsetY)
        c.scale(scale, scale)
        val tmpPath = Path()
        for (el in layerElements) {
            paintHelper.drawElement(c, el, tmpPath, darkPdfMode = darkBg, layerOpacity = layer.opacity)
        }
        c.restore()
        return bmp
    }

    override fun onElementCommitted(element: Element) {
        sceneGeneration++
        snapshotDirty = true
        tileCache.invalidateWorldBounds(element.boundingBox)
    }

    override fun onElementsRemoved(elements: List<Element>) {
        if (elements.isEmpty()) return
        sceneGeneration++
        snapshotDirty = true
        for (i in elements.indices) {
            tileCache.invalidateWorldBounds(elements[i].boundingBox)
        }
    }

    override fun invalidateWorldBounds(bounds: WorldBounds) {
        sceneGeneration++
        snapshotDirty = true
        tileCache.invalidateWorldBounds(bounds)
    }

    override fun onSceneReloaded() {
        sceneGeneration++
        snapshotDirty = true
        tileCache.clearAll()
    }

    override fun clearCache() {
        sceneGeneration++
        snapshotDirty = true
        tileCache.clearAll()
    }

    override fun release() {
        tileCache.release()
    }

    companion object {
        fun createSmartDarkColorFilter(): ColorMatrixColorFilter {
            val invert = ColorMatrix(
                floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 240f,
                    0f, -0.88f, 0f, 0f, 242f,
                    0f, 0f, -0.88f, 0f, 246f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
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
