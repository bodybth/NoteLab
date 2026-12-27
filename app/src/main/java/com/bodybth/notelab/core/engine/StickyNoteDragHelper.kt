package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.StickyNoteElement

/**
 * Pure-Kotlin state machine distinguishing **Tap (< 8dp)** vs **Drag (>= 8dp)** on a collapsed
 * [StickyNoteElement] badge so users can BOTH tap to expand in place AND drag collapsed sticky
 * notes directly to a new `(x, y)` position across the canvas in Hand, Lasso, Text, or Pen mode.
 */
class CollapsedStickyDragController(
    private val touchSlopPx: Float,
) {
    sealed class DragOutcome {
        data object None : DragOutcome()
        data class TapToExpand(val pageId: String, val note: StickyNoteElement) : DragOutcome()
        data class DragMoved(val pageId: String, val original: StickyNoteElement, val moved: StickyNoteElement) : DragOutcome()
    }

    var isActive: Boolean = false
        private set
    var isDragging: Boolean = false
        private set
    var pointerId: Int = -1
        private set
    var pageId: String = ""
        private set
    var originalNote: StickyNoteElement? = null
        private set
    var previewNote: StickyNoteElement? = null
        private set

    private var downScreenX: Float = 0f
    private var downScreenY: Float = 0f

    fun begin(
        pointerId: Int,
        pageId: String,
        note: StickyNoteElement,
        downScreenX: Float,
        downScreenY: Float,
    ) {
        this.isActive = true
        this.isDragging = false
        this.pointerId = pointerId
        this.pageId = pageId
        this.originalNote = note
        this.previewNote = note
        this.downScreenX = downScreenX
        this.downScreenY = downScreenY
    }

    /**
     * Updates drag state on pointer move. Returns `true` when this move transitioned from tap to
     * active drag for the first time (caller should hide the original element in tiles).
     */
    fun onMove(screenX: Float, screenY: Float, zoom: Float): Boolean {
        val orig = originalNote ?: return false
        if (!isActive) return false
        val dxPx = screenX - downScreenX
        val dyPx = screenY - downScreenY
        var justStartedDrag = false
        if (!isDragging) {
            if (dxPx * dxPx + dyPx * dyPx >= touchSlopPx * touchSlopPx) {
                isDragging = true
                justStartedDrag = true
            }
        }
        if (isDragging) {
            val safeZoom = zoom.coerceAtLeast(0.1f)
            val nx = orig.x + dxPx / safeZoom
            val ny = orig.y + dyPx / safeZoom
            previewNote = orig.copy(
                x = nx,
                y = ny,
                boundingBox = StickyNoteElement.computeStickyBounds(
                    x = nx,
                    y = ny,
                    widthWorld = orig.widthWorld,
                    heightWorld = orig.heightWorld,
                    isCollapsed = orig.isCollapsed,
                ),
            )
        }
        return justStartedDrag
    }

    fun onUp(): DragOutcome {
        if (!isActive) return DragOutcome.None
        val orig = originalNote ?: run {
            cancel()
            return DragOutcome.None
        }
        val moved = previewNote ?: orig
        val pid = pageId
        val wasDragging = isDragging
        cancel()
        return if (wasDragging) {
            DragOutcome.DragMoved(pid, orig, moved)
        } else {
            DragOutcome.TapToExpand(pid, orig)
        }
    }

    fun cancel() {
        isActive = false
        isDragging = false
        pointerId = -1
        pageId = ""
        originalNote = null
        previewNote = null
    }
}
