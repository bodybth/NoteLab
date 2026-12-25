package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.model.WorldBounds
import kotlin.math.abs
import kotlin.math.max

/**
 * Positioned page inside the continuous document world space.
 *
 * Coordinate conversion between Document World `(docX, docY)` and Page-Local Anchored World `(localX, localY)`:
 * - `originDocX`, `originDocY` is the position of this page's anchored `(0, 0)` (original PDF top-left!) in document space.
 * - `localX = docX - originDocX`, `localY = docY - originDocY`.
 * - `docBounds` covers the FULL expanded page `[originDocX - marginL .. originDocX + contentW + marginR]`.
 * - `contentDocBounds` covers ONLY the original PDF content `[originDocX .. originDocX + contentW]`.
 */
data class LaidOutPage(
    val index: Int,
    val page: VirtualPage,
    val originDocX: Float,
    val originDocY: Float,
    val contentWidth: Float,
    val contentHeight: Float,
    val docBounds: WorldBounds,
    val contentDocBounds: WorldBounds,
) {
    fun docToLocalX(docX: Float): Float = docX - originDocX
    fun docToLocalY(docY: Float): Float = docY - originDocY

    fun localToDocX(localX: Float): Float = localX + originDocX
    fun localToDocY(localY: Float): Float = localY + originDocY
}

/**
 * Pure-Kotlin multi-page layout engine supporting:
 * - [BrowsingMode.VERTICAL_CONTINUOUS] (default)
 * - [BrowsingMode.HORIZONTAL_SINGLE]
 * - [BrowsingMode.TWO_PAGE_SPREAD]
 */
class DocumentLayoutEngine {
    private var laidOutPages: List<LaidOutPage> = emptyList()
    var browsingMode: BrowsingMode = BrowsingMode.VERTICAL_CONTINUOUS
        private set
    var totalDocumentBounds: WorldBounds = WorldBounds.EMPTY
        private set

    val pageCount: Int get() = laidOutPages.size
    val pages: List<LaidOutPage> get() = laidOutPages

    fun layout(pages: List<VirtualPage>, mode: BrowsingMode) {
        this.browsingMode = mode
        if (pages.isEmpty()) {
            laidOutPages = emptyList()
            totalDocumentBounds = WorldBounds.EMPTY
            return
        }

        val result = ArrayList<LaidOutPage>(pages.size)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        fun record(item: LaidOutPage) {
            result.add(item)
            if (item.docBounds.left < minX) minX = item.docBounds.left
            if (item.docBounds.top < minY) minY = item.docBounds.top
            if (item.docBounds.right > maxX) maxX = item.docBounds.right
            if (item.docBounds.bottom > maxY) maxY = item.docBounds.bottom
        }

        when (mode) {
            BrowsingMode.VERTICAL_CONTINUOUS -> {
                var cursorY = 0f
                for (i in pages.indices) {
                    val p = pages[i]
                    val cw = PageGeometry.effectiveContentWidth(p)
                    val ch = PageGeometry.effectiveContentHeight(p)
                    val tw = PageGeometry.totalWidth(p)
                    val th = PageGeometry.totalHeight(p)

                    val pageLeft = -tw * 0.5f
                    val pageTop = cursorY
                    val originX = pageLeft + p.margins.left
                    val originY = pageTop + p.margins.top

                    record(
                        LaidOutPage(
                            index = i,
                            page = p,
                            originDocX = originX,
                            originDocY = originY,
                            contentWidth = cw,
                            contentHeight = ch,
                            docBounds = WorldBounds(pageLeft, pageTop, pageLeft + tw, pageTop + th),
                            contentDocBounds = WorldBounds(originX, originY, originX + cw, originY + ch),
                        ),
                    )
                    cursorY += th + PAGE_GAP_VERTICAL
                }
            }

            BrowsingMode.HORIZONTAL_SINGLE -> {
                var cursorX = 0f
                for (i in pages.indices) {
                    val p = pages[i]
                    val cw = PageGeometry.effectiveContentWidth(p)
                    val ch = PageGeometry.effectiveContentHeight(p)
                    val tw = PageGeometry.totalWidth(p)
                    val th = PageGeometry.totalHeight(p)

                    val pageLeft = cursorX
                    val pageTop = -th * 0.5f
                    val originX = pageLeft + p.margins.left
                    val originY = pageTop + p.margins.top

                    record(
                        LaidOutPage(
                            index = i,
                            page = p,
                            originDocX = originX,
                            originDocY = originY,
                            contentWidth = cw,
                            contentHeight = ch,
                            docBounds = WorldBounds(pageLeft, pageTop, pageLeft + tw, pageTop + th),
                            contentDocBounds = WorldBounds(originX, originY, originX + cw, originY + ch),
                        ),
                    )
                    cursorX += tw + PAGE_GAP_HORIZONTAL
                }
            }

            BrowsingMode.TWO_PAGE_SPREAD -> {
                var cursorY = 0f
                var i = 0
                while (i < pages.size) {
                    val leftPage = pages[i]
                    val rightPage = pages.getOrNull(i + 1)

                    val lCw = PageGeometry.effectiveContentWidth(leftPage)
                    val lCh = PageGeometry.effectiveContentHeight(leftPage)
                    val lTw = PageGeometry.totalWidth(leftPage)
                    val lTh = PageGeometry.totalHeight(leftPage)

                    if (rightPage == null) {
                        val pageLeft = -lTw * 0.5f
                        val originX = pageLeft + leftPage.margins.left
                        val originY = cursorY + leftPage.margins.top
                        record(
                            LaidOutPage(
                                index = i,
                                page = leftPage,
                                originDocX = originX,
                                originDocY = originY,
                                contentWidth = lCw,
                                contentHeight = lCh,
                                docBounds = WorldBounds(pageLeft, cursorY, pageLeft + lTw, cursorY + lTh),
                                contentDocBounds = WorldBounds(originX, originY, originX + lCw, originY + lCh),
                            ),
                        )
                        cursorY += lTh + PAGE_GAP_VERTICAL
                    } else {
                        val rCw = PageGeometry.effectiveContentWidth(rightPage)
                        val rCh = PageGeometry.effectiveContentHeight(rightPage)
                        val rTw = PageGeometry.totalWidth(rightPage)
                        val rTh = PageGeometry.totalHeight(rightPage)

                        val rowWidth = lTw + SPREAD_INNER_GAP + rTw
                        val rowHeight = max(lTh, rTh)
                        val leftX = -rowWidth * 0.5f
                        val rightX = leftX + lTw + SPREAD_INNER_GAP

                        val lTop = cursorY + (rowHeight - lTh) * 0.5f
                        val lOriginX = leftX + leftPage.margins.left
                        val lOriginY = lTop + leftPage.margins.top
                        record(
                            LaidOutPage(
                                index = i,
                                page = leftPage,
                                originDocX = lOriginX,
                                originDocY = lOriginY,
                                contentWidth = lCw,
                                contentHeight = lCh,
                                docBounds = WorldBounds(leftX, lTop, leftX + lTw, lTop + lTh),
                                contentDocBounds = WorldBounds(lOriginX, lOriginY, lOriginX + lCw, lOriginY + lCh),
                            ),
                        )

                        val rTop = cursorY + (rowHeight - rTh) * 0.5f
                        val rOriginX = rightX + rightPage.margins.left
                        val rOriginY = rTop + rightPage.margins.top
                        record(
                            LaidOutPage(
                                index = i + 1,
                                page = rightPage,
                                originDocX = rOriginX,
                                originDocY = rOriginY,
                                contentWidth = rCw,
                                contentHeight = rCh,
                                docBounds = WorldBounds(rightX, rTop, rightX + rTw, rTop + rTh),
                                contentDocBounds = WorldBounds(rOriginX, rOriginY, rOriginX + rCw, rOriginY + rCh),
                            ),
                        )
                        cursorY += rowHeight + PAGE_GAP_VERTICAL
                    }
                    i += 2
                }
            }
        }

        laidOutPages = result
        totalDocumentBounds = WorldBounds(minX, minY, maxX, maxY)
    }

    fun getPage(index: Int): LaidOutPage? = laidOutPages.getOrNull(index)

    fun getPageById(pageId: String): LaidOutPage? = laidOutPages.firstOrNull { it.page.id == pageId }

    fun queryVisiblePages(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        outList: MutableList<LaidOutPage>,
    ) {
        outList.clear()
        for (i in laidOutPages.indices) {
            val lp = laidOutPages[i]
            if (lp.docBounds.intersects(left, top, right, bottom)) {
                outList.add(lp)
            }
        }
    }

    /**
     * Finds the page containing `(docX, docY)`, or if the pointer landed in a small gap between pages,
     * falls back to the nearest page so strokes never drop unexpectedly.
     */
    fun findTargetPageForPoint(docX: Float, docY: Float): LaidOutPage? {
        if (laidOutPages.isEmpty()) return null
        for (i in laidOutPages.indices) {
            val lp = laidOutPages[i]
            val b = lp.docBounds
            if (docX >= b.left && docX <= b.right && docY >= b.top && docY <= b.bottom) {
                return lp
            }
        }
        // Fallback: nearest page center
        var best = laidOutPages[0]
        var bestDist = Float.POSITIVE_INFINITY
        for (i in laidOutPages.indices) {
            val lp = laidOutPages[i]
            val cx = (lp.docBounds.left + lp.docBounds.right) * 0.5f
            val cy = (lp.docBounds.top + lp.docBounds.bottom) * 0.5f
            val dist = abs(docX - cx) + abs(docY - cy)
            if (dist < bestDist) {
                bestDist = dist
                best = lp
            }
        }
        return best
    }

    fun findPrimaryPageIndexForCenter(centerDocX: Float, centerDocY: Float): Int {
        return findTargetPageForPoint(centerDocX, centerDocY)?.index ?: 0
    }

    /**
     * Computes a comfortable fit-width viewport `(viewportX, viewportY, zoom)` showing [pageIndex].
     */
    fun computeViewportForPage(
        pageIndex: Int,
        viewWidthPx: Float,
        viewHeightPx: Float,
        minZoom: Float,
        maxZoom: Float,
        preserveZoom: Float? = null,
    ): Triple<Float, Float, Float>? {
        val lp = laidOutPages.getOrNull(pageIndex) ?: return null
        if (viewWidthPx <= 0f || viewHeightPx <= 0f) return null

        val targetZoom = preserveZoom?.coerceIn(minZoom, maxZoom) ?: run {
            val padPx = 32f
            val fitW = (viewWidthPx - padPx) / lp.docBounds.width.coerceAtLeast(1f)
            val fitH = (viewHeightPx - padPx) / lp.docBounds.height.coerceAtLeast(1f)
            val fit = if (browsingMode == BrowsingMode.HORIZONTAL_SINGLE) {
                kotlin.math.min(fitW, fitH)
            } else {
                fitW
            }
            fit.coerceIn(minZoom, maxZoom)
        }

        val pageCenterX = (lp.docBounds.left + lp.docBounds.right) * 0.5f
        val viewportX = pageCenterX - (viewWidthPx * 0.5f) / targetZoom
        val viewportY = lp.docBounds.top - (16f / targetZoom)
        return Triple(viewportX, viewportY, targetZoom)
    }

    companion object {
        const val PAGE_GAP_VERTICAL = 28f
        const val PAGE_GAP_HORIZONTAL = 40f
        const val SPREAD_INNER_GAP = 14f
    }
}
