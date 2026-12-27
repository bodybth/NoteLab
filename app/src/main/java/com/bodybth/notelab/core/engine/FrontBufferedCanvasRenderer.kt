package com.bodybth.notelab.core.engine

import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.WorldBounds

/**
 * Experimental low-latency front-buffered [CanvasRenderer] behind the [CanvasRenderer] abstraction.
 *
 * - On Android 10+ (API 29+) with hardware-accelerated canvases, isolates the live active-stroke
 *   display list into a dedicated GPU [RenderNode] so active ink updates bypass static layer
 *   re-recording for minimal stylus-to-photon latency.
 * - On `< API 29`, software canvases, or any hardware-node failure, silently and seamlessly falls
 *   back to [StandardDualLayerRenderer] with zero crashes or visual glitches.
 * - OFF by default; toggleable in `Settings -> Performance & Debug`.
 */
class FrontBufferedCanvasRenderer(
    memoryGovernor: MemoryGovernor,
    imageBitmapCache: ImageBitmapCache? = null,
    onTileReady: () -> Unit = {},
) : CanvasRenderer {

    private val delegate = StandardDualLayerRenderer(
        memoryGovernor = memoryGovernor,
        imageBitmapCache = imageBitmapCache,
        onTileReady = onTileReady,
    )

    private var activeStrokeRenderNode: Any? = null

    val isFrontBufferHardwareActive: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && activeStrokeRenderNode != null

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activeStrokeRenderNode = runCatching {
                RenderNode("NoteLabFrontBufferActiveStroke")
            }.getOrNull()
        }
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
        if (!canUseHardwareFrontNode(canvas, activeStroke)) {
            delegate.renderInfiniteCanvas(
                canvas, viewWidth, viewHeight, viewport, spatialGrid, elementsSnapshotProvider,
                layers, layersVersion, totalStrokes, activeStroke, eraserCursor, overlay,
                hiddenElementIds, backgroundColor, statsOut, computeVisibleCount,
            )
            return
        }

        // Render static tiles without active stroke, then blit active stroke via isolated RenderNode
        val wasActive = activeStroke.isActive
        activeStroke.isActive = false
        delegate.renderInfiniteCanvas(
            canvas, viewWidth, viewHeight, viewport, spatialGrid, elementsSnapshotProvider,
            layers, layersVersion, totalStrokes, activeStroke, eraserCursor, overlay,
            hiddenElementIds, backgroundColor, statsOut, computeVisibleCount,
        )
        activeStroke.isActive = wasActive
        drawActiveStrokeViaFrontNode(canvas, viewWidth, viewHeight, viewport, activeStroke, darkPdfMode = false)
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
        if (!canUseHardwareFrontNode(canvas, activeStroke)) {
            delegate.renderMultiPageDocument(
                canvas, viewWidth, viewHeight, viewport, layoutEngine, primaryPdfSource,
                pdfTileCache, smartDarkMode, pageGridProvider, pageLayersProvider,
                totalLoadedStrokes, activeStroke, eraserCursor, overlay, hiddenElementIds,
                surroundColor, statsOut,
            )
            return
        }

        val wasActive = activeStroke.isActive
        activeStroke.isActive = false
        delegate.renderMultiPageDocument(
            canvas, viewWidth, viewHeight, viewport, layoutEngine, primaryPdfSource,
            pdfTileCache, smartDarkMode, pageGridProvider, pageLayersProvider,
            totalLoadedStrokes, activeStroke, eraserCursor, overlay, hiddenElementIds,
            surroundColor, statsOut,
        )
        activeStroke.isActive = wasActive
        drawActiveStrokeViaFrontNode(canvas, viewWidth, viewHeight, viewport, activeStroke, darkPdfMode = activeStroke.isDarkPaper)
    }

    private fun canUseHardwareFrontNode(canvas: Canvas, activeStroke: ActiveStrokeState): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            activeStrokeRenderNode != null &&
            canvas.isHardwareAccelerated &&
            activeStroke.isActive &&
            activeStroke.pointBuffer.pointCount > 0
    }

    private fun drawActiveStrokeViaFrontNode(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        viewport: ViewportState,
        activeStroke: ActiveStrokeState,
        darkPdfMode: Boolean,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val node = activeStrokeRenderNode as? RenderNode ?: return
        runCatching {
            node.setPosition(0, 0, viewWidth, viewHeight)
            val recCanvas = node.beginRecording(viewWidth, viewHeight)
            try {
                delegate.drawActiveStrokeDirect(recCanvas, viewport, activeStroke, darkPdfMode)
            } finally {
                node.endRecording()
            }
            canvas.drawRenderNode(node)
        }.onFailure {
            // Silent automatic fallback if hardware RenderNode fails on any GPU driver
            activeStrokeRenderNode = null
            delegate.drawActiveStrokeDirect(canvas, viewport, activeStroke, darkPdfMode)
        }
    }

    fun renderLayerThumbnail(
        layer: Layer,
        elements: Collection<Element>,
        pageBounds: WorldBounds?,
        sizePx: Int,
        darkBg: Boolean,
    ) = delegate.renderLayerThumbnail(layer, elements, pageBounds, sizePx, darkBg)

    override fun onElementCommitted(element: Element) = delegate.onElementCommitted(element)
    override fun onElementsRemoved(elements: List<Element>) = delegate.onElementsRemoved(elements)
    override fun invalidateWorldBounds(bounds: WorldBounds) = delegate.invalidateWorldBounds(bounds)
    override fun onSceneReloaded() = delegate.onSceneReloaded()
    override fun clearCache() = delegate.clearCache()

    override fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { (activeStrokeRenderNode as? RenderNode)?.discardDisplayList() }
        }
        activeStrokeRenderNode = null
        delegate.release()
    }
}

object CanvasRendererFactory {
    fun create(
        memoryGovernor: MemoryGovernor,
        imageBitmapCache: ImageBitmapCache? = null,
        useFrontBuffered: Boolean = false,
        onTileReady: () -> Unit = {},
    ): CanvasRenderer = if (useFrontBuffered) {
        FrontBufferedCanvasRenderer(memoryGovernor, imageBitmapCache, onTileReady)
    } else {
        StandardDualLayerRenderer(memoryGovernor, imageBitmapCache, onTileReady)
    }
}
