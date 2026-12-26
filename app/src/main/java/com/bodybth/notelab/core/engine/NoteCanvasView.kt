package com.bodybth.notelab.core.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.PdfDocumentController
import com.bodybth.notelab.core.storage.PageStorageManager
import com.bodybth.notelab.core.storage.WalRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated custom Android [View] hosting NoteLab's unified Infinite Canvas (Phase 1)
 * AND Multi-Page PDF Annotation Engine (Phase 2).
 *
 * CRITICAL ARCHITECTURE RULES:
 * - Zero Compose recomposition during `ACTION_MOVE`.
 * - Zero heap allocations on the `ACTION_MOVE` hot path.
 * - Lazy per-page ink store (capped LRU window) so 150+ page PDFs stay comfortably within Tab A7 RAM.
 * - Every stroke is stored in page-local coordinates anchored permanently to `(0, 0)` of that page's
 *   original PDF content, so expanding margins NEVER shifts existing strokes.
 */
class NoteCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface EngineListener {
        fun onWalEvent(pageId: String, record: WalRecord)
        fun onHistoryStateChanged(canUndo: Boolean, canRedo: Boolean)
        fun onViewportCommitted(pageIndex: Int, viewportX: Float, viewportY: Float, zoom: Float)
        fun onActivePageChanged(pageIndex: Int, pageId: String)
        fun onPdfSourceMissing(sourceUriOrPath: String)
        fun onAutoAppendNewPage() {}
    }

    private class PageInkEntry(
        val pageId: String,
        var layers: List<Layer>,
        val strokesById: LinkedHashMap<String, StrokeElement> = LinkedHashMap(128),
        val spatialGrid: SpatialGrid = SpatialGrid(cellSize = 256f),
    ) {
        fun toSnapshot(): PageSnapshot = PageSnapshot(
            pageId = pageId,
            layers = layers.ifEmpty { listOf(Layer.createDefault(pageId)) },
            elements = strokesById.values.toList(),
        )
    }

    private data class PageHistoryEntry(
        val pageId: String,
        val action: CanvasAction,
    )

    private var renderer: CanvasRenderer? = null
    private var pdfTileCache: PdfTileCache? = null
    private var pdfController: PdfDocumentController? = null
    private var pageStorage: PageStorageManager? = null
    private var performanceMonitor: PerformanceMonitor? = null
    private var engineListener: EngineListener? = null
    private var viewScope: CoroutineScope? = null

    private var isMultiPageMode: Boolean = false
    private var isNotebookMode: Boolean = false
    private var primaryPdfSource: String? = null
    private var smartDarkMode: Boolean = false
    private var freeMovementOfPaper: Boolean = false
    private var slideToAddNewPage: Boolean = true
    private var autoAddPageAtBottom: Boolean = true
    private var autoAddedFromPageId: String? = null
    private var pullToAddOverscrollPx: Float = 0f

    private val pullPillBgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    private val pullPillTextPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = android.graphics.Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val pullPillRect = android.graphics.RectF()

    // Infinite Canvas (Phase 1 single-page fast path)
    private var infinitePageId: String = ""
    private var infiniteLayers: List<Layer> = emptyList()
    private val infiniteStrokesById = LinkedHashMap<String, StrokeElement>(512)
    private val infiniteSpatialGrid = SpatialGrid(cellSize = 256f)
    private val infiniteUndoRedo = UndoRedoManager(maxHistory = 150)

    // Multi-Page PDF (Phase 2 lazy per-page ink LRU + document-level undo/redo)
    private val layoutEngine = DocumentLayoutEngine()
    private val pageInkCache = LinkedHashMap<String, PageInkEntry>(20, 0.75f, true)
    private val loadingPageIds = HashSet<String>()
    private val multiPageUndoStack = ArrayDeque<PageHistoryEntry>(150)
    private val multiPageRedoStack = ArrayDeque<PageHistoryEntry>(150)
    private var currentActivePageIndex: Int = 0
    private var pendingJumpPageIndex: Int? = null
    private var hasReportedMissingSource: Boolean = false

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
    private var currentErasePageId: String = ""

    private var currentBrush: BrushConfig = UserSettings().penConfig
    private var activeTool: ToolType = ToolType.PEN
    private var eraserRadiusPx: Float = 18f
    private var minZoom: Float = 0.25f
    private var maxZoom: Float = 8.0f
    private var canvasBackgroundColor: Int = LIGHT_CANVAS_BG
    private var lastInputEventTimeMs: Long = 0L

    // Inertial fling scroller
    private val scroller = OverScroller(context)
    private var lastFlingX: Int = 0
    private var lastFlingY: Int = 0

    private val touchController = TouchInputController(
        object : TouchInputController.Callbacks {
            override fun onTouchStartStopFling() {
                if (!scroller.isFinished) {
                    scroller.forceFinished(true)
                }
            }

            override fun onStrokeBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                smoother.reset()
                smoother.shouldAcceptScreenPoint(screenX, screenY)

                val docX = viewport.screenToWorldX(screenX)
                val docY = viewport.screenToWorldY(screenY)

                val targetPageId: String
                val originX: Float
                val originY: Float
                val isDarkPaper: Boolean

                if (isMultiPageMode) {
                    val lp = layoutEngine.findTargetPageForPoint(docX, docY) ?: return
                    targetPageId = lp.page.id
                    originX = lp.originDocX
                    originY = lp.originDocY
                    isDarkPaper = if (lp.page.isPdfPage) smartDarkMode else lp.page.paperTint.isDark
                    ensurePageInkLoaded(targetPageId)
                    updateCurrentPageIndexIfChanged(lp.index)
                } else {
                    targetPageId = infinitePageId
                    originX = 0f
                    originY = 0f
                    isDarkPaper = false
                }

                val worldWidth = StrokePaintHelper.computeWorldWidth(
                    widthPx = currentBrush.widthPx,
                    zoom = viewport.zoom,
                    adaptiveWidth = currentBrush.adaptiveWidth,
                )
                activeStroke.isActive = true
                activeStroke.targetPageId = targetPageId
                activeStroke.targetOriginDocX = originX
                activeStroke.targetOriginDocY = originY
                activeStroke.toolType = currentBrush.toolType
                activeStroke.colorArgb = currentBrush.colorArgb
                activeStroke.widthWorld = worldWidth
                activeStroke.opacity = currentBrush.opacity
                activeStroke.softness = currentBrush.softness
                activeStroke.isDarkPaper = isDarkPaper
                activeStroke.pointBuffer.reset()
                activeStroke.pointBuffer.append(docX - originX, docY - originY)
                invalidate()
            }

            override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                if (!activeStroke.isActive) return
                if (smoother.shouldAcceptScreenPoint(screenX, screenY)) {
                    val localX = viewport.screenToWorldX(screenX) - activeStroke.targetOriginDocX
                    val localY = viewport.screenToWorldY(screenY) - activeStroke.targetOriginDocY
                    activeStroke.pointBuffer.append(localX, localY)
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
                val targetPageId = activeStroke.targetPageId
                val layerId = if (isMultiPageMode) {
                    pageInkCache[targetPageId]?.layers?.firstOrNull()?.id ?: Layer.createDefault(targetPageId).id
                } else {
                    infiniteLayers.firstOrNull()?.id ?: Layer.createDefault(infinitePageId).id
                }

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

                if (isMultiPageMode) {
                    val entry = getOrCreateInkEntry(targetPageId)
                    entry.strokesById[stroke.id] = stroke
                    entry.spatialGrid.insert(stroke)
                    recordMultiPageAction(targetPageId, CanvasAction.AddStroke(stroke))
                } else {
                    infiniteStrokesById[stroke.id] = stroke
                    infiniteSpatialGrid.insert(stroke)
                    renderer?.onStrokeCommitted(stroke)
                    infiniteUndoRedo.record(CanvasAction.AddStroke(stroke))
                }

                notifyHistoryChanged()
                if (targetPageId.isNotEmpty()) {
                    engineListener?.onWalEvent(targetPageId, WalRecord.AddStroke(stroke))
                }
                maybeTriggerAutoAddPage(targetPageId, stroke.boundingBox.bottom)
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
                currentErasePageId = ""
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
                    val erasedPageId = if (isMultiPageMode) currentErasePageId else infinitePageId
                    currentEraseRemoved.clear()
                    currentErasePageId = ""

                    if (isMultiPageMode && erasedPageId.isNotEmpty()) {
                        recordMultiPageAction(erasedPageId, CanvasAction.RemoveStrokes(removedCopy))
                    } else {
                        infiniteUndoRedo.record(CanvasAction.RemoveStrokes(removedCopy))
                    }
                    notifyHistoryChanged()
                    if (erasedPageId.isNotEmpty()) {
                        engineListener?.onWalEvent(
                            erasedPageId,
                            WalRecord.RemoveStrokes(removedCopy.map { it.id }),
                        )
                    }
                }
                invalidate()
            }

            override fun onPanBy(deltaScreenX: Float, deltaScreenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                val (effDx, effDy) = if (isMultiPageMode) {
                    ViewportClamper.dampPanDelta(
                        deltaScreenX = deltaScreenX,
                        deltaScreenY = deltaScreenY,
                        freeMovementOfPaper = freeMovementOfPaper,
                        isHorizontallyLocked = isMultiPageHorizontallyLocked(),
                    )
                } else {
                    deltaScreenX to deltaScreenY
                }
                viewport.viewportX -= effDx / viewport.zoom
                val requestedViewportY = viewport.viewportY - effDy / viewport.zoom
                viewport.viewportY = requestedViewportY
                clampMultiPageViewport()
                updatePullToAddOverscroll(requestedViewportY, effDy)
                trackCurrentVisiblePage()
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
                val isPureScroll = kotlin.math.abs(scaleFactor - 1f) < 0.004f
                val (effPanDx, effPanDy) = if (isMultiPageMode && isPureScroll) {
                    ViewportClamper.dampPanDelta(
                        deltaScreenX = panDeltaX,
                        deltaScreenY = panDeltaY,
                        freeMovementOfPaper = freeMovementOfPaper,
                        isHorizontallyLocked = isMultiPageHorizontallyLocked(),
                    )
                } else {
                    panDeltaX to panDeltaY
                }

                val prevFocusScreenX = focusScreenX - effPanDx
                val prevFocusScreenY = focusScreenY - effPanDy
                val focusWorldX = viewport.screenToWorldX(prevFocusScreenX)
                val focusWorldY = viewport.screenToWorldY(prevFocusScreenY)

                val newZoom = (viewport.zoom * scaleFactor).coerceIn(minZoom, maxZoom)
                viewport.zoom = newZoom
                viewport.viewportX = focusWorldX - focusScreenX / newZoom
                val requestedViewportY = focusWorldY - focusScreenY / newZoom
                viewport.viewportY = requestedViewportY
                clampMultiPageViewport()
                if (isPureScroll) {
                    updatePullToAddOverscroll(requestedViewportY, effPanDy)
                } else {
                    pullToAddOverscrollPx = 0f
                }
                trackCurrentVisiblePage()
                invalidate()
            }

            override fun onViewportFling(velocityScreenX: Float, velocityScreenY: Float) {
                lastFlingX = 0
                lastFlingY = 0
                val flingVx = if (isMultiPageMode && !freeMovementOfPaper &&
                    (isMultiPageHorizontallyLocked() ||
                        kotlin.math.abs(velocityScreenY) > kotlin.math.abs(velocityScreenX) * 2.0f)
                ) {
                    0
                } else {
                    velocityScreenX.roundToInt()
                }
                scroller.fling(
                    0,
                    0,
                    flingVx,
                    velocityScreenY.roundToInt(),
                    -100_000,
                    100_000,
                    -100_000,
                    100_000,
                )
                postInvalidateOnAnimation()
            }

            override fun onViewportGestureEnd() {
                val threshold = PULL_TO_ADD_THRESHOLD_DP * density
                if (isNotebookMode && slideToAddNewPage && pullToAddOverscrollPx >= threshold) {
                    pullToAddOverscrollPx = 0f
                    invalidate()
                    engineListener?.onAutoAppendNewPage()
                } else if (pullToAddOverscrollPx > 0f) {
                    pullToAddOverscrollPx = 0f
                    invalidate()
                }
                commitViewportState()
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
        pdfController: PdfDocumentController,
        pageStorage: PageStorageManager,
        listener: EngineListener,
    ) {
        if (renderer == null) {
            renderer = StandardDualLayerRenderer(memoryGovernor)
        }
        if (pdfTileCache == null) {
            pdfTileCache = PdfTileCache(
                memoryGovernor = memoryGovernor,
                pdfController = pdfController,
                onTileReady = { postInvalidateOnAnimation() },
            )
        }
        if (viewScope == null) {
            viewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        this.pdfController = pdfController
        this.pageStorage = pageStorage
        this.performanceMonitor = performanceMonitor
        this.engineListener = listener
    }

    /**
     * Phase 1 Infinite Canvas load path.
     */
    fun loadInfinitePageSnapshot(
        snapshot: PageSnapshot,
        initialViewportX: Float,
        initialViewportY: Float,
        initialZoom: Float,
    ) {
        isMultiPageMode = false
        isNotebookMode = false
        primaryPdfSource = null
        pullToAddOverscrollPx = 0f
        autoAddedFromPageId = null
        infinitePageId = snapshot.pageId
        infiniteLayers = snapshot.layers.ifEmpty { listOf(Layer.createDefault(snapshot.pageId)) }

        infiniteStrokesById.clear()
        val strokeList = ArrayList<StrokeElement>(snapshot.elements.size)
        for (element in snapshot.elements) {
            if (element is StrokeElement) {
                infiniteStrokesById[element.id] = element
                strokeList.add(element)
            }
        }
        infiniteSpatialGrid.rebuild(strokeList)
        infiniteUndoRedo.clear()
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

    /**
     * Phase 2/3 Multi-Page PDF & Traditional Notebook load/update path.
     * Preserves viewport if [restoreViewport] is false.
     */
    fun loadMultiPageDocument(
        pages: List<VirtualPage>,
        browsingMode: BrowsingMode,
        pdfSourceUri: String?,
        smartDarkMode: Boolean,
        restoreViewport: Boolean,
        initialPageIndex: Int,
        initialViewportX: Float,
        initialViewportY: Float,
        initialZoom: Float,
        isNotebookMode: Boolean = false,
    ) {
        isMultiPageMode = true
        this.isNotebookMode = isNotebookMode
        primaryPdfSource = pdfSourceUri
        this.smartDarkMode = smartDarkMode
        hasReportedMissingSource = false
        pullToAddOverscrollPx = 0f
        if (pages.lastOrNull()?.id != autoAddedFromPageId) {
            autoAddedFromPageId = null
        }

        layoutEngine.layout(pages, browsingMode)

        if (restoreViewport) {
            currentActivePageIndex = initialPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            val hasSavedPos = initialViewportX != 0f || initialViewportY != 0f || initialZoom != 1f
            if (hasSavedPos) {
                viewport.viewportX = initialViewportX
                viewport.viewportY = initialViewportY
                viewport.zoom = initialZoom.coerceIn(minZoom, maxZoom)
            } else {
                // Fit initial page cleanly once view size is measured
                pendingJumpPageIndex = currentActivePageIndex
            }
            multiPageUndoStack.clear()
            multiPageRedoStack.clear()
        } else {
            currentActivePageIndex = currentActivePageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        }

        // Prune ink entries for pages no longer active
        val activeIds = pages.map { it.id }.toHashSet()
        val iter = pageInkCache.entries.iterator()
        while (iter.hasNext()) {
            if (!activeIds.contains(iter.next().key)) {
                iter.remove()
            }
        }

        if (pendingJumpPageIndex != null && width > 0 && height > 0) {
            applyPendingJumpIfReady()
        }

        notifyHistoryChanged()
        invalidate()
    }

    fun updateSmartDarkMode(enabled: Boolean) {
        if (smartDarkMode != enabled) {
            smartDarkMode = enabled
            invalidate()
        }
    }

    fun jumpToPage(pageIndex: Int, preserveZoom: Boolean = false) {
        if (!isMultiPageMode || layoutEngine.pageCount == 0) return
        val clamped = pageIndex.coerceIn(0, layoutEngine.pageCount - 1)
        if (width <= 0 || height <= 0) {
            pendingJumpPageIndex = clamped
            return
        }
        val target = layoutEngine.computeViewportForPage(
            pageIndex = clamped,
            viewWidthPx = width.toFloat(),
            viewHeightPx = height.toFloat(),
            minZoom = minZoom,
            maxZoom = maxZoom,
            freeMovementOfPaper = freeMovementOfPaper,
            preserveZoom = if (preserveZoom) viewport.zoom else null,
        ) ?: return

        scroller.forceFinished(true)
        viewport.viewportX = target.first
        viewport.viewportY = target.second
        viewport.zoom = target.third
        updateCurrentPageIndexIfChanged(clamped)
        commitViewportState()
        invalidate()
    }

    fun invalidatePdfPageTiles(pageId: String) {
        pdfTileCache?.invalidatePage(pageId)
        invalidate()
    }

    fun buildSnapshotForPage(pageId: String): PageSnapshot? {
        if (!isMultiPageMode) {
            if (infinitePageId.isEmpty()) return null
            return PageSnapshot(
                pageId = infinitePageId,
                layers = infiniteLayers.ifEmpty { listOf(Layer.createDefault(infinitePageId)) },
                elements = infiniteStrokesById.values.toList(),
            )
        }
        return pageInkCache[pageId]?.toSnapshot()
    }

    fun buildAllDirtySnapshots(): List<PageSnapshot> {
        if (!isMultiPageMode) {
            return buildSnapshotForPage(infinitePageId)?.let { listOf(it) } ?: emptyList()
        }
        return pageInkCache.values.map { it.toSnapshot() }
    }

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
     * Updates the live Wrist Guard protected rectangle in [NoteCanvasView] local pixel coordinates
     * (`null` when Wrist Guard is disabled) for engine-level primary & secondary palm rejection.
     */
    fun setWristGuardRect(rect: ScreenRect?) {
        touchController.wristGuardRect = rect
    }

    fun updateUserSettings(settings: UserSettings) {
        touchController.antiPalmGraceMs = settings.antiPalmGraceMs
        touchController.antiPalmDistancePx = settings.antiPalmDistanceDp * density
        touchController.zoomLockBlocksPan = settings.zoomLockBlocksPan
        minZoom = settings.minZoom.coerceIn(0.1f, 1.0f)
        maxZoom = settings.maxZoom.coerceIn(2.0f, 16.0f)
        viewport.zoom = viewport.zoom.coerceIn(minZoom, maxZoom)
        pdfTileCache?.setRenderQuality(settings.pdfRenderQuality)

        val freeChanged = freeMovementOfPaper != settings.freeMovementOfPaper
        freeMovementOfPaper = settings.freeMovementOfPaper
        slideToAddNewPage = settings.slideToAddNewPage
        autoAddPageAtBottom = settings.autoAddPageAtBottom
        if (freeChanged && isMultiPageMode) {
            clampMultiPageViewport()
            invalidate()
        }

        val nextBg = if (settings.darkCanvasBackground) DARK_CANVAS_BG else LIGHT_CANVAS_BG
        if (nextBg != canvasBackgroundColor) {
            canvasBackgroundColor = nextBg
            renderer?.clearCache()
            invalidate()
        }
    }

    fun undo() {
        if (!isMultiPageMode) {
            val delta = infiniteUndoRedo.undo() ?: return
            applyInfiniteUndoRedoDelta(delta)
            return
        }
        if (multiPageUndoStack.isEmpty()) return
        val item = multiPageUndoStack.removeLast()
        multiPageRedoStack.addLast(item)
        val delta = inverseForUndo(item.action)
        applyMultiPageDelta(item.pageId, delta)
    }

    fun redo() {
        if (!isMultiPageMode) {
            val delta = infiniteUndoRedo.redo() ?: return
            applyInfiniteUndoRedoDelta(delta)
            return
        }
        if (multiPageRedoStack.isEmpty()) return
        val item = multiPageRedoStack.removeLast()
        multiPageUndoStack.addLast(item)
        val delta = forwardForRedo(item.action)
        applyMultiPageDelta(item.pageId, delta)
    }

    fun clearCurrentPage() {
        if (!isMultiPageMode) {
            if (infiniteStrokesById.isEmpty()) return
            val previous = infiniteStrokesById.values.toList()
            infiniteStrokesById.clear()
            infiniteSpatialGrid.clear()
            renderer?.onSceneReloaded()
            infiniteUndoRedo.record(CanvasAction.ClearPage(previous))
            notifyHistoryChanged()
            if (infinitePageId.isNotEmpty()) {
                engineListener?.onWalEvent(infinitePageId, WalRecord.ClearPage)
            }
            invalidate()
            return
        }
        val activeLp = layoutEngine.getPage(currentActivePageIndex) ?: return
        val entry = pageInkCache[activeLp.page.id] ?: return
        if (entry.strokesById.isEmpty()) return
        val previous = entry.strokesById.values.toList()
        entry.strokesById.clear()
        entry.spatialGrid.clear()
        recordMultiPageAction(activeLp.page.id, CanvasAction.ClearPage(previous))
        notifyHistoryChanged()
        engineListener?.onWalEvent(activeLp.page.id, WalRecord.ClearPage)
        invalidate()
    }

    fun clearTileCache() {
        renderer?.clearCache()
        pdfTileCache?.clear()
        invalidate()
    }

    /**
     * Performance Stress Test: generates 5,000 realistic multi-point strokes around the viewport.
     */
    fun generateStressTestStrokes(count: Int = 5_000): Int {
        val rng = Random(System.currentTimeMillis())
        val palette = intArrayOf(
            0xFF1A1C1E.toInt(),
            0xFF1565C0.toInt(),
            0xFFC62828.toInt(),
            0xFF2E7D32.toInt(),
            0xFF6A1B9A.toInt(),
            0xFFEF6C00.toInt(),
            0xFFFFEE58.toInt(),
        )

        val targetPageId: String
        val centerX: Float
        val centerY: Float
        val spread: Float
        val layerId: String

        if (isMultiPageMode) {
            val lp = layoutEngine.getPage(currentActivePageIndex) ?: return 0
            targetPageId = lp.page.id
            centerX = lp.contentWidth * 0.5f
            centerY = lp.contentHeight * 0.5f
            spread = minOf(lp.contentWidth, lp.contentHeight) * 0.9f
            layerId = Layer.createDefault(targetPageId).id
        } else {
            targetPageId = infinitePageId
            centerX = viewport.screenToWorldX(width * 0.5f)
            centerY = viewport.screenToWorldY(height * 0.5f)
            spread = 3_600f
            layerId = infiniteLayers.firstOrNull()?.id ?: Layer.createDefault(infinitePageId).id
        }

        val added = ArrayList<StrokeElement>(count)
        val entry = if (isMultiPageMode) getOrCreateInkEntry(targetPageId) else null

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
            if (entry != null) {
                entry.strokesById[stroke.id] = stroke
                entry.spatialGrid.insert(stroke)
            } else {
                infiniteStrokesById[stroke.id] = stroke
                infiniteSpatialGrid.insert(stroke)
            }
            added.add(stroke)
        }

        renderer?.onSceneReloaded()
        if (targetPageId.isNotEmpty()) {
            engineListener?.onWalEvent(targetPageId, WalRecord.RestoreStrokes(added))
        }
        invalidate()
        return entry?.strokesById?.size ?: infiniteStrokesById.size
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            if (pendingJumpPageIndex != null) {
                applyPendingJumpIfReady()
            } else if (isMultiPageMode) {
                clampMultiPageViewport()
            }
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val curX = scroller.currX
            val curY = scroller.currY
            val dx = (curX - lastFlingX).toFloat()
            val dy = (curY - lastFlingY).toFloat()
            lastFlingX = curX
            lastFlingY = curY

            viewport.viewportX -= dx / viewport.zoom
            viewport.viewportY -= dy / viewport.zoom
            clampMultiPageViewport()
            trackCurrentVisiblePage()
            postInvalidateOnAnimation()
        } else if (lastFlingX != 0 || lastFlingY != 0) {
            lastFlingX = 0
            lastFlingY = 0
            commitViewportState()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        return touchController.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val activeRenderer = renderer ?: return

        if (isMultiPageMode) {
            val surround = if (smartDarkMode || canvasBackgroundColor == DARK_CANVAS_BG) {
                PDF_SURROUND_DARK
            } else {
                PDF_SURROUND_LIGHT
            }
            var totalLoadedStrokes = 0
            for (entry in pageInkCache.values) {
                totalLoadedStrokes += entry.strokesById.size
            }
            activeRenderer.renderMultiPageDocument(
                canvas = canvas,
                viewWidth = width,
                viewHeight = height,
                viewport = viewport,
                layoutEngine = layoutEngine,
                primaryPdfSource = primaryPdfSource,
                pdfTileCache = pdfTileCache,
                smartDarkMode = smartDarkMode,
                pageGridProvider = { pageId ->
                    val existing = pageInkCache[pageId]
                    if (existing == null) {
                        ensurePageInkLoaded(pageId)
                    }
                    existing?.spatialGrid
                },
                totalLoadedStrokes = totalLoadedStrokes,
                activeStroke = activeStroke,
                eraserCursor = eraserCursor,
                surroundColor = surround,
                statsOut = renderStats,
            )

            // Detect missing/revoked linked PDF source once
            val src = primaryPdfSource
            if (src != null && !hasReportedMissingSource && pdfController?.isSourceMissing(src) == true) {
                hasReportedMissingSource = true
                engineListener?.onPdfSourceMissing(src)
            }

            if (isNotebookMode && slideToAddNewPage && pullToAddOverscrollPx > 8f) {
                drawPullToAddIndicator(canvas)
            }
        } else {
            activeRenderer.renderInfiniteCanvas(
                canvas = canvas,
                viewWidth = width,
                viewHeight = height,
                viewport = viewport,
                spatialGrid = infiniteSpatialGrid,
                totalStrokes = infiniteStrokesById.size,
                activeStroke = activeStroke,
                eraserCursor = eraserCursor,
                backgroundColor = canvasBackgroundColor,
                statsOut = renderStats,
            )
        }

        performanceMonitor?.recordFrameDrawn(
            lastInputEventTimeMs = lastInputEventTimeMs,
            totalStrokes = renderStats.totalStrokes,
            visibleStrokes = renderStats.visibleStrokes,
        )
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scroller.forceFinished(true)
        viewScope?.cancel()
        viewScope = null
        pdfTileCache?.release()
        pdfTileCache = null
        renderer?.release()
        renderer = null
    }

    private fun applyPendingJumpIfReady() {
        val targetIdx = pendingJumpPageIndex ?: return
        pendingJumpPageIndex = null
        jumpToPage(targetIdx, preserveZoom = false)
    }

    private fun ensurePageInkLoaded(pageId: String) {
        if (pageInkCache.containsKey(pageId) || !loadingPageIds.add(pageId)) return
        val storage = pageStorage ?: return
        val scope = viewScope ?: return

        scope.launch {
            try {
                val snapshot = storage.loadPage(pageId)
                val existing = pageInkCache[pageId]
                val entry = existing ?: PageInkEntry(
                    pageId = pageId,
                    layers = snapshot.layers.ifEmpty { listOf(Layer.createDefault(pageId)) },
                )
                entry.layers = snapshot.layers.ifEmpty { listOf(Layer.createDefault(pageId)) }
                for (el in snapshot.elements) {
                    if (el is StrokeElement && !entry.strokesById.containsKey(el.id)) {
                        entry.strokesById[el.id] = el
                        entry.spatialGrid.insert(el)
                    }
                }
                pageInkCache[pageId] = entry
                evictDistantInkPagesIfNeeded(keepPageId = pageId)
                invalidate()
            } finally {
                loadingPageIds.remove(pageId)
            }
        }
    }

    private fun getOrCreateInkEntry(pageId: String): PageInkEntry {
        pageInkCache[pageId]?.let { return it }
        val created = PageInkEntry(pageId = pageId, layers = listOf(Layer.createDefault(pageId)))
        pageInkCache[pageId] = created
        evictDistantInkPagesIfNeeded(keepPageId = pageId)
        return created
    }

    private fun evictDistantInkPagesIfNeeded(keepPageId: String) {
        if (pageInkCache.size <= MAX_LOADED_INK_PAGES) return
        val iter = pageInkCache.entries.iterator()
        while (pageInkCache.size > MAX_LOADED_INK_PAGES && iter.hasNext()) {
            val eldest = iter.next()
            if (eldest.key != keepPageId) {
                pageStorage?.compactNowAsync(eldest.value.toSnapshot())
                iter.remove()
            }
        }
    }

    private fun performEraseAt(screenX: Float, screenY: Float) {
        val docX = viewport.screenToWorldX(screenX)
        val docY = viewport.screenToWorldY(screenY)
        val worldRadius = (eraserRadiusPx * density) / viewport.zoom

        if (!isMultiPageMode) {
            infiniteSpatialGrid.hitTestStrokes(docX, docY, worldRadius, eraseHitScratch)
            if (eraseHitScratch.isEmpty()) return
            for (i in 0 until eraseHitScratch.size) {
                val hit = eraseHitScratch[i]
                if (infiniteStrokesById.remove(hit.id) != null) {
                    infiniteSpatialGrid.remove(hit.id)
                    currentEraseRemoved.add(hit)
                }
            }
            renderer?.onStrokesRemoved(eraseHitScratch)
            return
        }

        val lp = layoutEngine.findTargetPageForPoint(docX, docY) ?: return
        val entry = pageInkCache[lp.page.id] ?: return
        val localX = lp.docToLocalX(docX)
        val localY = lp.docToLocalY(docY)

        entry.spatialGrid.hitTestStrokes(localX, localY, worldRadius, eraseHitScratch)
        if (eraseHitScratch.isEmpty()) return
        if (currentErasePageId.isNotEmpty() && currentErasePageId != lp.page.id) {
            // Keep one clean undo batch per page
            return
        }
        currentErasePageId = lp.page.id
        for (i in 0 until eraseHitScratch.size) {
            val hit = eraseHitScratch[i]
            if (entry.strokesById.remove(hit.id) != null) {
                entry.spatialGrid.remove(hit.id)
                currentEraseRemoved.add(hit)
            }
        }
    }

    private fun recordMultiPageAction(pageId: String, action: CanvasAction) {
        if (multiPageUndoStack.size >= 150) {
            multiPageUndoStack.removeFirst()
        }
        multiPageUndoStack.addLast(PageHistoryEntry(pageId, action))
        multiPageRedoStack.clear()
    }

    private fun inverseForUndo(action: CanvasAction): UndoRedoDelta = when (action) {
        is CanvasAction.AddStroke -> UndoRedoDelta(
            strokeIdsToRemove = listOf(action.stroke.id),
            walRecord = WalRecord.RemoveStrokes(listOf(action.stroke.id)),
        )
        is CanvasAction.RemoveStrokes -> UndoRedoDelta(
            strokesToAdd = action.strokes,
            walRecord = WalRecord.RestoreStrokes(action.strokes),
        )
        is CanvasAction.ClearPage -> UndoRedoDelta(
            strokesToAdd = action.removedStrokes,
            walRecord = WalRecord.RestoreStrokes(action.removedStrokes),
        )
    }

    private fun forwardForRedo(action: CanvasAction): UndoRedoDelta = when (action) {
        is CanvasAction.AddStroke -> UndoRedoDelta(
            strokesToAdd = listOf(action.stroke),
            walRecord = WalRecord.AddStroke(action.stroke),
        )
        is CanvasAction.RemoveStrokes -> {
            val ids = action.strokes.map { it.id }
            UndoRedoDelta(
                strokeIdsToRemove = ids,
                walRecord = WalRecord.RemoveStrokes(ids),
            )
        }
        is CanvasAction.ClearPage -> UndoRedoDelta(
            clearAll = true,
            walRecord = WalRecord.ClearPage,
        )
    }

    private fun applyMultiPageDelta(pageId: String, delta: UndoRedoDelta) {
        val entry = getOrCreateInkEntry(pageId)
        if (delta.clearAll) {
            entry.strokesById.clear()
            entry.spatialGrid.clear()
        } else {
            for (id in delta.strokeIdsToRemove) {
                if (entry.strokesById.remove(id) != null) {
                    entry.spatialGrid.remove(id)
                }
            }
            for (stroke in delta.strokesToAdd) {
                entry.strokesById[stroke.id] = stroke
                entry.spatialGrid.insert(stroke)
            }
        }
        notifyHistoryChanged()
        engineListener?.onWalEvent(pageId, delta.walRecord)
        invalidate()
    }

    private fun applyInfiniteUndoRedoDelta(delta: UndoRedoDelta) {
        if (delta.clearAll) {
            infiniteStrokesById.clear()
            infiniteSpatialGrid.clear()
            renderer?.onSceneReloaded()
        } else {
            val removedForTileInvalidation = ArrayList<StrokeElement>(delta.strokeIdsToRemove.size)
            for (id in delta.strokeIdsToRemove) {
                val removed = infiniteStrokesById.remove(id)
                if (removed != null) {
                    infiniteSpatialGrid.remove(id)
                    removedForTileInvalidation.add(removed)
                }
            }
            if (removedForTileInvalidation.isNotEmpty()) {
                renderer?.onStrokesRemoved(removedForTileInvalidation)
            }
            for (stroke in delta.strokesToAdd) {
                infiniteStrokesById[stroke.id] = stroke
                infiniteSpatialGrid.insert(stroke)
                renderer?.onStrokeCommitted(stroke)
            }
        }
        notifyHistoryChanged()
        if (infinitePageId.isNotEmpty()) {
            engineListener?.onWalEvent(infinitePageId, delta.walRecord)
        }
        invalidate()
    }

    private fun isMultiPageHorizontallyLocked(): Boolean {
        if (!isMultiPageMode || freeMovementOfPaper || width <= 0 || viewport.zoom <= 0f) return false
        val visibleWorldW = width / viewport.zoom
        return layoutEngine.totalDocumentBounds.width <= visibleWorldW + 0.5f
    }

    private fun clampMultiPageViewport() {
        if (!isMultiPageMode || layoutEngine.pageCount == 0 || width <= 0 || height <= 0) return
        val (cx, cy) = ViewportClamper.clamp(
            viewportX = viewport.viewportX,
            viewportY = viewport.viewportY,
            zoom = viewport.zoom,
            viewWidthPx = width.toFloat(),
            viewHeightPx = height.toFloat(),
            documentBounds = layoutEngine.totalDocumentBounds,
            freeMovementOfPaper = freeMovementOfPaper,
        )
        viewport.viewportX = cx
        viewport.viewportY = cy
    }

    private fun trackCurrentVisiblePage() {
        if (!isMultiPageMode || layoutEngine.pageCount == 0 || width <= 0 || height <= 0) return
        val centerDocX = viewport.screenToWorldX(width * 0.5f)
        val centerDocY = viewport.screenToWorldY(height * 0.5f)
        val idx = layoutEngine.findPrimaryPageIndexForCenter(centerDocX, centerDocY)
        updateCurrentPageIndexIfChanged(idx)
    }

    private fun updateCurrentPageIndexIfChanged(newIndex: Int) {
        if (newIndex != currentActivePageIndex) {
            currentActivePageIndex = newIndex
            layoutEngine.getPage(newIndex)?.let { lp ->
                engineListener?.onActivePageChanged(newIndex, lp.page.id)
            }
        }
    }

    private fun commitViewportState() {
        engineListener?.onViewportCommitted(
            pageIndex = if (isMultiPageMode) currentActivePageIndex else 0,
            viewportX = viewport.viewportX,
            viewportY = viewport.viewportY,
            zoom = viewport.zoom,
        )
    }

    private fun maybeTriggerAutoAddPage(pageId: String, strokeBottomLocalY: Float) {
        if (!isNotebookMode || !autoAddPageAtBottom || layoutEngine.pageCount == 0) return
        val lastPage = layoutEngine.getPage(layoutEngine.pageCount - 1) ?: return
        if (lastPage.page.id != pageId) return
        if (autoAddedFromPageId == pageId) return
        if (strokeBottomLocalY >= lastPage.contentHeight * AUTO_ADD_PAGE_BOTTOM_FRACTION) {
            autoAddedFromPageId = pageId
            engineListener?.onAutoAppendNewPage()
        }
    }

    private fun updatePullToAddOverscroll(requestedViewportY: Float, deltaScreenY: Float) {
        if (!isNotebookMode || !slideToAddNewPage || layoutEngine.pageCount == 0) {
            pullToAddOverscrollPx = 0f
            return
        }
        if (requestedViewportY > viewport.viewportY + 0.25f && deltaScreenY < 0f) {
            val maxPull = PULL_TO_ADD_MAX_DP * density
            pullToAddOverscrollPx = (pullToAddOverscrollPx + (-deltaScreenY) * 0.55f).coerceIn(0f, maxPull)
        } else if (deltaScreenY > 0f && pullToAddOverscrollPx > 0f) {
            pullToAddOverscrollPx = (pullToAddOverscrollPx - deltaScreenY).coerceAtLeast(0f)
        } else if (requestedViewportY <= viewport.viewportY) {
            pullToAddOverscrollPx = 0f
        }
    }

    private fun drawPullToAddIndicator(canvas: Canvas) {
        val threshold = PULL_TO_ADD_THRESHOLD_DP * density
        val ready = pullToAddOverscrollPx >= threshold
        val progress = (pullToAddOverscrollPx / threshold).coerceIn(0f, 1f)
        val label = if (ready) "Release to add new page +" else "Slide up to add new page"

        pullPillTextPaint.textSize = 13f * density
        val textWidth = pullPillTextPaint.measureText(label)
        val padH = 18f * density
        val pillW = textWidth + padH * 2f
        val pillH = 36f * density
        val cx = width * 0.5f
        val bottomY = height - 20f * density - (progress * 18f * density)
        pullPillRect.set(cx - pillW * 0.5f, bottomY - pillH, cx + pillW * 0.5f, bottomY)

        pullPillBgPaint.color = if (ready) 0xE62563EB.toInt() else 0xCC1E293B.toInt()
        canvas.drawRoundRect(pullPillRect, pillH * 0.5f, pillH * 0.5f, pullPillBgPaint)

        val textY = pullPillRect.centerY() - (pullPillTextPaint.descent() + pullPillTextPaint.ascent()) * 0.5f
        canvas.drawText(label, cx, textY, pullPillTextPaint)
    }

    private fun notifyHistoryChanged() {
        val canUndo = if (isMultiPageMode) multiPageUndoStack.isNotEmpty() else infiniteUndoRedo.canUndo
        val canRedo = if (isMultiPageMode) multiPageRedoStack.isNotEmpty() else infiniteUndoRedo.canRedo
        engineListener?.onHistoryStateChanged(canUndo = canUndo, canRedo = canRedo)
    }

    companion object {
        const val LIGHT_CANVAS_BG = 0xFFFAF9F5.toInt()
        const val DARK_CANVAS_BG = 0xFF16181D.toInt()
        private const val PDF_SURROUND_LIGHT = 0xFFE5E7EB.toInt()
        private const val PDF_SURROUND_DARK = 0xFF0F1115.toInt()
        private const val MAX_LOADED_INK_PAGES = 16
        private const val AUTO_ADD_PAGE_BOTTOM_FRACTION = 0.86f
        private const val PULL_TO_ADD_THRESHOLD_DP = 72f
        private const val PULL_TO_ADD_MAX_DP = 110f
    }
}
