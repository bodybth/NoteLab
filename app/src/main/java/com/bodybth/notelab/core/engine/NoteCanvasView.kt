package com.bodybth.notelab.core.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.EraserMode
import com.bodybth.notelab.core.model.LaserMode
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.LayerOperations
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.model.WorldBounds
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated custom Android [View] hosting NoteLab's unified Infinite Canvas (Phase 1),
 * Multi-Page PDF & Traditional Notebook Engine (Phases 2–3), and Pro Drawing Tools + Multi-Layer
 * System (Phase 4).
 *
 * CRITICAL ARCHITECTURE RULES:
 * - Zero Compose recomposition during `ACTION_MOVE`.
 * - Zero heap allocations on the `ACTION_MOVE` hot path.
 * - Zero extra TileCache RAM for Layers (all visible layers composite into the single tile bitmap).
 * - 100% pure vector integrity (Partial Eraser uses geometric splitting, never `BlendMode.CLEAR`).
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
        fun onLayersChanged(pageId: String, layers: List<Layer>, activeLayerId: String) {}
        fun onLassoSelectionChanged(
            selectedCount: Int,
            screenBounds: ScreenRect?,
            isGrouped: Boolean,
            editableText: com.bodybth.notelab.core.model.TextElement?,
            editableImage: com.bodybth.notelab.core.model.ImageElement? = null,
            editableStickyNote: com.bodybth.notelab.core.model.StickyNoteElement? = null,
        ) {}
        fun onOpenTextEditor(pageId: String, textElement: com.bodybth.notelab.core.model.TextElement) {}
        fun onOpenStickyNote(pageId: String, stickyNote: com.bodybth.notelab.core.model.StickyNoteElement) {}
        fun onPdfTextSelectionChanged(pageId: String?, selection: com.bodybth.notelab.core.pdf.PdfTextSelectionRange?) {}
        fun onPdfPageHasNoSelectableText() {}
        fun onTwoFingerTap() {}
        fun onThreeFingerTap() {}
        fun onHandDoubleTap() {}
        fun onPaneFocused() {}
        fun onBlockedByLayerState(message: String) {}
        fun onPageCorrupted(pageId: String, backupPath: String, cause: String) {}
    }

    private class PageInkEntry(
        val pageId: String,
        var layers: List<Layer>,
        val elementsById: LinkedHashMap<String, Element> = LinkedHashMap(128),
        val spatialGrid: SpatialGrid = SpatialGrid(cellSize = 256f),
    ) {
        fun toSnapshot(): PageSnapshot = PageSnapshot(
            pageId = pageId,
            layers = (layers.ifEmpty { listOf(Layer.createDefault(pageId)) }).toList(),
            elements = elementsById.values.toList(),
        )
    }

    private data class PageHistoryEntry(
        val pageId: String,
        val action: CanvasAction,
    )

    private var renderer: CanvasRenderer? = null
    private var memoryGovernorRef: MemoryGovernor? = null
    private var useFrontBufferedRenderer: Boolean = false
    private var pdfTileCache: PdfTileCache? = null
    private var pdfController: PdfDocumentController? = null
    private var pdfTextLayoutExtractor: com.bodybth.notelab.core.pdf.PdfTextLayoutExtractor? = null
    private var pageStorage: PageStorageManager? = null
    private var imageBitmapCache: ImageBitmapCache? = null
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

    // Infinite Canvas (single-page fast path)
    private var infinitePageId: String = ""
    private var infiniteLayers: List<Layer> = emptyList()
    private var infiniteLayersVersion: Int = 0
    private val infiniteElementsById = LinkedHashMap<String, Element>(512)
    private val infiniteSpatialGrid = SpatialGrid(cellSize = 256f)
    private val infiniteUndoRedo = UndoRedoManager(maxHistory = 150)

    // Multi-Page PDF / Notebook (lazy per-page ink LRU + document-level undo/redo)
    private val layoutEngine = DocumentLayoutEngine()
    private val pageInkCache = LinkedHashMap<String, PageInkEntry>(20, 0.75f, true)
    private val loadingPageIds = HashSet<String>()
    private val multiPageUndoStack = ArrayDeque<PageHistoryEntry>(150)
    private val multiPageRedoStack = ArrayDeque<PageHistoryEntry>(150)
    private var currentActivePageIndex: Int = 0
    private var pendingJumpPageIndex: Int? = null
    private var hasReportedMissingSource: Boolean = false

    // Per-page active layer selection
    private val activeLayerIdByPage = HashMap<String, String>(16)

    private val density = resources.displayMetrics.density

    private val viewport = ViewportState()
    private val activeStroke = ActiveStrokeState()
    private val eraserCursor = EraserCursorState()
    private val overlay = Phase4OverlayState()
    private val hiddenElementIds = HashSet<String>(64)
    private val renderStats = RenderStats()
    private val smoother = StrokeSmoother(
        minDistanceScreenPx = StrokeSmoother.recommendedMinDistancePx(density),
    )

    // Eraser gesture tracking (supports both Stroke & Partial Eraser in 1 atomic Undo + WAL commit)
    private val eraseHitScratch = ArrayList<Element>(32)
    private val eraseInitialRemovedById = LinkedHashMap<String, Element>(32)
    private val eraseCreatedIds = HashSet<String>(32)
    private val eraseCurrentCreatedById = LinkedHashMap<String, Element>(32)
    private var currentErasePageId: String = ""

    // Tool & Phase 4 configuration
    private var currentBrush: BrushConfig = UserSettings().penConfig
    private var activeTool: ToolType = ToolType.PEN
    private var eraserRadiusPx: Float = 18f
    private var eraserMode: EraserMode = EraserMode.STROKE
    private var eraserHighlighterOnly: Boolean = false
    private var autoShapeSnapEnabled: Boolean = true
    private var autoShapeSnapHoldMs: Long = 400L
    private var shapeType: ShapeType = ShapeType.LINE
    private var shapeColorArgb: Int = 0xFF1A1C1E.toInt()
    private var shapeWidthPx: Float = 3.5f
    private var shapeOpacity: Float = 1.0f
    private var shapeFillEnabled: Boolean = false

    private var minZoom: Float = 0.25f
    private var maxZoom: Float = 8.0f
    private var canvasBackgroundColor: Int = LIGHT_CANVAS_BG
    private var lastInputEventTimeMs: Long = 0L

    // Hold-to-Snap state
    private var holdAnchorScreenX: Float = 0f
    private var holdAnchorScreenY: Float = 0f
    private var snappedFromHandwriting: Boolean = false
    private val shapeSnapRunnable = Runnable { attemptAutoShapeSnap() }

    // Dedicated shape tool drag origin
    private var shapeStartLocalX: Float = 0f
    private var shapeStartLocalY: Float = 0f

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
                cancelShapeSnapTimer()
                snappedFromHandwriting = false

                val docX = viewport.screenToWorldX(screenX)
                val docY = viewport.screenToWorldY(screenY)

                // Laser Pointer is strictly transient & works even over locked/hidden layers
                if (activeTool == ToolType.LASER) {
                    overlay.nowMs = SystemClock.uptimeMillis()
                    overlay.laser.begin(docX, docY, overlay.nowMs, overlay.laserMode == LaserMode.DOT)
                    postInvalidateOnAnimation()
                    return
                }

                val target = resolveTargetPage(docX, docY) ?: return

                when (activeTool) {
                    ToolType.LASSO -> beginLassoGesture(target, docX, docY)
                    ToolType.SHAPES -> beginDedicatedShapeGesture(target, docX, docY)
                    ToolType.TEXT -> handleTextToolTap(target, docX, docY)
                    ToolType.PDF_SELECT -> beginPdfTextSelectGesture(docX, docY)
                    ToolType.PEN, ToolType.PENCIL, ToolType.HIGHLIGHTER -> {
                        beginFreehandStrokeGesture(target, screenX, screenY, docX, docY)
                    }
                    else -> Unit
                }
            }

            override fun onStrokePoint(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                val docX = viewport.screenToWorldX(screenX)
                val docY = viewport.screenToWorldY(screenY)

                if (activeTool == ToolType.LASER) {
                    overlay.nowMs = SystemClock.uptimeMillis()
                    overlay.laser.move(docX, docY, overlay.nowMs, overlay.laserMode == LaserMode.DOT)
                    postInvalidateOnAnimation()
                    return
                }

                if (activeTool == ToolType.PDF_SELECT) {
                    updatePdfTextSelectGesture(docX, docY)
                    return
                }

                if (activeTool == ToolType.LASSO) {
                    updateLassoGesture(docX, docY)
                    return
                }

                if (activeTool == ToolType.SHAPES || snappedFromHandwriting) {
                    updateActiveShapeDrag(docX, docY)
                    return
                }

                if (!activeStroke.isActive) return
                if (smoother.shouldAcceptScreenPoint(screenX, screenY)) {
                    val localX = docX - activeStroke.targetOriginDocX
                    val localY = docY - activeStroke.targetOriginDocY
                    activeStroke.pointBuffer.append(localX, localY)
                    invalidate()
                }
                if (autoShapeSnapEnabled) {
                    val movedFromAnchor = hypot(
                        (screenX - holdAnchorScreenX).toDouble(),
                        (screenY - holdAnchorScreenY).toDouble(),
                    ).toFloat()
                    if (movedFromAnchor > SHAPE_SNAP_STILL_RADIUS_DP * density) {
                        holdAnchorScreenX = screenX
                        holdAnchorScreenY = screenY
                        scheduleShapeSnapTimer()
                    }
                }
            }

            override fun onStrokeCommit(eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                cancelShapeSnapTimer()

                if (activeTool == ToolType.LASER) {
                    overlay.laser.end()
                    postInvalidateOnAnimation()
                    return
                }

                if (activeTool == ToolType.PDF_SELECT) {
                    commitPdfTextSelectGesture()
                    return
                }

                if (activeTool == ToolType.LASSO) {
                    commitLassoGesture()
                    return
                }

                if (activeTool == ToolType.SHAPES || snappedFromHandwriting) {
                    commitActiveShape()
                    snappedFromHandwriting = false
                    return
                }

                commitFreehandStroke()
            }

            override fun onStrokeCancel() {
                cancelShapeSnapTimer()
                snappedFromHandwriting = false
                if (activeTool == ToolType.LASER) {
                    overlay.laser.end()
                }
                if (activeTool == ToolType.PDF_SELECT) {
                    cancelPdfTextSelectGesture()
                }
                if (activeTool == ToolType.LASSO) {
                    cancelLassoGesture()
                }
                activeStroke.isActive = false
                activeStroke.pointBuffer.reset()
                overlay.activeShape.isActive = false
                overlay.activeShape.shape = null
                invalidate()
            }

            override fun onEraseBegin(screenX: Float, screenY: Float, eventTimeMs: Long) {
                lastInputEventTimeMs = eventTimeMs
                eraseInitialRemovedById.clear()
                eraseCreatedIds.clear()
                eraseCurrentCreatedById.clear()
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
                if (eraseInitialRemovedById.isNotEmpty()) {
                    val removedList = eraseInitialRemovedById.values.toList()
                    val addedList = eraseCurrentCreatedById.values.toList()
                    val erasedPageId = if (isMultiPageMode) currentErasePageId else infinitePageId
                    eraseInitialRemovedById.clear()
                    eraseCreatedIds.clear()
                    eraseCurrentCreatedById.clear()
                    currentErasePageId = ""

                    val action = if (addedList.isEmpty() && removedList.all { it is StrokeElement }) {
                        @Suppress("UNCHECKED_CAST")
                        CanvasAction.RemoveStrokes(removedList as List<StrokeElement>)
                    } else {
                        CanvasAction.ReplaceElements(removed = removedList, added = addedList)
                    }
                    val walRecord = if (addedList.isEmpty()) {
                        WalRecord.RemoveStrokes(removedList.map { it.id })
                    } else {
                        WalRecord.ReplaceElements(
                            removeIds = removedList.map { it.id },
                            addElements = addedList,
                        )
                    }

                    if (isMultiPageMode && erasedPageId.isNotEmpty()) {
                        recordMultiPageAction(erasedPageId, action)
                    } else {
                        infiniteUndoRedo.record(action)
                    }
                    notifyHistoryChanged()
                    if (erasedPageId.isNotEmpty()) {
                        engineListener?.onWalEvent(erasedPageId, walRecord)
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
                notifyLassoSelectionScreenBounds()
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
                notifyLassoSelectionScreenBounds()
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
                notifyLassoSelectionScreenBounds()
                commitViewportState()
            }

            override fun onTwoFingerTap() {
                engineListener?.onTwoFingerTap()
            }

            override fun onThreeFingerTap() {
                engineListener?.onThreeFingerTap()
            }

            override fun onHandDoubleTap(screenX: Float, screenY: Float) {
                engineListener?.onHandDoubleTap()
            }
        },
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setWillNotDraw(false)
        touchController.guardEdgeBufferPx = 16f * density
        touchController.antiTeleportJumpPx = 110f * density
        touchController.antiTeleportWindowMs = 40L
        touchController.multiFingerTapSlopPx = 16f * density
    }

    fun attachDependencies(
        memoryGovernor: MemoryGovernor,
        performanceMonitor: PerformanceMonitor,
        pdfController: PdfDocumentController,
        pageStorage: PageStorageManager,
        listener: EngineListener,
        imageBitmapCache: ImageBitmapCache? = null,
        pdfTextLayoutExtractor: com.bodybth.notelab.core.pdf.PdfTextLayoutExtractor? = null,
    ) {
        this.memoryGovernorRef = memoryGovernor
        this.imageBitmapCache = imageBitmapCache
        this.pdfTextLayoutExtractor = pdfTextLayoutExtractor
        if (renderer == null) {
            renderer = CanvasRendererFactory.create(
                memoryGovernor = memoryGovernor,
                imageBitmapCache = imageBitmapCache,
                useFrontBuffered = useFrontBufferedRenderer,
                onTileReady = { postInvalidateOnAnimation() },
            )
        }
        if (pdfTileCache == null) {
            pdfTileCache = PdfTileCache(
                memoryGovernor = memoryGovernor,
                pdfController = pdfController,
                onTileReady = {
                    postInvalidateOnAnimation()
                },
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

    // ---- Document & Page Loading ----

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
        infiniteLayers = LayerOperations.normalized(snapshot.layers, snapshot.pageId)
        infiniteLayersVersion++
        ensureActiveLayerId(snapshot.pageId, infiniteLayers)

        infiniteElementsById.clear()
        for (element in snapshot.elements) {
            infiniteElementsById[element.id] = element
        }
        infiniteSpatialGrid.rebuildElements(infiniteElementsById.values)
        infiniteUndoRedo.clear()
        clearTransientDrawingState()

        viewport.viewportX = initialViewportX
        viewport.viewportY = initialViewportY
        viewport.zoom = initialZoom.coerceIn(minZoom, maxZoom)

        renderer?.onSceneReloaded()
        notifyHistoryChanged()
        notifyActivePageLayers()
        invalidate()
    }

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
                pendingJumpPageIndex = currentActivePageIndex
            }
            multiPageUndoStack.clear()
            multiPageRedoStack.clear()
            clearTransientDrawingState()
        } else {
            currentActivePageIndex = currentActivePageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        }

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

        layoutEngine.getPage(currentActivePageIndex)?.let { lp ->
            ensurePageInkLoaded(lp.page.id)
        }
        notifyHistoryChanged()
        notifyActivePageLayers()
        invalidate()
    }

    private fun clearTransientDrawingState() {
        cancelShapeSnapTimer()
        activeStroke.isActive = false
        activeStroke.pointBuffer.reset()
        overlay.activeShape.isActive = false
        overlay.activeShape.shape = null
        overlay.lasso.clearSelection()
        overlay.laser.clear()
        hiddenElementIds.clear()
        eraserCursor.isVisible = false
        notifyLassoSelectionScreenBounds()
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
        if (pageStorage?.isPageQuarantined(pageId) == true) return null
        if (!isMultiPageMode) {
            if (infinitePageId.isEmpty() || infinitePageId != pageId) return null
            return PageSnapshot(
                pageId = infinitePageId,
                layers = (infiniteLayers.ifEmpty { listOf(Layer.createDefault(infinitePageId)) }).toList(),
                elements = infiniteElementsById.values.toList(),
            )
        }
        return pageInkCache[pageId]?.toSnapshot()
    }

    fun buildAllDirtySnapshots(): List<PageSnapshot> {
        if (!isMultiPageMode) {
            return buildSnapshotForPage(infinitePageId)?.let { listOf(it) } ?: emptyList()
        }
        val storage = pageStorage
        return pageInkCache.values
            .filter { entry -> storage?.isPageQuarantined(entry.pageId) != true }
            .map { it.toSnapshot() }
    }

    fun resetPageAfterCorruptionRecovery(freshSnapshot: PageSnapshot) {
        if (!isMultiPageMode) {
            if (infinitePageId == freshSnapshot.pageId) {
                loadInfinitePageSnapshot(
                    snapshot = freshSnapshot,
                    initialViewportX = viewport.viewportX,
                    initialViewportY = viewport.viewportY,
                    initialZoom = viewport.zoom,
                )
            }
        } else {
            val normLayers = LayerOperations.normalized(freshSnapshot.layers, freshSnapshot.pageId)
            val entry = PageInkEntry(pageId = freshSnapshot.pageId, layers = normLayers)
            pageInkCache[freshSnapshot.pageId] = entry
            if (freshSnapshot.pageId == getCurrentPageId()) {
                notifyActivePageLayers()
            }
            renderer?.clearCache()
            invalidate()
        }
    }

    // ---- Tool & Settings Updates ----

    fun updateActiveTool(
        toolType: ToolType,
        brushConfig: BrushConfig,
        eraserRadiusPx: Float,
        eraserMode: EraserMode = EraserMode.STROKE,
        eraserHighlighterOnly: Boolean = false,
        shapeType: ShapeType = ShapeType.LINE,
        shapeColorArgb: Int = 0xFF1A1C1E.toInt(),
        shapeWidthPx: Float = 3.5f,
        shapeOpacity: Float = 1.0f,
        shapeFillEnabled: Boolean = false,
        laserMode: LaserMode = LaserMode.TRAIL,
        laserColorArgb: Int = 0xFFE53935.toInt(),
        zoomLocked: Boolean,
    ) {
        if (this.activeTool == ToolType.LASSO && toolType != ToolType.LASSO && overlay.lasso.hasSelection) {
            clearLassoSelection()
        }
        if (this.activeTool == ToolType.PDF_SELECT && toolType != ToolType.PDF_SELECT && activePdfTextSelection != null) {
            clearPdfTextSelection()
        }
        this.activeTool = toolType
        this.currentBrush = brushConfig
        this.eraserRadiusPx = eraserRadiusPx
        this.eraserMode = eraserMode
        this.eraserHighlighterOnly = eraserHighlighterOnly
        this.shapeType = shapeType
        this.shapeColorArgb = shapeColorArgb
        this.shapeWidthPx = shapeWidthPx
        this.shapeOpacity = shapeOpacity
        this.shapeFillEnabled = shapeFillEnabled
        overlay.laserMode = laserMode
        overlay.laserColorArgb = laserColorArgb
        touchController.activeTool = toolType
        touchController.zoomLocked = zoomLocked
    }

    fun setWristGuardRect(rect: ScreenRect?) {
        touchController.wristGuardRect = rect
    }

    fun updateUserSettings(settings: UserSettings) {
        touchController.antiPalmGraceMs = settings.antiPalmGraceMs
        touchController.antiPalmDistancePx = settings.antiPalmDistanceDp * density
        touchController.zoomLockBlocksPan = settings.zoomLockBlocksPan
        autoShapeSnapEnabled = settings.autoShapeSnapEnabled
        autoShapeSnapHoldMs = settings.autoShapeSnapHoldMs.coerceIn(200L, 1000L)
        minZoom = settings.minZoom.coerceIn(0.1f, 1.0f)
        maxZoom = settings.maxZoom.coerceIn(2.0f, 16.0f)
        viewport.zoom = viewport.zoom.coerceIn(minZoom, maxZoom)
        pdfTileCache?.setRenderQuality(settings.pdfRenderQuality)

        val freeChanged = freeMovementOfPaper != settings.freeMovementOfPaper
        freeMovementOfPaper = settings.freeMovementOfPaper
        slideToAddNewPage = settings.slideToAddNewPage
        autoAddPageAtBottom = settings.autoAddPageAtBottom
        if (useFrontBufferedRenderer != settings.useFrontBufferedRenderer) {
            useFrontBufferedRenderer = settings.useFrontBufferedRenderer
            val gov = memoryGovernorRef
            if (gov != null && renderer != null) {
                renderer?.release()
                renderer = CanvasRendererFactory.create(
                    memoryGovernor = gov,
                    imageBitmapCache = imageBitmapCache,
                    useFrontBuffered = useFrontBufferedRenderer,
                    onTileReady = { postInvalidateOnAnimation() },
                )
                invalidate()
            }
        }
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

    fun fitCurrentPageToWidth() {
        if (width <= 0 || height <= 0) return
        if (isMultiPageMode) {
            jumpToPage(currentActivePageIndex, preserveZoom = false)
        } else {
            resetZoomTo100()
        }
    }

    fun resetZoomTo100() {
        if (width <= 0 || height <= 0) return
        val centerDocX = viewport.screenToWorldX(width * 0.5f)
        val centerDocY = viewport.screenToWorldY(height * 0.5f)
        viewport.zoom = 1.0f.coerceIn(minZoom, maxZoom)
        viewport.viewportX = centerDocX - (width * 0.5f) / viewport.zoom
        viewport.viewportY = centerDocY - (height * 0.5f) / viewport.zoom
        if (isMultiPageMode) clampMultiPageViewport()
        notifyLassoSelectionScreenBounds()
        commitViewportState()
        invalidate()
    }

    private fun commitExternalElement(pageId: String, element: Element) {
        if (isMultiPageMode) {
            val entry = getOrCreateInkEntry(pageId)
            entry.elementsById[element.id] = element
            entry.spatialGrid.insertElement(element)
            val action = if (element is StrokeElement) CanvasAction.AddStroke(element) else CanvasAction.AddElement(element)
            recordMultiPageAction(pageId, action)
        } else {
            infiniteElementsById[element.id] = element
            infiniteSpatialGrid.insertElement(element)
            renderer?.onElementCommitted(element)
            val action = if (element is StrokeElement) CanvasAction.AddStroke(element) else CanvasAction.AddElement(element)
            infiniteUndoRedo.record(action)
        }
        notifyHistoryChanged()
        if (pageId.isNotEmpty()) {
            val wal = if (element is StrokeElement) WalRecord.AddStroke(element) else WalRecord.AddElement(element)
            engineListener?.onWalEvent(pageId, wal)
        }
        if (element is StrokeElement) {
            maybeTriggerAutoAddPage(pageId, element.boundingBox.bottom)
        }
        invalidate()
    }

    // ---- Multi-Layer Management API ----

    fun getCurrentPageId(): String =
        if (!isMultiPageMode) infinitePageId else layoutEngine.getPage(currentActivePageIndex)?.page?.id.orEmpty()

    fun getCurrentPageLayers(): Pair<List<Layer>, String> {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return emptyList<Layer>() to ""
        val layers = getLayersForPage(pageId)
        val activeId = ensureActiveLayerId(pageId, layers)
        return layers to activeId
    }

    fun selectActiveLayer(layerId: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val layers = getLayersForPage(pageId)
        if (layers.any { it.id == layerId }) {
            activeLayerIdByPage[pageId] = layerId
            notifyActivePageLayers()
        }
    }

    fun addLayer() {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val (next, created) = LayerOperations.addLayer(prev, pageId)
        if (created == null) {
            engineListener?.onBlockedByLayerState("Maximum ${Layer.MAX_LAYERS_PER_PAGE} layers per page")
            return
        }
        activeLayerIdByPage[pageId] = created.id
        commitLayerChange(pageId, prev, next)
    }

    fun renameLayer(layerId: String, newName: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val next = LayerOperations.renameLayer(prev, layerId, newName)
        if (next != prev) commitLayerChange(pageId, prev, next)
    }

    fun toggleLayerVisibility(layerId: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val next = LayerOperations.toggleVisibility(prev, layerId)
        commitLayerChange(pageId, prev, next)
    }

    fun toggleLayerLock(layerId: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val next = LayerOperations.toggleLock(prev, layerId)
        commitLayerChange(pageId, prev, next)
    }

    fun setLayerOpacity(layerId: String, opacity: Float) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val next = LayerOperations.setOpacity(prev, layerId, opacity)
        commitLayerChange(pageId, prev, next)
    }

    fun moveLayer(layerId: String, delta: Int) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val next = LayerOperations.moveLayer(prev, layerId, delta, pageId)
        if (next != prev) commitLayerChange(pageId, prev, next)
    }

    fun clearLayer(layerId: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val elements = getElementsMapForPage(pageId)
        val toRemove = elements.values.filter { it.layerId == layerId }
        if (toRemove.isEmpty()) return
        applyElementReplacement(pageId, removed = toRemove, added = emptyList())
    }

    fun mergeLayerDown(layerId: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val elements = getElementsMapForPage(pageId)
        val merged = LayerOperations.mergeDown(prev, elements.values, layerId, pageId) ?: return
        activeLayerIdByPage[pageId] = merged.targetLayerId
        commitLayerChange(
            pageId = pageId,
            prevLayers = prev,
            nextLayers = merged.nextLayers,
            removedElements = merged.removedElements,
            addedElements = merged.addedElements,
        )
    }

    fun deleteLayer(layerId: String) {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val prev = getLayersForPage(pageId)
        val (nextLayers, deleted) = LayerOperations.deleteLayer(prev, layerId, pageId)
        if (!deleted) {
            engineListener?.onBlockedByLayerState("Cannot delete the last remaining layer")
            return
        }
        val elements = getElementsMapForPage(pageId)
        val removedOnLayer = elements.values.filter { it.layerId == layerId }
        if (activeLayerIdByPage[pageId] == layerId) {
            activeLayerIdByPage[pageId] = nextLayers.last().id
        }
        commitLayerChange(
            pageId = pageId,
            prevLayers = prev,
            nextLayers = nextLayers,
            removedElements = removedOnLayer,
            addedElements = emptyList(),
        )
    }

    /**
     * Generates lightweight `96×96` preview bitmaps for the active page's layers while the
     * Layers Panel is open. Caller MUST recycle all returned bitmaps on panel dismiss.
     */
    fun renderCurrentPageLayerThumbnails(sizePx: Int = 96): Map<String, Bitmap> {
        val activeRenderer = renderer ?: return emptyMap()
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return emptyMap()
        val layers = getLayersForPage(pageId)
        val elements = getElementsMapForPage(pageId).values
        val pageBounds = if (isMultiPageMode) {
            layoutEngine.getPage(currentActivePageIndex)?.let { lp ->
                WorldBounds(0f, 0f, lp.contentWidth, lp.contentHeight)
            }
        } else null
        val darkBg = if (isMultiPageMode) smartDarkMode else canvasBackgroundColor == DARK_CANVAS_BG
        val result = LinkedHashMap<String, Bitmap>(layers.size)
        for (layer in layers) {
            val bmp = when (activeRenderer) {
                is StandardDualLayerRenderer -> activeRenderer.renderLayerThumbnail(layer, elements, pageBounds, sizePx, darkBg)
                is FrontBufferedCanvasRenderer -> activeRenderer.renderLayerThumbnail(layer, elements, pageBounds, sizePx, darkBg)
                else -> null
            }
            if (bmp != null) {
                result[layer.id] = bmp
            }
        }
        return result
    }

    private fun commitLayerChange(
        pageId: String,
        prevLayers: List<Layer>,
        nextLayers: List<Layer>,
        removedElements: List<Element> = emptyList(),
        addedElements: List<Element> = emptyList(),
    ) {
        setLayersForPage(pageId, nextLayers)
        if (removedElements.isNotEmpty() || addedElements.isNotEmpty()) {
            val map = getElementsMapForPage(pageId)
            val grid = getSpatialGridForPage(pageId)
            for (r in removedElements) {
                map.remove(r.id)
                grid.remove(r.id)
            }
            for (a in addedElements) {
                map[a.id] = a
                grid.insertElement(a)
            }
        }
        if (!isMultiPageMode) {
            infiniteLayersVersion++
            renderer?.onSceneReloaded()
            infiniteUndoRedo.record(CanvasAction.SetLayers(prevLayers, nextLayers, removedElements, addedElements))
        } else {
            recordMultiPageAction(pageId, CanvasAction.SetLayers(prevLayers, nextLayers, removedElements, addedElements))
        }

        notifyHistoryChanged()
        notifyActivePageLayers()
        engineListener?.onWalEvent(pageId, WalRecord.SetLayers(nextLayers))
        if (removedElements.isNotEmpty() || addedElements.isNotEmpty()) {
            engineListener?.onWalEvent(
                pageId,
                WalRecord.ReplaceElements(
                    removeIds = removedElements.map { it.id },
                    addElements = addedElements,
                ),
            )
        }
        invalidate()
    }

    // ---- Lasso Selection Bar Actions ----

    fun clearLassoSelection() {
        overlay.lasso.clearSelection()
        if (hiddenElementIds.isNotEmpty()) {
            hiddenElementIds.clear()
            if (!isMultiPageMode) renderer?.onSceneReloaded()
        }
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun lassoCopy() {
        if (!overlay.lasso.hasSelection) return
        NoteLabClipboard.copy(overlay.lasso.originalElements)
    }

    fun lassoCut() {
        if (!overlay.lasso.hasSelection) return
        NoteLabClipboard.copy(overlay.lasso.originalElements)
        lassoDelete()
    }

    fun lassoDelete() {
        val pageId = overlay.lasso.selectedPageId ?: return
        val toRemove = overlay.lasso.originalElements
        if (toRemove.isEmpty()) return
        clearLassoSelection()
        applyElementReplacement(pageId, removed = toRemove, added = emptyList())
    }

    fun lassoDuplicate() {
        val pageId = overlay.lasso.selectedPageId ?: return
        val originals = overlay.lasso.originalElements
        if (originals.isEmpty()) return
        val offset = 28f / viewport.zoom.coerceIn(0.5f, 4f)
        val groupRemap = HashMap<String, String>()
        val clones = originals.map { el ->
            val remappedGroup = el.groupId?.let { oldGid ->
                groupRemap.getOrPut(oldGid) { "grp_${UUID.randomUUID().toString().take(8)}" }
            }
            el.cloneWithNewId(newId = UUID.randomUUID().toString(), targetLayerId = el.layerId)
                .withGroup(remappedGroup)
                .transformed(dx = offset, dy = offset, scale = 1f, rotationRad = 0f, pivotX = 0f, pivotY = 0f)
        }
        applyElementReplacement(pageId, removed = emptyList(), added = clones)
        overlay.lasso.setSelection(pageId, clones)
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun lassoGroup() {
        val pageId = overlay.lasso.selectedPageId ?: return
        val originals = overlay.lasso.originalElements
        if (originals.size < 2) return
        val newGroupId = "grp_${UUID.randomUUID().toString().take(8)}"
        val grouped = originals.map { it.withGroup(newGroupId) }
        applyElementReplacement(pageId, removed = originals, added = grouped)
        overlay.lasso.setSelection(pageId, grouped)
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun lassoUngroup() {
        val pageId = overlay.lasso.selectedPageId ?: return
        val originals = overlay.lasso.originalElements
        if (originals.isEmpty()) return
        val ungrouped = originals.map { it.withGroup(null) }
        applyElementReplacement(pageId, removed = originals, added = ungrouped)
        overlay.lasso.setSelection(pageId, ungrouped)
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun updateSelectedTextElement(newText: String) {
        val pageId = overlay.lasso.selectedPageId ?: return
        val currentTextEl = overlay.lasso.singleSelectedTextElement ?: return
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) {
            lassoDelete()
            return
        }
        val updated = currentTextEl.withText(trimmed)
        applyElementReplacement(pageId, removed = listOf(currentTextEl), added = listOf(updated))
        overlay.lasso.setSelection(pageId, listOf(updated))
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun updateTextElement(pageId: String, updated: com.bodybth.notelab.core.model.TextElement) {
        val map = getElementsMapForPage(pageId)
        val existing = map[updated.id]
        if (updated.text.isBlank()) {
            if (existing != null) {
                applyElementReplacement(pageId, removed = listOf(existing), added = emptyList())
                if (overlay.lasso.selectedPageId == pageId && updated.id in overlay.lasso.selectedIds) {
                    clearLassoSelection()
                }
            }
            invalidate()
            return
        }
        val removed = if (existing != null) listOf(existing) else emptyList()
        applyElementReplacement(pageId, removed = removed, added = listOf(updated))
        if (overlay.lasso.selectedPageId == pageId && updated.id in overlay.lasso.selectedIds) {
            overlay.lasso.setSelection(pageId, listOf(updated))
            notifyLassoSelectionScreenBounds()
        }
        invalidate()
    }

    fun insertImageAsset(
        assetId: String,
        naturalWidthPx: Int,
        naturalHeightPx: Int,
    ): Boolean {
        val centerDocX = viewport.screenToWorldX(width * 0.5f)
        val centerDocY = viewport.screenToWorldY(height * 0.5f)
        val target = resolveTargetPage(centerDocX, centerDocY) ?: return false
        val activeLayer = requireEditableActiveLayer(target.pageId) ?: return false

        val aspect = (naturalHeightPx.coerceAtLeast(1).toFloat() / naturalWidthPx.coerceAtLeast(1).toFloat())
            .coerceIn(0.15f, 6f)
        val visibleWorldW = (width.coerceAtLeast(300) / viewport.zoom.coerceAtLeast(0.25f))
        val targetW = (visibleWorldW * 0.45f).coerceIn(120f, 520f)
        val targetH = (targetW * aspect).coerceIn(60f, 640f)
        val localX = (centerDocX - target.originDocX) - targetW * 0.5f
        val localY = (centerDocY - target.originDocY) - targetH * 0.5f

        val imageEl = com.bodybth.notelab.core.model.ImageElement(
            id = UUID.randomUUID().toString(),
            layerId = activeLayer.id,
            assetId = assetId,
            x = localX,
            y = localY,
            widthWorld = targetW,
            heightWorld = targetH,
            opacity = 1f,
        )
        applyElementReplacement(target.pageId, removed = emptyList(), added = listOf(imageEl))
        overlay.lassoOriginDocX = target.originDocX
        overlay.lassoOriginDocY = target.originDocY
        overlay.lassoDarkPaper = target.isDarkPaper
        overlay.lasso.setSelection(target.pageId, listOf(imageEl))
        notifyLassoSelectionScreenBounds()
        invalidate()
        return true
    }

    /**
     * Captures ONLY the cropped rectangle [cropRect] from this canvas view into a bounded
     * `<= 1600px` offscreen bitmap (zero full-screen bitmap bloat) for Slide Crop & Paste.
     */
    fun captureScreenCropBitmap(cropRect: ScreenRect): android.graphics.Bitmap? {
        if (width <= 0 || height <= 0) return null
        val left = cropRect.left.coerceIn(0f, (width - 1).toFloat())
        val top = cropRect.top.coerceIn(0f, (height - 1).toFloat())
        val right = cropRect.right.coerceIn(left + 8f, width.toFloat())
        val bottom = cropRect.bottom.coerceIn(top + 8f, height.toFloat())
        val cropW = (right - left).coerceAtLeast(8f)
        val cropH = (bottom - top).coerceAtLeast(8f)
        val maxSide = maxOf(cropW, cropH)
        val scale = if (maxSide > 1600f) 1600f / maxSide else 1f
        val outW = (cropW * scale).toInt().coerceIn(8, 1600)
        val outH = (cropH * scale).toInt().coerceIn(8, 1600)

        return runCatching {
            val bmp = android.graphics.Bitmap.createBitmap(outW, outH, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.save()
            canvas.scale(scale, scale)
            canvas.translate(-left, -top)
            draw(canvas)
            canvas.restore()
            bmp
        }.getOrNull()
    }

    /**
     * Non-destructively crops the currently selected [ImageElement] using a screen-space crop rect.
     */
    fun cropSelectedImageElement(cropScreenRect: ScreenRect): Boolean {
        val pageId = overlay.lasso.selectedPageId ?: return false
        val imageEl = overlay.lasso.singleSelectedImageElement ?: return false

        val imgLeftScreen = viewport.worldToScreenX(overlay.lassoOriginDocX + imageEl.x)
        val imgTopScreen = viewport.worldToScreenY(overlay.lassoOriginDocY + imageEl.y)
        val imgRightScreen = viewport.worldToScreenX(overlay.lassoOriginDocX + imageEl.x + imageEl.widthWorld)
        val imgBottomScreen = viewport.worldToScreenY(overlay.lassoOriginDocY + imageEl.y + imageEl.heightWorld)

        val imgScreenW = (imgRightScreen - imgLeftScreen).coerceAtLeast(1f)
        val imgScreenH = (imgBottomScreen - imgTopScreen).coerceAtLeast(1f)

        val relL = ((cropScreenRect.left - imgLeftScreen) / imgScreenW).coerceIn(0f, 0.95f)
        val relT = ((cropScreenRect.top - imgTopScreen) / imgScreenH).coerceIn(0f, 0.95f)
        val relR = ((cropScreenRect.right - imgLeftScreen) / imgScreenW).coerceIn(relL + 0.05f, 1f)
        val relB = ((cropScreenRect.bottom - imgTopScreen) / imgScreenH).coerceIn(relT + 0.05f, 1f)

        // Compose with any existing cropRect cleanly
        val prev = imageEl.cropRect ?: com.bodybth.notelab.core.model.NormalizedCropRect.FULL
        val prevW = prev.right - prev.left
        val prevH = prev.bottom - prev.top
        val composed = com.bodybth.notelab.core.model.NormalizedCropRect(
            left = prev.left + relL * prevW,
            top = prev.top + relT * prevH,
            right = prev.left + relR * prevW,
            bottom = prev.top + relB * prevH,
        ).clamped()

        val newX = imageEl.x + relL * imageEl.widthWorld
        val newY = imageEl.y + relT * imageEl.heightWorld
        val newW = ((relR - relL) * imageEl.widthWorld).coerceAtLeast(24f)
        val newH = ((relB - relT) * imageEl.heightWorld).coerceAtLeast(24f)

        val updated = imageEl.copy(
            x = newX,
            y = newY,
            widthWorld = newW,
            heightWorld = newH,
            cropRect = composed.takeUnless { it.isFullImage },
            boundingBox = com.bodybth.notelab.core.model.ImageElement.computeImageBounds(
                newX, newY, newW, newH, imageEl.rotationDeg,
            ),
        )
        applyElementReplacement(pageId, removed = listOf(imageEl), added = listOf(updated))
        overlay.lasso.setSelection(pageId, listOf(updated))
        notifyLassoSelectionScreenBounds()
        invalidate()
        return true
    }

    fun insertStickyNoteAtCenter(
        colorArgb: Int = com.bodybth.notelab.core.model.StickyNoteElement.COLOR_YELLOW,
    ): Pair<String, com.bodybth.notelab.core.model.StickyNoteElement>? {
        val centerDocX = viewport.screenToWorldX(width * 0.5f)
        val centerDocY = viewport.screenToWorldY(height * 0.5f)
        val target = resolveTargetPage(centerDocX, centerDocY) ?: return null
        val activeLayer = requireEditableActiveLayer(target.pageId) ?: return null

        val localX = (centerDocX - target.originDocX) - com.bodybth.notelab.core.model.StickyNoteElement.COLLAPSED_BADGE_SIZE * 0.5f
        val localY = (centerDocY - target.originDocY) - com.bodybth.notelab.core.model.StickyNoteElement.COLLAPSED_BADGE_SIZE * 0.5f
        val note = com.bodybth.notelab.core.model.StickyNoteElement(
            id = UUID.randomUUID().toString(),
            layerId = activeLayer.id,
            x = localX,
            y = localY,
            title = "Study Note",
            body = "",
            noteColorArgb = colorArgb,
            textColorArgb = com.bodybth.notelab.core.model.StickyNoteElement.DEFAULT_TEXT_COLOR,
            isCollapsed = false,
        )
        applyElementReplacement(target.pageId, removed = emptyList(), added = listOf(note))
        invalidate()
        return target.pageId to note
    }

    fun updateStickyNoteElement(pageId: String, updated: com.bodybth.notelab.core.model.StickyNoteElement) {
        val existing = getElementsMapForPage(pageId)[updated.id]
        val removed = if (existing != null) listOf(existing) else emptyList()
        applyElementReplacement(pageId, removed = removed, added = listOf(updated))
        if (overlay.lasso.selectedPageId == pageId && updated.id in overlay.lasso.selectedIds) {
            overlay.lasso.setSelection(pageId, listOf(updated))
            notifyLassoSelectionScreenBounds()
        }
        invalidate()
    }

    fun deleteElementById(pageId: String, elementId: String) {
        val existing = getElementsMapForPage(pageId)[elementId] ?: return
        applyElementReplacement(pageId, removed = listOf(existing), added = emptyList())
        if (overlay.lasso.selectedPageId == pageId && elementId in overlay.lasso.selectedIds) {
            clearLassoSelection()
        }
        invalidate()
    }

    fun pasteExternalText(rawText: String, colorArgb: Int = currentBrush.colorArgb): Boolean {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return false
        val centerDocX = viewport.screenToWorldX(width * 0.5f)
        val centerDocY = viewport.screenToWorldY(height * 0.5f)
        val target = resolveTargetPage(centerDocX, centerDocY) ?: return false
        val activeLayer = requireEditableActiveLayer(target.pageId) ?: return false

        val fontSize = (18f / viewport.zoom.coerceIn(0.6f, 2.5f)).coerceIn(12f, 36f)
        val boxWidth = (280f / viewport.zoom.coerceIn(0.7f, 2.2f)).coerceIn(160f, 440f)
        val estH = com.bodybth.notelab.core.model.TextElement.computeUnrotatedHeight(cleaned, boxWidth, fontSize)
        val localX = (centerDocX - target.originDocX) - boxWidth * 0.5f
        val localY = (centerDocY - target.originDocY) - estH * 0.5f

        val textEl = com.bodybth.notelab.core.model.TextElement(
            id = UUID.randomUUID().toString(),
            layerId = activeLayer.id,
            text = cleaned,
            x = localX,
            y = localY,
            widthWorld = boxWidth,
            fontSizeWorld = fontSize,
            colorArgb = if (target.isDarkPaper && StrokePaintHelper.isDarkColor(colorArgb)) {
                0xFFF1F5F9.toInt()
            } else {
                colorArgb
            },
            opacity = 1f,
        )
        applyElementReplacement(target.pageId, removed = emptyList(), added = listOf(textEl))
        overlay.lassoOriginDocX = target.originDocX
        overlay.lassoOriginDocY = target.originDocY
        overlay.lassoDarkPaper = target.isDarkPaper
        overlay.lasso.setSelection(target.pageId, listOf(textEl))
        notifyLassoSelectionScreenBounds()
        invalidate()
        return true
    }

    fun lassoUpdateStyle(newColorArgb: Int? = null, newWidthWorld: Float? = null) {
        val pageId = overlay.lasso.selectedPageId ?: return
        val originals = overlay.lasso.originalElements
        if (originals.isEmpty()) return
        val updated = originals.map { it.withStyle(newColorArgb, newWidthWorld) }
        applyElementReplacement(pageId, removed = originals, added = updated)
        overlay.lasso.setSelection(pageId, updated)
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun lassoMoveToLayer(targetLayerId: String) {
        val pageId = overlay.lasso.selectedPageId ?: return
        val layers = getLayersForPage(pageId)
        val target = layers.firstOrNull { it.id == targetLayerId } ?: return
        if (!target.isEditable) {
            engineListener?.onBlockedByLayerState("Target layer is locked or hidden")
            return
        }
        val originals = overlay.lasso.originalElements
        if (originals.isEmpty()) return
        val moved = originals.map { it.withLayer(targetLayerId) }
        applyElementReplacement(pageId, removed = originals, added = moved)
        overlay.lasso.setSelection(pageId, moved)
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    fun lassoPaste() {
        if (!NoteLabClipboard.hasContent.value) return
        val centerDocX = viewport.screenToWorldX(width * 0.5f)
        val centerDocY = viewport.screenToWorldY(height * 0.5f)
        val target = resolveTargetPage(centerDocX, centerDocY) ?: return
        val activeLayer = requireEditableActiveLayer(target.pageId) ?: return
        val pasted = NoteLabClipboard.createPastedElements(
            targetCenterX = centerDocX - target.originDocX,
            targetCenterY = centerDocY - target.originDocY,
            targetLayerId = activeLayer.id,
        )
        if (pasted.isEmpty()) return
        applyElementReplacement(target.pageId, removed = emptyList(), added = pasted)
        overlay.lassoOriginDocX = target.originDocX
        overlay.lassoOriginDocY = target.originDocY
        overlay.lassoDarkPaper = target.isDarkPaper
        overlay.lasso.setSelection(target.pageId, pasted)
        notifyLassoSelectionScreenBounds()
        invalidate()
    }

    private fun applyElementReplacement(
        pageId: String,
        removed: List<Element>,
        added: List<Element>,
    ) {
        val map = getElementsMapForPage(pageId)
        val grid = getSpatialGridForPage(pageId)
        for (r in removed) {
            map.remove(r.id)
            grid.remove(r.id)
        }
        for (a in added) {
            map[a.id] = a
            grid.insertElement(a)
        }
        if (!isMultiPageMode) {
            if (removed.isNotEmpty()) renderer?.onElementsRemoved(removed)
            for (a in added) renderer?.onElementCommitted(a)
            infiniteUndoRedo.record(CanvasAction.ReplaceElements(removed, added))
        } else {
            recordMultiPageAction(pageId, CanvasAction.ReplaceElements(removed, added))
        }
        notifyHistoryChanged()
        engineListener?.onWalEvent(
            pageId,
            WalRecord.ReplaceElements(removeIds = removed.map { it.id }, addElements = added),
        )
        invalidate()
    }

    // ---- Undo / Redo / Clear / Stress Test ----

    fun undo() {
        clearLassoSelection()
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
        clearLassoSelection()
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

    data class ClearPageResult(
        val pageId: String,
        val removedIds: List<String>,
        val skippedLockedCount: Int,
    )

    /**
     * Authoritative Erase All / Clear Page:
     * - Removes ALL elements of ALL types (`Stroke`, `Shape`, `Text`, `Image`, `StickyNote`)
     *   across all unlocked visible layers of the current page (never relying on viewport queries).
     * - Immediately clears [SpatialGrid] and evicts EVERY cached tile across ALL LOD zoom buckets.
     * - Records one single atomic Undo/Redo action + WAL delta so Undo restores everything cleanly.
     */
    fun clearCurrentPage(): ClearPageResult? {
        clearLassoSelection()
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return null
        val map = getElementsMapForPage(pageId)
        if (map.isEmpty()) return null

        val layers = getLayersForPage(pageId)
        val editableLayerIds = layers.filter { it.isEditable }.map { it.id }.toSet()
        val allElements = map.values.toList()
        val toRemove = ArrayList<Element>(allElements.size)
        val toKeep = ArrayList<Element>()
        for (el in allElements) {
            if (editableLayerIds.isEmpty() || el.layerId in editableLayerIds) {
                toRemove.add(el)
            } else {
                toKeep.add(el)
            }
        }
        if (toRemove.isEmpty()) {
            engineListener?.onBlockedByLayerState("All elements are on locked or hidden layers")
            return ClearPageResult(pageId = pageId, removedIds = emptyList(), skippedLockedCount = toKeep.size)
        }

        val grid = getSpatialGridForPage(pageId)
        map.clear()
        grid.clear()
        for (kept in toKeep) {
            map[kept.id] = kept
            grid.insertElement(kept)
        }

        val removedIds = toRemove.map { it.id }
        val clearedEntirePage = toKeep.isEmpty()
        val action: CanvasAction = if (clearedEntirePage && toRemove.all { it is StrokeElement }) {
            @Suppress("UNCHECKED_CAST")
            CanvasAction.ClearPage(toRemove as List<StrokeElement>)
        } else {
            CanvasAction.ReplaceElements(removed = toRemove, added = emptyList())
        }
        if (!isMultiPageMode) {
            infiniteUndoRedo.record(action)
        } else {
            recordMultiPageAction(pageId, action)
        }

        // Evict ALL cached tiles across ALL LOD zoom buckets immediately
        renderer?.clearCache()
        notifyHistoryChanged()
        val walRecord = if (clearedEntirePage) {
            WalRecord.ClearPage
        } else {
            WalRecord.ReplaceElements(removeIds = removedIds, addElements = emptyList())
        }
        engineListener?.onWalEvent(pageId, walRecord)
        invalidate()
        return ClearPageResult(
            pageId = pageId,
            removedIds = removedIds,
            skippedLockedCount = toKeep.size,
        )
    }

    /**
     * Synchronizes an `Erase All` performed on another Split Screen pane showing the exact same
     * document & page, immediately clearing matching elements, [SpatialGrid], and ALL LOD tiles.
     */
    fun applyExternalPageClear(pageId: String, removedIds: List<String>) {
        if (pageId.isEmpty() || removedIds.isEmpty()) return
        clearLassoSelection()
        if (!isMultiPageMode) {
            if (infinitePageId != pageId) return
            val idSet = removedIds.toHashSet()
            for (id in idSet) {
                if (infiniteElementsById.remove(id) != null) {
                    infiniteSpatialGrid.remove(id)
                }
            }
            if (infiniteElementsById.isEmpty()) {
                infiniteSpatialGrid.clear()
            }
            renderer?.clearCache()
            invalidate()
        } else {
            val entry = pageInkCache[pageId] ?: return
            for (id in removedIds) {
                if (entry.elementsById.remove(id) != null) {
                    entry.spatialGrid.remove(id)
                }
            }
            if (entry.elementsById.isEmpty()) {
                entry.spatialGrid.clear()
            }
            renderer?.clearCache()
            invalidate()
        }
    }

    fun clearTileCache() {
        renderer?.clearCache()
        pdfTileCache?.clear()
        invalidate()
    }

    /**
     * Generates [count] stress-test strokes off the Main thread ([Dispatchers.Default]) and applies
     * them cleanly without stalling UI buttons or input.
     */
    fun generateStressTestStrokesAsync(count: Int = 5_000, onComplete: (Int) -> Unit) {
        val targetPageId: String
        val centerX: Float
        val centerY: Float
        val spread: Float
        val layerId: String

        if (isMultiPageMode) {
            val lp = layoutEngine.getPage(currentActivePageIndex)
            if (lp == null) {
                onComplete(0)
                return
            }
            targetPageId = lp.page.id
            centerX = lp.contentWidth * 0.5f
            centerY = lp.contentHeight * 0.5f
            spread = minOf(lp.contentWidth, lp.contentHeight) * 0.9f
            layerId = ensureActiveLayerId(targetPageId, getLayersForPage(targetPageId))
        } else {
            targetPageId = infinitePageId
            centerX = viewport.screenToWorldX(width * 0.5f)
            centerY = viewport.screenToWorldY(height * 0.5f)
            spread = 3_600f
            layerId = ensureActiveLayerId(infinitePageId, infiniteLayers)
        }

        val scope = viewScope
        if (scope == null) {
            onComplete(generateStressTestStrokes(count))
            return
        }

        scope.launch {
            val generated = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                buildStressTestStrokeList(count, centerX, centerY, spread, layerId)
            }
            val total = applyGeneratedStressStrokes(targetPageId, generated)
            onComplete(total)
        }
    }

    fun generateStressTestStrokes(count: Int = 5_000): Int {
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
            layerId = ensureActiveLayerId(targetPageId, getLayersForPage(targetPageId))
        } else {
            targetPageId = infinitePageId
            centerX = viewport.screenToWorldX(width * 0.5f)
            centerY = viewport.screenToWorldY(height * 0.5f)
            spread = 3_600f
            layerId = ensureActiveLayerId(infinitePageId, infiniteLayers)
        }
        val generated = buildStressTestStrokeList(count, centerX, centerY, spread, layerId)
        return applyGeneratedStressStrokes(targetPageId, generated)
    }

    private fun applyGeneratedStressStrokes(targetPageId: String, added: List<StrokeElement>): Int {
        val entry = if (isMultiPageMode) getOrCreateInkEntry(targetPageId) else null
        for (i in added.indices) {
            val stroke = added[i]
            if (entry != null) {
                entry.elementsById[stroke.id] = stroke
                entry.spatialGrid.insertElement(stroke)
            } else {
                infiniteElementsById[stroke.id] = stroke
                infiniteSpatialGrid.insertElement(stroke)
            }
        }
        renderer?.clearCache()
        if (targetPageId.isNotEmpty()) {
            engineListener?.onWalEvent(targetPageId, WalRecord.RestoreStrokes(added))
        }
        invalidate()
        return entry?.elementsById?.size ?: infiniteElementsById.size
    }

    private fun buildStressTestStrokeList(
        count: Int,
        centerX: Float,
        centerY: Float,
        spread: Float,
        layerId: String,
    ): List<StrokeElement> {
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
            added.add(
                StrokeElement(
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
                ),
            )
        }
        return added
    }

    // ---- Direct On-Canvas Sticky Note In-Place Toggle / Edit Tap Handling ----

    private enum class StickyDirectAction {
        TOGGLE_COLLAPSE,
        OPEN_EDIT,
    }

    private data class PendingStickyTap(
        val pointerId: Int,
        val downScreenX: Float,
        val downScreenY: Float,
        val pageId: String,
        val noteId: String,
        val action: StickyDirectAction,
        var exceededSlop: Boolean = false,
    )

    private var pendingStickyTap: PendingStickyTap? = null
    private val collapsedStickyDrag: CollapsedStickyDragController by lazy {
        CollapsedStickyDragController(touchSlopPx = 8f * density)
    }
    private var lastExpandedStickyTapMs: Long = 0L
    private var lastExpandedStickyTapId: String? = null
    private var lastExpandedStickyTapPageId: String? = null

    /**
     * Toggles a Sticky Note's collapsed state **directly in-place at its exact `(x, y)` origin**,
     * invalidating both old and new world bounds so tiles update immediately with full Undo/Redo + WAL.
     */
    fun toggleStickyNoteCollapsed(pageId: String, noteId: String): Boolean {
        val existing = getElementsMapForPage(pageId)[noteId] as? com.bodybth.notelab.core.model.StickyNoteElement
            ?: return false
        val toggled = existing.toggleCollapsed()
        applyElementReplacement(pageId, removed = listOf(existing), added = listOf(toggled))
        if (overlay.lasso.selectedPageId == pageId && noteId in overlay.lasso.selectedIds) {
            overlay.lasso.setSelection(pageId, listOf(toggled))
            notifyLassoSelectionScreenBounds()
        }
        invalidate()
        return true
    }

    private fun clearCollapsedStickyDragVisuals() {
        val orig = collapsedStickyDrag.originalNote
        if (orig != null) {
            hiddenElementIds.remove(orig.id)
            renderer?.invalidateWorldBounds(orig.boundingBox.expandedBy(12f))
        }
        overlay.draggedStickyNote = null
        collapsedStickyDrag.cancel()
    }

    private fun tryHandleStickyNoteDirectTap(event: MotionEvent): Boolean {
        if (activeTool == ToolType.ERASER || activeTool == ToolType.LASER || activeTool == ToolType.PDF_SELECT) {
            pendingStickyTap = null
            if (collapsedStickyDrag.isActive) clearCollapsedStickyDragVisuals()
            return false
        }

        // 1. Active collapsed Sticky Note tap-vs-drag gesture (8dp slop)
        if (collapsedStickyDrag.isActive) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(collapsedStickyDrag.pointerId)
                    if (idx >= 0) {
                        val justStartedDrag = collapsedStickyDrag.onMove(
                            screenX = event.getX(idx),
                            screenY = event.getY(idx),
                            zoom = viewport.zoom,
                        )
                        if (justStartedDrag) {
                            val orig = collapsedStickyDrag.originalNote
                            if (orig != null) {
                                hiddenElementIds.add(orig.id)
                                renderer?.invalidateWorldBounds(orig.boundingBox.expandedBy(12f))
                            }
                        }
                        if (collapsedStickyDrag.isDragging) {
                            overlay.draggedStickyNote = collapsedStickyDrag.previewNote
                            invalidate()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!collapsedStickyDrag.isDragging) {
                        clearCollapsedStickyDragVisuals()
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    val upIdx = event.actionIndex
                    if (event.getPointerId(upIdx) == collapsedStickyDrag.pointerId) {
                        val origBeforeFinish = collapsedStickyDrag.originalNote
                        val wasDragging = collapsedStickyDrag.isDragging
                        val outcome = collapsedStickyDrag.onUp()
                        overlay.draggedStickyNote = null
                        if (origBeforeFinish != null && wasDragging) {
                            hiddenElementIds.remove(origBeforeFinish.id)
                        }
                        when (outcome) {
                            is CollapsedStickyDragController.DragOutcome.DragMoved -> {
                                applyElementReplacement(
                                    pageId = outcome.pageId,
                                    removed = listOf(outcome.original),
                                    added = listOf(outcome.moved),
                                )
                                if (overlay.lasso.selectedPageId == outcome.pageId && outcome.original.id in overlay.lasso.selectedIds) {
                                    overlay.lasso.setSelection(outcome.pageId, listOf(outcome.moved))
                                    notifyLassoSelectionScreenBounds()
                                }
                                invalidate()
                            }
                            is CollapsedStickyDragController.DragOutcome.TapToExpand -> {
                                if (
                                    activeTool == ToolType.LASSO &&
                                    !(overlay.lasso.selectedPageId == outcome.pageId && outcome.note.id in overlay.lasso.selectedIds)
                                ) {
                                    // 1-tap Lasso selection of collapsed sticky note
                                    val lp = if (isMultiPageMode) {
                                        layoutEngine.getPageById(outcome.pageId)
                                    } else {
                                        null
                                    }
                                    overlay.lassoOriginDocX = lp?.originDocX ?: 0f
                                    overlay.lassoOriginDocY = lp?.originDocY ?: 0f
                                    overlay.lassoDarkPaper = if (lp != null) {
                                        if (lp.page.isPdfPage) smartDarkMode else lp.page.paperTint.isDark
                                    } else {
                                        false
                                    }
                                    overlay.lasso.setSelection(outcome.pageId, listOf(outcome.note))
                                    notifyLassoSelectionScreenBounds()
                                    invalidate()
                                } else {
                                    toggleStickyNoteCollapsed(outcome.pageId, outcome.note.id)
                                }
                            }
                            CollapsedStickyDragController.DragOutcome.None -> Unit
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    clearCollapsedStickyDragVisuals()
                    invalidate()
                    return true
                }
                else -> return true
            }
        }

        // 2. Active expanded-note header button / double-tap tracking
        val activeTap = pendingStickyTap
        if (activeTap != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(activeTap.pointerId)
                    if (idx >= 0) {
                        val slop = 14f * density
                        val dx = event.getX(idx) - activeTap.downScreenX
                        val dy = event.getY(idx) - activeTap.downScreenY
                        if (dx * dx + dy * dy > slop * slop) {
                            activeTap.exceededSlop = true
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    activeTap.exceededSlop = true
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    val upIdx = event.actionIndex
                    if (event.getPointerId(upIdx) == activeTap.pointerId) {
                        pendingStickyTap = null
                        if (!activeTap.exceededSlop) {
                            when (activeTap.action) {
                                StickyDirectAction.TOGGLE_COLLAPSE -> {
                                    toggleStickyNoteCollapsed(activeTap.pageId, activeTap.noteId)
                                }
                                StickyDirectAction.OPEN_EDIT -> {
                                    val note = getElementsMapForPage(activeTap.pageId)[activeTap.noteId]
                                        as? com.bodybth.notelab.core.model.StickyNoteElement
                                    if (note != null) {
                                        engineListener?.onOpenStickyNote(activeTap.pageId, note)
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pendingStickyTap = null
                    return true
                }
                else -> return true
            }
        }

        if (event.actionMasked != MotionEvent.ACTION_DOWN || event.pointerCount != 1) {
            return false
        }
        val sx = event.getX(0)
        val sy = event.getY(0)
        if (touchController.wristGuardRect?.contains(sx, sy) == true) {
            return false
        }

        val docX = viewport.screenToWorldX(sx)
        val docY = viewport.screenToWorldY(sy)
        val target = resolveTargetPage(docX, docY) ?: return false
        val localX = docX - target.originDocX
        val localY = docY - target.originDocY

        val pageLayers = getLayersForPage(target.pageId)
        val visibleEditableLayerIds = pageLayers
            .filter { it.isEditable }
            .map { it.id }
            .toSet()
        val elements = getElementsMapForPage(target.pageId).values.toList()
        val padWorld = (6f * density) / viewport.zoom.coerceAtLeast(0.25f)

        // Check topmost sticky notes first (reverse insertion order)
        for (i in elements.size - 1 downTo 0) {
            val note = elements[i] as? com.bodybth.notelab.core.model.StickyNoteElement ?: continue
            if (visibleEditableLayerIds.isNotEmpty() && note.layerId !in visibleEditableLayerIds) continue

            if (note.isCollapsed) {
                val badge = note.collapsedBadgeBounds().expandedBy(padWorld)
                if (localX in badge.left..badge.right && localY in badge.top..badge.bottom) {
                    val layerAlpha = pageLayers.firstOrNull { it.id == note.layerId }?.opacity ?: 1f
                    overlay.draggedStickyOriginDocX = target.originDocX
                    overlay.draggedStickyOriginDocY = target.originDocY
                    overlay.draggedStickyLayerOpacity = layerAlpha
                    collapsedStickyDrag.begin(
                        pointerId = event.getPointerId(0),
                        pageId = target.pageId,
                        note = note,
                        downScreenX = sx,
                        downScreenY = sy,
                    )
                    return true
                }
            } else {
                val colBtn = note.collapseButtonBounds().expandedBy(padWorld)
                if (localX in colBtn.left..colBtn.right && localY in colBtn.top..colBtn.bottom) {
                    pendingStickyTap = PendingStickyTap(
                        pointerId = event.getPointerId(0),
                        downScreenX = sx,
                        downScreenY = sy,
                        pageId = target.pageId,
                        noteId = note.id,
                        action = StickyDirectAction.TOGGLE_COLLAPSE,
                    )
                    return true
                }
                val editBtn = note.editButtonBounds().expandedBy(padWorld)
                if (localX in editBtn.left..editBtn.right && localY in editBtn.top..editBtn.bottom) {
                    pendingStickyTap = PendingStickyTap(
                        pointerId = event.getPointerId(0),
                        downScreenX = sx,
                        downScreenY = sy,
                        pageId = target.pageId,
                        noteId = note.id,
                        action = StickyDirectAction.OPEN_EDIT,
                    )
                    return true
                }
                // Double-tap on expanded sticky note body -> open editor cleanly
                val bodyBounds = note.boundingBox
                if (localX in bodyBounds.left..bodyBounds.right && localY in bodyBounds.top..bodyBounds.bottom) {
                    val now = SystemClock.uptimeMillis()
                    if (
                        lastExpandedStickyTapId == note.id &&
                        lastExpandedStickyTapPageId == target.pageId &&
                        now - lastExpandedStickyTapMs <= 380L
                    ) {
                        lastExpandedStickyTapId = null
                        lastExpandedStickyTapMs = 0L
                        pendingStickyTap = PendingStickyTap(
                            pointerId = event.getPointerId(0),
                            downScreenX = sx,
                            downScreenY = sy,
                            pageId = target.pageId,
                            noteId = note.id,
                            action = StickyDirectAction.OPEN_EDIT,
                        )
                        return true
                    } else {
                        lastExpandedStickyTapId = note.id
                        lastExpandedStickyTapPageId = target.pageId
                        lastExpandedStickyTapMs = now
                    }
                }
            }
        }
        return false
    }

    // ---- Android View Lifecycle & Draw ----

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
            notifyLassoSelectionScreenBounds()
            postInvalidateOnAnimation()
        } else if (lastFlingX != 0 || lastFlingY != 0) {
            lastFlingX = 0
            lastFlingY = 0
            commitViewportState()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            engineListener?.onPaneFocused()
        }
        if (tryHandleStickyNoteDirectTap(event)) {
            return true
        }
        return touchController.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val activeRenderer = renderer ?: return

        overlay.nowMs = SystemClock.uptimeMillis()
        val laserNeedsNextFrame = overlay.laser.pruneExpired(overlay.nowMs)

        if (isMultiPageMode) {
            val surround = if (smartDarkMode || canvasBackgroundColor == DARK_CANVAS_BG) {
                PDF_SURROUND_DARK
            } else {
                PDF_SURROUND_LIGHT
            }
            var totalLoadedElements = 0
            for (entry in pageInkCache.values) {
                totalLoadedElements += entry.elementsById.size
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
                    if (existing == null) ensurePageInkLoaded(pageId)
                    existing?.spatialGrid
                },
                pageLayersProvider = { pageId -> pageInkCache[pageId]?.layers },
                totalLoadedStrokes = totalLoadedElements,
                activeStroke = activeStroke,
                eraserCursor = eraserCursor,
                overlay = overlay,
                hiddenElementIds = hiddenElementIds,
                surroundColor = surround,
                statsOut = renderStats,
            )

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
                elementsSnapshotProvider = { ArrayList(infiniteElementsById.values) },
                layers = infiniteLayers,
                layersVersion = infiniteLayersVersion,
                totalStrokes = infiniteElementsById.size,
                activeStroke = activeStroke,
                eraserCursor = eraserCursor,
                overlay = overlay,
                hiddenElementIds = hiddenElementIds,
                backgroundColor = canvasBackgroundColor,
                statsOut = renderStats,
                computeVisibleCount = performanceMonitor?.isEnabled == true,
            )
        }

        if (laserNeedsNextFrame) {
            postInvalidateOnAnimation()
        }

        performanceMonitor?.recordFrameDrawn(
            lastInputEventTimeMs = lastInputEventTimeMs,
            totalStrokes = renderStats.totalStrokes,
            visibleStrokes = renderStats.visibleStrokes,
        )
    }

    /**
     * Releases all GPU/RAM tile bitmaps, PDF tile caches, and loaded page ink entries immediately
     * (used by strict Tab Virtualization and Split-Screen pane dismissal).
     */
    fun releaseResources() {
        cancelShapeSnapTimer()
        scroller.forceFinished(true)
        viewScope?.cancel()
        viewScope = null
        pdfTileCache?.release()
        pdfTileCache = null
        renderer?.release()
        renderer = null
        pageInkCache.clear()
        infiniteElementsById.clear()
        infiniteSpatialGrid.clear()
        overlay.lasso.clearSelection()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        releaseResources()
    }

    // ---- Internal Drawing / Shape / Lasso / Zoom Box Gesture Helpers ----

    private data class ResolvedPage(
        val pageId: String,
        val originDocX: Float,
        val originDocY: Float,
        val isDarkPaper: Boolean,
    )

    private fun resolveTargetPage(docX: Float, docY: Float): ResolvedPage? {
        return if (isMultiPageMode) {
            val lp = layoutEngine.findTargetPageForPoint(docX, docY) ?: return null
            ensurePageInkLoaded(lp.page.id)
            updateCurrentPageIndexIfChanged(lp.index)
            ResolvedPage(
                pageId = lp.page.id,
                originDocX = lp.originDocX,
                originDocY = lp.originDocY,
                isDarkPaper = if (lp.page.isPdfPage) smartDarkMode else lp.page.paperTint.isDark,
            )
        } else {
            ResolvedPage(
                pageId = infinitePageId,
                originDocX = 0f,
                originDocY = 0f,
                isDarkPaper = false,
            )
        }
    }

    private fun requireEditableActiveLayer(pageId: String): Layer? {
        val layers = getLayersForPage(pageId)
        val active = resolveActiveLayerForPage(pageId, layers) ?: return null
        if (active.isLocked) {
            engineListener?.onBlockedByLayerState("Active layer \"${active.name}\" is locked")
            return null
        }
        if (!active.isVisible) {
            engineListener?.onBlockedByLayerState("Active layer \"${active.name}\" is hidden")
            return null
        }
        return active
    }

    private fun beginFreehandStrokeGesture(
        target: ResolvedPage,
        screenX: Float,
        screenY: Float,
        docX: Float,
        docY: Float,
    ) {
        val layer = requireEditableActiveLayer(target.pageId) ?: return
        smoother.reset()
        smoother.shouldAcceptScreenPoint(screenX, screenY)

        val worldWidth = StrokePaintHelper.computeWorldWidth(
            widthPx = currentBrush.widthPx,
            zoom = viewport.zoom,
            adaptiveWidth = currentBrush.adaptiveWidth,
        )
        activeStroke.isActive = true
        activeStroke.targetPageId = target.pageId
        activeStroke.targetOriginDocX = target.originDocX
        activeStroke.targetOriginDocY = target.originDocY
        activeStroke.toolType = currentBrush.toolType
        activeStroke.colorArgb = currentBrush.colorArgb
        activeStroke.widthWorld = worldWidth
        activeStroke.opacity = currentBrush.opacity
        activeStroke.softness = currentBrush.softness
        activeStroke.isDarkPaper = target.isDarkPaper
        activeStroke.layerOpacity = layer.opacity
        activeStroke.pointBuffer.reset()
        activeStroke.pointBuffer.append(docX - target.originDocX, docY - target.originDocY)

        if (autoShapeSnapEnabled) {
            holdAnchorScreenX = screenX
            holdAnchorScreenY = screenY
            scheduleShapeSnapTimer()
        }
        invalidate()
    }

    private fun commitFreehandStroke() {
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
        val layerId = ensureActiveLayerId(targetPageId, getLayersForPage(targetPageId))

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

        commitExternalElement(targetPageId, stroke)
    }

    private fun scheduleShapeSnapTimer() {
        removeCallbacks(shapeSnapRunnable)
        postDelayed(shapeSnapRunnable, autoShapeSnapHoldMs)
    }

    private fun cancelShapeSnapTimer() {
        removeCallbacks(shapeSnapRunnable)
    }

    private fun attemptAutoShapeSnap() {
        if (!autoShapeSnapEnabled || !activeStroke.isActive) return
        val count = activeStroke.pointBuffer.pointCount
        if (count < 5) return
        val recognized = ShapeRecognizer.recognize(activeStroke.pointBuffer.rawArray, count) ?: return

        val pageId = activeStroke.targetPageId
        val layerId = ensureActiveLayerId(pageId, getLayersForPage(pageId))
        val snapped = ShapeElement(
            id = UUID.randomUUID().toString(),
            layerId = layerId,
            shapeType = recognized.shapeType,
            colorArgb = activeStroke.colorArgb,
            widthWorld = activeStroke.widthWorld,
            opacity = activeStroke.opacity,
            fillEnabled = false,
            startX = recognized.startX,
            startY = recognized.startY,
            endX = recognized.endX,
            endY = recognized.endY,
            rotationDeg = recognized.rotationDeg,
        )

        snappedFromHandwriting = true
        shapeStartLocalX = recognized.startX
        shapeStartLocalY = recognized.startY
        overlay.activeShape.isActive = true
        overlay.activeShape.targetPageId = pageId
        overlay.activeShape.targetOriginDocX = activeStroke.targetOriginDocX
        overlay.activeShape.targetOriginDocY = activeStroke.targetOriginDocY
        overlay.activeShape.layerOpacity = activeStroke.layerOpacity
        overlay.activeShape.shape = snapped

        activeStroke.isActive = false
        activeStroke.pointBuffer.reset()
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        invalidate()
    }

    private fun beginDedicatedShapeGesture(target: ResolvedPage, docX: Float, docY: Float) {
        val layer = requireEditableActiveLayer(target.pageId) ?: return
        val localX = docX - target.originDocX
        val localY = docY - target.originDocY
        shapeStartLocalX = localX
        shapeStartLocalY = localY

        val worldWidth = StrokePaintHelper.computeWorldWidth(
            widthPx = shapeWidthPx,
            zoom = viewport.zoom,
            adaptiveWidth = currentBrush.adaptiveWidth,
        )
        overlay.activeShape.isActive = true
        overlay.activeShape.targetPageId = target.pageId
        overlay.activeShape.targetOriginDocX = target.originDocX
        overlay.activeShape.targetOriginDocY = target.originDocY
        overlay.activeShape.layerOpacity = layer.opacity
        overlay.activeShape.shape = ShapeElement(
            id = UUID.randomUUID().toString(),
            layerId = layer.id,
            shapeType = shapeType,
            colorArgb = shapeColorArgb,
            widthWorld = worldWidth,
            opacity = shapeOpacity,
            fillEnabled = shapeFillEnabled && shapeType.supportsFill,
            fillColorArgb = shapeColorArgb,
            startX = localX,
            startY = localY,
            endX = localX,
            endY = localY,
        )
        invalidate()
    }

    private fun updateActiveShapeDrag(docX: Float, docY: Float) {
        val current = overlay.activeShape.shape ?: return
        if (!overlay.activeShape.isActive) return
        val rawEndX = docX - overlay.activeShape.targetOriginDocX
        val rawEndY = docY - overlay.activeShape.targetOriginDocY

        val (finalEndX, finalEndY) = if (
            current.shapeType == ShapeType.LINE ||
            current.shapeType == ShapeType.ARROW ||
            current.shapeType == ShapeType.DOUBLE_ARROW
        ) {
            ShapeRecognizer.snapAngleIfClose(shapeStartLocalX, shapeStartLocalY, rawEndX, rawEndY, thresholdDeg = 8f)
        } else {
            rawEndX to rawEndY
        }

        overlay.activeShape.shape = current.copy(
            endX = finalEndX,
            endY = finalEndY,
            boundingBox = ShapeElement.computeShapeBounds(
                current.shapeType,
                current.startX,
                current.startY,
                finalEndX,
                finalEndY,
                current.widthWorld,
                current.rotationDeg,
            ),
        )
        invalidate()
    }

    private fun commitActiveShape() {
        val shape = overlay.activeShape.shape
        val pageId = overlay.activeShape.targetPageId
        overlay.activeShape.isActive = false
        overlay.activeShape.shape = null

        if (shape == null || pageId.isEmpty()) {
            invalidate()
            return
        }
        val dragDist = hypot((shape.endX - shape.startX).toDouble(), (shape.endY - shape.startY).toDouble()).toFloat()
        if (dragDist < 4f) {
            invalidate()
            return
        }
        commitExternalElement(pageId, shape)
    }

    private fun beginLassoGesture(target: ResolvedPage, docX: Float, docY: Float) {
        val localX = docX - target.originDocX
        val localY = docY - target.originDocY

        if (overlay.lasso.hasSelection && overlay.lasso.selectedPageId == target.pageId) {
            val handleRadiusWorld = (22f * density) / viewport.zoom.coerceAtLeast(0.1f)
            val handle = overlay.lasso.hitTestHandle(localX, localY, handleRadiusWorld)
            if (handle != LassoController.DragHandle.NONE) {
                overlay.lasso.beginTransform(handle, localX, localY)
                hiddenElementIds.clear()
                hiddenElementIds.addAll(overlay.lasso.selectedIds)
                if (!isMultiPageMode) {
                    renderer?.invalidateWorldBounds(overlay.lasso.baseBounds.expandedBy(16f))
                }
                invalidate()
                return
            }
        }

        val editableIds = getLayersForPage(target.pageId).filter { it.isEditable }.map { it.id }.toSet()
        if (editableIds.isEmpty()) {
            engineListener?.onBlockedByLayerState("All layers are locked or hidden")
            return
        }
        clearLassoSelection()
        overlay.lassoOriginDocX = target.originDocX
        overlay.lassoOriginDocY = target.originDocY
        overlay.lassoDarkPaper = target.isDarkPaper
        overlay.lasso.beginLoop(localX, localY, target.pageId)
        invalidate()
    }

    private fun updateLassoGesture(docX: Float, docY: Float) {
        val localX = docX - overlay.lassoOriginDocX
        val localY = docY - overlay.lassoOriginDocY
        if (overlay.lasso.isTransforming) {
            overlay.lasso.updateTransform(localX, localY)
            notifyLassoSelectionScreenBounds()
            invalidate()
        } else if (overlay.lasso.isDrawingLoop) {
            overlay.lasso.appendLoopPoint(localX, localY)
            invalidate()
        }
    }

    private fun commitLassoGesture() {
        val lasso = overlay.lasso
        if (lasso.isTransforming) {
            val pageId = lasso.selectedPageId
            val originals = lasso.originalElements
            val hasChange = lasso.hasPendingTransform()
            val transformed = if (hasChange) lasso.commitTransformedElements() else {
                lasso.resetTransform()
                originals
            }
            hiddenElementIds.clear()
            if (hasChange && pageId != null && originals.isNotEmpty()) {
                applyElementReplacement(pageId, removed = originals, added = transformed)
            } else if (!isMultiPageMode) {
                renderer?.invalidateWorldBounds(lasso.baseBounds.expandedBy(16f))
            }
            notifyLassoSelectionScreenBounds()
            invalidate()
            return
        }

        if (lasso.isDrawingLoop) {
            val pageId = lasso.selectedPageId ?: getCurrentPageId()
            val editableIds = getLayersForPage(pageId).filter { it.isEditable }.map { it.id }.toSet()
            val candidates = getElementsMapForPage(pageId).values.toList()
            val tapExtentWorld = (18f * density) / viewport.zoom.coerceAtLeast(0.1f)
            val selected = lasso.finishLoopAndSelect(pageId, candidates, editableIds, tapMaxWorldExtent = tapExtentWorld)
            notifyLassoSelectionScreenBounds()
            invalidate()
        }
    }

    private fun handleTextToolTap(target: ResolvedPage, docX: Float, docY: Float) {
        val pageId = target.pageId
        val localX = docX - target.originDocX
        val localY = docY - target.originDocY
        val editableIds = getLayersForPage(pageId).filter { it.isEditable }.map { it.id }.toSet()
        val candidates = getElementsMapForPage(pageId).values.toList()
        val hitRadius = (16f * density) / viewport.zoom.coerceAtLeast(0.2f)

        // 1. Tap existing TextElement or StickyNoteElement -> open its editor directly
        val hit = LassoController.selectBySingleTap(localX, localY, hitRadius, candidates, editableIds)
        val existingText = hit.firstOrNull { it is com.bodybth.notelab.core.model.TextElement } as? com.bodybth.notelab.core.model.TextElement
        if (existingText != null) {
            engineListener?.onOpenTextEditor(pageId, existingText)
            return
        }
        val existingSticky = hit.firstOrNull { it is com.bodybth.notelab.core.model.StickyNoteElement } as? com.bodybth.notelab.core.model.StickyNoteElement
        if (existingSticky != null) {
            engineListener?.onOpenStickyNote(pageId, existingSticky)
            return
        }

        // 2. Tap empty canvas -> place a new TextElement draft at tapped location and open editor
        val activeLayer = requireEditableActiveLayer(pageId) ?: return
        val fontSize = (18f / viewport.zoom.coerceIn(0.6f, 2.5f)).coerceIn(12f, 36f)
        val boxWidth = (260f / viewport.zoom.coerceIn(0.7f, 2.2f)).coerceIn(150f, 420f)
        val colorArgb = if (target.isDarkPaper && StrokePaintHelper.isDarkColor(currentBrush.colorArgb)) {
            0xFFF1F5F9.toInt()
        } else {
            currentBrush.colorArgb
        }
        val draft = com.bodybth.notelab.core.model.TextElement(
            id = UUID.randomUUID().toString(),
            layerId = activeLayer.id,
            text = "",
            x = localX,
            y = localY,
            widthWorld = boxWidth,
            fontSizeWorld = fontSize,
            colorArgb = colorArgb,
            opacity = 1f,
        )
        engineListener?.onOpenTextEditor(pageId, draft)
    }

    private fun cancelLassoGesture() {
        if (overlay.lasso.isTransforming) {
            overlay.lasso.resetTransform()
            hiddenElementIds.clear()
            if (!isMultiPageMode) renderer?.onSceneReloaded()
        } else if (overlay.lasso.isDrawingLoop) {
            overlay.lasso.clearSelection()
        }
        notifyLassoSelectionScreenBounds()
    }

    private fun notifyLassoSelectionScreenBounds() {
        val lasso = overlay.lasso
        if (!lasso.hasSelection) {
            engineListener?.onLassoSelectionChanged(0, null, false, null, null, null)
            return
        }
        val b = lasso.currentBounds
        val rect = ScreenRect(
            left = viewport.worldToScreenX(overlay.lassoOriginDocX + b.left),
            top = viewport.worldToScreenY(overlay.lassoOriginDocY + b.top),
            right = viewport.worldToScreenX(overlay.lassoOriginDocX + b.right),
            bottom = viewport.worldToScreenY(overlay.lassoOriginDocY + b.bottom),
        )
        engineListener?.onLassoSelectionChanged(
            selectedCount = lasso.selectedIds.size,
            screenBounds = rect,
            isGrouped = lasso.isGroupedSelection,
            editableText = lasso.singleSelectedTextElement,
            editableImage = lasso.singleSelectedImageElement,
            editableStickyNote = lasso.singleSelectedStickyNoteElement,
        )
    }

    // ---- Eraser Execution (Stroke + Partial + Highlighter Only + Locked Layer Safe) ----

    private fun performEraseAt(screenX: Float, screenY: Float) {
        val docX = viewport.screenToWorldX(screenX)
        val docY = viewport.screenToWorldY(screenY)
        val worldRadius = (eraserRadiusPx * density) / viewport.zoom
        performEraseAtDocPoint(docX, docY, worldRadius)
    }

    private fun performEraseAtDocPoint(docX: Float, docY: Float, worldRadius: Float) {
        val target = resolveTargetPage(docX, docY) ?: return
        val pageId = target.pageId
        if (isMultiPageMode && currentErasePageId.isNotEmpty() && currentErasePageId != pageId) {
            return
        }

        val layers = getLayersForPage(pageId)
        val editableIds = layers.filter { it.isEditable }.map { it.id }.toSet()
        if (editableIds.isEmpty()) return

        val localX = docX - target.originDocX
        val localY = docY - target.originDocY
        val grid = getSpatialGridForPage(pageId)
        val map = getElementsMapForPage(pageId)

        grid.hitTestElements(
            worldX = localX,
            worldY = localY,
            hitRadiusWorld = worldRadius,
            allowedLayerIds = editableIds,
            highlighterOnly = eraserHighlighterOnly,
            outHits = eraseHitScratch,
        )
        if (eraseHitScratch.isEmpty()) return

        currentErasePageId = pageId

        if (eraserMode == EraserMode.STROKE) {
            for (i in 0 until eraseHitScratch.size) {
                val hit = eraseHitScratch[i]
                if (map.remove(hit.id) != null) {
                    grid.remove(hit.id)
                    if (!eraseCreatedIds.remove(hit.id)) {
                        eraseInitialRemovedById.putIfAbsent(hit.id, hit)
                    } else {
                        eraseCurrentCreatedById.remove(hit.id)
                    }
                    if (!isMultiPageMode) {
                        renderer?.invalidateWorldBounds(hit.boundingBox)
                    }
                }
            }
        } else {
            // Geometric Partial Eraser (pure vector splitting, zero BlendMode.CLEAR)
            for (i in 0 until eraseHitScratch.size) {
                val hit = eraseHitScratch[i]
                val split = GeometricStrokeSplitter.splitElementByCircle(hit, localX, localY, worldRadius)
                if (!split.wasModified) continue

                if (map.remove(hit.id) != null) {
                    grid.remove(hit.id)
                    if (!eraseCreatedIds.remove(hit.id)) {
                        eraseInitialRemovedById.putIfAbsent(hit.id, hit)
                    } else {
                        eraseCurrentCreatedById.remove(hit.id)
                    }
                    if (!isMultiPageMode) {
                        renderer?.invalidateWorldBounds(hit.boundingBox)
                    }
                    for (piece in split.replacements) {
                        map[piece.id] = piece
                        grid.insertElement(piece)
                        eraseCreatedIds.add(piece.id)
                        eraseCurrentCreatedById[piece.id] = piece
                        if (!isMultiPageMode) {
                            renderer?.onElementCommitted(piece)
                        }
                    }
                }
            }
        }
    }

    // ---- Page Ink & Layer Lookup Helpers ----

    private fun getLayersForPage(pageId: String): List<Layer> {
        return if (!isMultiPageMode) {
            if (infiniteLayers.isEmpty()) infiniteLayers = listOf(Layer.createDefault(pageId))
            infiniteLayers
        } else {
            val entry = getOrCreateInkEntry(pageId)
            if (entry.layers.isEmpty()) entry.layers = listOf(Layer.createDefault(pageId))
            entry.layers
        }
    }

    private fun setLayersForPage(pageId: String, layers: List<Layer>) {
        val norm = LayerOperations.normalized(layers, pageId)
        if (!isMultiPageMode) {
            infiniteLayers = norm
        } else {
            getOrCreateInkEntry(pageId).layers = norm
        }
        ensureActiveLayerId(pageId, norm)
    }

    private fun getElementsMapForPage(pageId: String): LinkedHashMap<String, Element> =
        if (!isMultiPageMode) infiniteElementsById else getOrCreateInkEntry(pageId).elementsById

    private fun getSpatialGridForPage(pageId: String): SpatialGrid =
        if (!isMultiPageMode) infiniteSpatialGrid else getOrCreateInkEntry(pageId).spatialGrid

    private fun ensureActiveLayerId(pageId: String, layers: List<Layer>): String {
        val current = activeLayerIdByPage[pageId]
        if (current != null && layers.any { it.id == current }) return current
        val chosen = layers.lastOrNull { it.isEditable }?.id
            ?: layers.lastOrNull()?.id
            ?: Layer.createDefault(pageId).id
        activeLayerIdByPage[pageId] = chosen
        return chosen
    }

    private fun resolveActiveLayerForPage(pageId: String, layers: List<Layer>): Layer? {
        val id = ensureActiveLayerId(pageId, layers)
        return layers.firstOrNull { it.id == id } ?: layers.firstOrNull()
    }

    private fun notifyActivePageLayers() {
        val pageId = getCurrentPageId()
        if (pageId.isEmpty()) return
        val layers = getLayersForPage(pageId)
        val activeId = ensureActiveLayerId(pageId, layers)
        engineListener?.onLayersChanged(pageId, layers, activeId)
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
                when (val result = storage.loadPageResult(pageId)) {
                    is com.bodybth.notelab.core.storage.PageLoadResult.Success -> {
                        val snapshot = result.snapshot
                        val existing = pageInkCache[pageId]
                        val normLayers = LayerOperations.normalized(snapshot.layers, pageId)
                        val entry = existing ?: PageInkEntry(pageId = pageId, layers = normLayers)
                        entry.layers = normLayers
                        for (el in snapshot.elements) {
                            if (!entry.elementsById.containsKey(el.id)) {
                                entry.elementsById[el.id] = el
                                entry.spatialGrid.insertElement(el)
                            }
                        }
                        pageInkCache[pageId] = entry
                        evictDistantInkPagesIfNeeded(keepPageId = pageId)
                        if (pageId == getCurrentPageId()) {
                            notifyActivePageLayers()
                        }
                        invalidate()
                    }
                    com.bodybth.notelab.core.storage.PageLoadResult.NotFound -> {
                        val existing = pageInkCache[pageId]
                        if (existing == null) {
                            pageInkCache[pageId] = PageInkEntry(
                                pageId = pageId,
                                layers = listOf(Layer.createDefault(pageId)),
                            )
                            evictDistantInkPagesIfNeeded(keepPageId = pageId)
                        }
                        if (pageId == getCurrentPageId()) {
                            notifyActivePageLayers()
                        }
                        invalidate()
                    }
                    is com.bodybth.notelab.core.storage.PageLoadResult.Corrupted -> {
                        engineListener?.onPageCorrupted(result.pageId, result.backupPath, result.cause)
                    }
                }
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
        val storage = pageStorage
        val iter = pageInkCache.entries.iterator()
        while (pageInkCache.size > MAX_LOADED_INK_PAGES && iter.hasNext()) {
            val eldest = iter.next()
            if (eldest.key != keepPageId) {
                if (storage?.isPageQuarantined(eldest.key) != true) {
                    storage?.compactNowAsync(eldest.value.toSnapshot())
                }
                iter.remove()
            }
        }
    }

    // ---- Undo / Redo Execution ----

    private fun recordMultiPageAction(pageId: String, action: CanvasAction) {
        if (multiPageUndoStack.size >= 150) {
            multiPageUndoStack.removeFirst()
        }
        multiPageUndoStack.addLast(PageHistoryEntry(pageId, action))
        multiPageRedoStack.clear()
    }

    private fun inverseForUndo(action: CanvasAction): UndoRedoDelta {
        val tmp = UndoRedoManager(maxHistory = 2)
        tmp.record(action)
        return tmp.undo()!!
    }

    private fun forwardForRedo(action: CanvasAction): UndoRedoDelta {
        val tmp = UndoRedoManager(maxHistory = 2)
        tmp.record(action)
        tmp.undo()
        return tmp.redo()!!
    }

    private fun applyMultiPageDelta(pageId: String, delta: UndoRedoDelta) {
        val entry = getOrCreateInkEntry(pageId)
        delta.layersToSet?.let { newLayers ->
            entry.layers = LayerOperations.normalized(newLayers, pageId)
            ensureActiveLayerId(pageId, entry.layers)
        }
        if (delta.clearAll) {
            entry.elementsById.clear()
            entry.spatialGrid.clear()
        } else {
            for (id in delta.allIdsToRemove()) {
                if (entry.elementsById.remove(id) != null) {
                    entry.spatialGrid.remove(id)
                }
            }
            for (el in delta.allElementsToAdd()) {
                entry.elementsById[el.id] = el
                entry.spatialGrid.insertElement(el)
            }
        }
        notifyHistoryChanged()
        if (delta.layersToSet != null) notifyActivePageLayers()
        engineListener?.onWalEvent(pageId, delta.walRecord)
        delta.extraWalRecord?.let { engineListener?.onWalEvent(pageId, it) }
        invalidate()
    }

    private fun applyInfiniteUndoRedoDelta(delta: UndoRedoDelta) {
        var needsFullReload = false
        delta.layersToSet?.let { newLayers ->
            infiniteLayers = LayerOperations.normalized(newLayers, infinitePageId)
            infiniteLayersVersion++
            ensureActiveLayerId(infinitePageId, infiniteLayers)
            needsFullReload = true
        }
        if (delta.clearAll) {
            infiniteElementsById.clear()
            infiniteSpatialGrid.clear()
            needsFullReload = true
        } else {
            val removedForInvalidation = ArrayList<Element>()
            for (id in delta.allIdsToRemove()) {
                val removed = infiniteElementsById.remove(id)
                if (removed != null) {
                    infiniteSpatialGrid.remove(id)
                    removedForInvalidation.add(removed)
                }
            }
            if (removedForInvalidation.isNotEmpty() && !needsFullReload) {
                renderer?.onElementsRemoved(removedForInvalidation)
            }
            for (el in delta.allElementsToAdd()) {
                infiniteElementsById[el.id] = el
                infiniteSpatialGrid.insertElement(el)
                if (!needsFullReload) renderer?.onElementCommitted(el)
            }
        }
        if (needsFullReload) {
            renderer?.onSceneReloaded()
        }
        notifyHistoryChanged()
        if (delta.layersToSet != null) notifyActivePageLayers()
        if (infinitePageId.isNotEmpty()) {
            engineListener?.onWalEvent(infinitePageId, delta.walRecord)
            delta.extraWalRecord?.let { engineListener?.onWalEvent(infinitePageId, it) }
        }
        invalidate()
    }

    // ---- Viewport & Notebook Ergonomics ----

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
                ensurePageInkLoaded(lp.page.id)
                engineListener?.onActivePageChanged(newIndex, lp.page.id)
                notifyActivePageLayers()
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

    // ---- Phase 5.2: PDF Text Selection (Lazy Per-Page Extraction + Vector Highlight/Underline/TextBox) ----

    private var activePdfSelectPageId: String? = null
    private var activePdfSelectLayout: com.bodybth.notelab.core.pdf.PdfPageTextLayout? = null
    private var activePdfSelectAnchorIndex: Int = -1
    private var activePdfSelectDraggingHandle: Int = 0 // 0 = new drag, 1 = start handle, 2 = end handle
    private var activePdfTextSelection: com.bodybth.notelab.core.pdf.PdfTextSelectionRange? = null
    private var pdfSelectLoadJob: kotlinx.coroutines.Job? = null

    fun clearPdfTextSelection() {
        pdfSelectLoadJob?.cancel()
        pdfSelectLoadJob = null
        activePdfSelectPageId = null
        activePdfSelectLayout = null
        activePdfSelectAnchorIndex = -1
        activePdfSelectDraggingHandle = 0
        activePdfTextSelection = null
        overlay.pdfTextSelectPageId = null
        overlay.pdfTextSelectRects = emptyList()
        overlay.pdfTextStartHandleWorld = null
        overlay.pdfTextEndHandleWorld = null
        engineListener?.onPdfTextSelectionChanged(null, null)
        invalidate()
    }

    private fun beginPdfTextSelectGesture(docX: Float, docY: Float) {
        if (!isMultiPageMode) {
            engineListener?.onPdfPageHasNoSelectableText()
            return
        }
        val lp = layoutEngine.findTargetPageForPoint(docX, docY) ?: return
        val pdfSource = lp.page.pdfSourcePath ?: primaryPdfSource
        val pdfPageIdx = lp.page.pdfSourcePageIndex
        if (pdfSource == null || pdfPageIdx == null) {
            engineListener?.onPdfPageHasNoSelectableText()
            return
        }
        val extractor = pdfTextLayoutExtractor ?: return
        val localX = docX - lp.originDocX
        val localY = docY - lp.originDocY

        overlay.pdfTextSelectPageId = lp.page.id
        overlay.pdfTextSelectOriginDocX = lp.originDocX
        overlay.pdfTextSelectOriginDocY = lp.originDocY
        activePdfSelectPageId = lp.page.id

        val cached = extractor.getCached(pdfSource, pdfPageIdx, lp.page.rotation)
        if (cached != null) {
            startPdfSelectionWithLayout(cached, localX, localY)
            return
        }

        // Lazy on-demand extraction of ONLY this single PDF page on Dispatchers.IO
        pdfSelectLoadJob?.cancel()
        pdfSelectLoadJob = viewScope?.launch {
            val layout = runCatching {
                extractor.extractPageLayout(pdfSource, pdfPageIdx, lp.page.rotation)
            }.getOrNull()
            if (layout == null || !layout.hasSelectableText) {
                clearPdfTextSelection()
                engineListener?.onPdfPageHasNoSelectableText()
            } else {
                startPdfSelectionWithLayout(layout, localX, localY)
                commitPdfTextSelectGesture()
            }
        }
    }

    private fun startPdfSelectionWithLayout(
        layout: com.bodybth.notelab.core.pdf.PdfPageTextLayout,
        localX: Float,
        localY: Float,
    ) {
        if (!layout.hasSelectableText) {
            clearPdfTextSelection()
            engineListener?.onPdfPageHasNoSelectableText()
            return
        }
        activePdfSelectLayout = layout

        // Check if grabbing existing start/end handle first
        val existing = activePdfTextSelection
        val handleHitRadiusWorld = (22f * density) / viewport.zoom.coerceAtLeast(0.25f)
        if (existing != null) {
            val (shx, shy) = existing.startHandle
            val (ehx, ehy) = existing.endHandle
            if (hypot((localX - shx).toDouble(), (localY - shy).toDouble()) <= handleHitRadiusWorld) {
                activePdfSelectDraggingHandle = 1
                activePdfSelectAnchorIndex = existing.endIndex
                return
            }
            if (hypot((localX - ehx).toDouble(), (localY - ehy).toDouble()) <= handleHitRadiusWorld) {
                activePdfSelectDraggingHandle = 2
                activePdfSelectAnchorIndex = existing.startIndex
                return
            }
        }

        activePdfSelectDraggingHandle = 0
        val idx = com.bodybth.notelab.core.pdf.PdfTextSelectionHelper.findNearestGlyphIndex(layout, localX, localY)
        if (idx < 0) {
            activePdfSelectAnchorIndex = -1
            activePdfTextSelection = null
            overlay.pdfTextSelectRects = emptyList()
            overlay.pdfTextStartHandleWorld = null
            overlay.pdfTextEndHandleWorld = null
            engineListener?.onPdfTextSelectionChanged(null, null)
            invalidate()
            return
        }
        activePdfSelectAnchorIndex = idx
        applyPdfSelectionIndices(layout, idx, idx)
    }

    private fun updatePdfTextSelectGesture(docX: Float, docY: Float) {
        val layout = activePdfSelectLayout ?: return
        if (activePdfSelectAnchorIndex < 0) return
        val localX = docX - overlay.pdfTextSelectOriginDocX
        val localY = docY - overlay.pdfTextSelectOriginDocY
        val curIdx = com.bodybth.notelab.core.pdf.PdfTextSelectionHelper.findNearestGlyphIndex(
            layout = layout,
            worldX = localX,
            worldY = localY,
            maxSnapDistancePt = 160f,
        )
        if (curIdx >= 0) {
            applyPdfSelectionIndices(layout, activePdfSelectAnchorIndex, curIdx)
        }
    }

    private fun applyPdfSelectionIndices(
        layout: com.bodybth.notelab.core.pdf.PdfPageTextLayout,
        idxA: Int,
        idxB: Int,
    ) {
        val sel = com.bodybth.notelab.core.pdf.PdfTextSelectionHelper.selectGlyphRange(layout, idxA, idxB)
        activePdfTextSelection = sel
        overlay.pdfTextSelectRects = sel?.lineRects ?: emptyList()
        overlay.pdfTextStartHandleWorld = sel?.startHandle
        overlay.pdfTextEndHandleWorld = sel?.endHandle
        invalidate()
    }

    private fun commitPdfTextSelectGesture() {
        val sel = activePdfTextSelection
        val pid = activePdfSelectPageId
        activePdfSelectDraggingHandle = 0
        if (sel != null && pid != null && sel.selectedText.isNotBlank()) {
            engineListener?.onPdfTextSelectionChanged(pid, sel)
        } else {
            engineListener?.onPdfTextSelectionChanged(null, null)
        }
    }

    private fun cancelPdfTextSelectGesture() {
        activePdfSelectDraggingHandle = 0
    }

    fun applyPdfTextHighlight(colorArgb: Int, opacity: Float = 0.42f): Boolean {
        val pageId = activePdfSelectPageId ?: return false
        val sel = activePdfTextSelection ?: return false
        if (sel.lineRects.isEmpty()) return false
        val activeLayer = resolveActiveLayerForPage(pageId, getLayersForPage(pageId))
            ?.takeIf { it.isEditable } ?: return false
        val strokes = com.bodybth.notelab.core.pdf.PdfTextSelectionHelper.buildHighlightStrokes(
            layerId = activeLayer.id,
            lineRects = sel.lineRects,
            colorArgb = colorArgb,
            opacity = opacity,
        )
        if (strokes.isEmpty()) return false
        applyElementReplacement(pageId, removed = emptyList(), added = strokes)
        clearPdfTextSelection()
        return true
    }

    fun applyPdfTextUnderline(colorArgb: Int): Boolean {
        val pageId = activePdfSelectPageId ?: return false
        val sel = activePdfTextSelection ?: return false
        if (sel.lineRects.isEmpty()) return false
        val activeLayer = resolveActiveLayerForPage(pageId, getLayersForPage(pageId))
            ?.takeIf { it.isEditable } ?: return false
        val strokes = com.bodybth.notelab.core.pdf.PdfTextSelectionHelper.buildUnderlineStrokes(
            layerId = activeLayer.id,
            lineRects = sel.lineRects,
            colorArgb = colorArgb,
        )
        if (strokes.isEmpty()) return false
        applyElementReplacement(pageId, removed = emptyList(), added = strokes)
        clearPdfTextSelection()
        return true
    }

    fun applyPdfTextToTextBox(colorArgb: Int): Boolean {
        val pageId = activePdfSelectPageId ?: return false
        val sel = activePdfTextSelection ?: return false
        if (sel.selectedText.isBlank()) return false
        val activeLayer = resolveActiveLayerForPage(pageId, getLayersForPage(pageId))
            ?.takeIf { it.isEditable } ?: return false
        val textEl = com.bodybth.notelab.core.pdf.PdfTextSelectionHelper.buildTextBoxFromSelection(
            layerId = activeLayer.id,
            selectedText = sel.selectedText,
            lineRects = sel.lineRects,
            colorArgb = colorArgb,
        )
        applyElementReplacement(pageId, removed = emptyList(), added = listOf(textEl))
        clearPdfTextSelection()
        return true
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
        private const val SHAPE_SNAP_STILL_RADIUS_DP = 8f
    }
}
