package com.bodybth.notelab.core.pdf

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextAlignment
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.WorldBounds
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Single extracted character bounding box in NoteLab's anchored `(0, 0)` page-local world coordinates.
 */
data class PdfTextGlyphBox(
    val char: Char,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val lineIndex: Int,
) {
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
}

/**
 * Cached character-level text layout for a single PDF page (small 3-page LRU cache).
 */
data class PdfPageTextLayout(
    val sourceKey: String,
    val pdfPageIndex: Int,
    val rotationDegrees: Int,
    val glyphs: List<PdfTextGlyphBox>,
) {
    val hasSelectableText: Boolean get() = glyphs.isNotEmpty()
}

/**
 * Result of selecting a range of glyphs on a PDF page.
 */
data class PdfTextSelectionRange(
    val startIndex: Int,
    val endIndex: Int,
    val selectedText: String,
    val lineRects: List<WorldBounds>,
    val startHandle: Pair<Float, Float>,
    val endHandle: Pair<Float, Float>,
    val unionBounds: WorldBounds,
)

/**
 * Pure-Kotlin coordinate mapping, glyph range selection, and vector annotation conversion helpers
 * for NoteLab's dedicated `PDF Select` tool.
 */
object PdfTextSelectionHelper {

    /**
     * Maps a PDFBox [TextPosition] box `(xDirAdj, yDirAdj, widthDirAdj, heightDir)` on a page of
     * base dimensions `(pageWidthPt, pageHeightPt)` into NoteLab's anchored `(0, 0)` page-local
     * world coordinates, applying any virtual page rotation (`0`, `90`, `180`, `270`).
     *
     * Note: In PDFBox `PDFTextStripper`, `xDirAdj` is the left edge from top-left, `yDirAdj` is the
     * baseline distance downward from the top edge, and `heightDir` is the glyph ascent height.
     */
    fun mapTextPositionToAnchoredRect(
        xDirAdj: Float,
        yDirAdj: Float,
        widthDirAdj: Float,
        heightDir: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        virtualRotationDeg: Int = 0,
    ): WorldBounds {
        val h = heightDir.coerceAtLeast(4f)
        val w = widthDirAdj.coerceAtLeast(1f)
        val descent = h * 0.22f
        val l0 = xDirAdj
        val t0 = (yDirAdj - h).coerceAtLeast(0f)
        val r0 = xDirAdj + w
        val b0 = yDirAdj + descent
        return rotateRectInPage(l0, t0, r0, b0, pageWidthPt, pageHeightPt, virtualRotationDeg)
    }

    /**
     * Rotates a rectangle in `0..pageWidthPt` × `0..pageHeightPt` by virtual page rotation
     * (`0`, `90`, `180`, `270` degrees clockwise) to match NoteLab's anchored `(0, 0)` page view.
     */
    fun rotateRectInPage(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        rotationDeg: Int,
    ): WorldBounds {
        return when (PageGeometry.normalizeRotation(rotationDeg)) {
            90 -> WorldBounds(
                left = (pageHeightPt - bottom).coerceAtLeast(0f),
                top = left.coerceAtLeast(0f),
                right = (pageHeightPt - top).coerceAtLeast(0f),
                bottom = right.coerceAtLeast(0f),
            )
            180 -> WorldBounds(
                left = (pageWidthPt - right).coerceAtLeast(0f),
                top = (pageHeightPt - bottom).coerceAtLeast(0f),
                right = (pageWidthPt - left).coerceAtLeast(0f),
                bottom = (pageHeightPt - top).coerceAtLeast(0f),
            )
            270 -> WorldBounds(
                left = top.coerceAtLeast(0f),
                top = (pageWidthPt - right).coerceAtLeast(0f),
                right = bottom.coerceAtLeast(0f),
                bottom = (pageWidthPt - left).coerceAtLeast(0f),
            )
            else -> WorldBounds(left, top, right, bottom)
        }
    }

    /**
     * Finds the nearest glyph index to `(worldX, worldY)` on the page. Returns `-1` if layout is empty
     * or if the point is farther than [maxSnapDistancePt] from every glyph.
     */
    fun findNearestGlyphIndex(
        layout: PdfPageTextLayout,
        worldX: Float,
        worldY: Float,
        maxSnapDistancePt: Float = 80f,
    ): Int {
        val glyphs = layout.glyphs
        if (glyphs.isEmpty()) return -1
        var bestIdx = -1
        var bestDist = Float.POSITIVE_INFINITY
        for (i in glyphs.indices) {
            val g = glyphs[i]
            val dx = when {
                worldX < g.left -> g.left - worldX
                worldX > g.right -> worldX - g.right
                else -> 0f
            }
            val dy = when {
                worldY < g.top -> g.top - worldY
                worldY > g.bottom -> worldY - g.bottom
                else -> 0f
            }
            // Prefer glyphs on the same horizontal text line over vertical jumps
            val weightedDist = hypot(dx, dy * 1.35f)
            if (weightedDist < bestDist) {
                bestDist = weightedDist
                bestIdx = i
            }
        }
        return if (bestDist <= maxSnapDistancePt) bestIdx else -1
    }

    /**
     * Builds a [PdfTextSelectionRange] between two world-space touch coordinates on a PDF page.
     */
    fun selectBetweenWorldPoints(
        layout: PdfPageTextLayout,
        startWorldX: Float,
        startWorldY: Float,
        endWorldX: Float,
        endWorldY: Float,
    ): PdfTextSelectionRange? {
        val idxA = findNearestGlyphIndex(layout, startWorldX, startWorldY)
        val idxB = findNearestGlyphIndex(layout, endWorldX, endWorldY)
        if (idxA < 0 || idxB < 0) return null
        return selectGlyphRange(layout, idxA, idxB)
    }

    /**
     * Builds a [PdfTextSelectionRange] for inclusive glyph index span `a..b`.
     */
    fun selectGlyphRange(
        layout: PdfPageTextLayout,
        indexA: Int,
        indexB: Int,
    ): PdfTextSelectionRange? {
        val glyphs = layout.glyphs
        if (glyphs.isEmpty()) return null
        val start = min(indexA, indexB).coerceIn(0, glyphs.lastIndex)
        val end = max(indexA, indexB).coerceIn(start, glyphs.lastIndex)

        val sb = StringBuilder(end - start + 16)
        val lineRects = ArrayList<WorldBounds>()

        var curLineIdx = glyphs[start].lineIndex
        var lineL = glyphs[start].left
        var lineT = glyphs[start].top
        var lineR = glyphs[start].right
        var lineB = glyphs[start].bottom
        var prevGlyph: PdfTextGlyphBox? = null

        for (i in start..end) {
            val g = glyphs[i]
            if (prevGlyph != null) {
                if (g.lineIndex != curLineIdx) {
                    lineRects.add(WorldBounds(lineL, lineT, lineR, lineB))
                    curLineIdx = g.lineIndex
                    lineL = g.left
                    lineT = g.top
                    lineR = g.right
                    lineB = g.bottom
                    if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') {
                        sb.append('\n')
                    }
                } else {
                    // Insert space if there is a visible horizontal gap between adjacent words
                    val gap = g.left - prevGlyph.right
                    val spaceThresh = max(2f, prevGlyph.height * 0.25f)
                    if (gap > spaceThresh && g.char != ' ' && sb.isNotEmpty() && sb[sb.length - 1] != ' ') {
                        sb.append(' ')
                    }
                    lineL = min(lineL, g.left)
                    lineT = min(lineT, g.top)
                    lineR = max(lineR, g.right)
                    lineB = max(lineB, g.bottom)
                }
            }
            sb.append(g.char)
            prevGlyph = g
        }
        lineRects.add(WorldBounds(lineL, lineT, lineR, lineB))

        val first = glyphs[start]
        val last = glyphs[end]
        val union = WorldBounds.unionAll(lineRects)
        return PdfTextSelectionRange(
            startIndex = start,
            endIndex = end,
            selectedText = sb.toString().trim(),
            lineRects = lineRects,
            startHandle = first.left to first.bottom,
            endHandle = last.right to last.bottom,
            unionBounds = union,
        )
    }

    /**
     * Converts selected PDF text line rects into real vector `Highlighter` [StrokeElement]s so they
     * stay crisp at any zoom, support Undo/Redo + WAL, and export as true PDF vector highlights.
     */
    fun buildHighlightStrokes(
        layerId: String,
        lineRects: List<WorldBounds>,
        colorArgb: Int,
        opacity: Float = 0.42f,
    ): List<StrokeElement> {
        return lineRects.mapNotNull { rect ->
            if (rect.width < 1f || rect.height < 1f) return@mapNotNull null
            val strokeWidth = rect.height.coerceIn(6f, 44f)
            val cy = rect.centerY
            val pts = floatArrayOf(rect.left, cy, rect.right, cy)
            StrokeElement(
                id = UUID.randomUUID().toString(),
                layerId = layerId,
                toolType = ToolType.HIGHLIGHTER,
                colorArgb = colorArgb,
                widthWorld = strokeWidth,
                opacity = opacity.coerceIn(0.15f, 0.85f),
                softness = 0f,
                adaptiveWidth = false,
                points = pts,
                boundingBox = StrokeElement.computeBounds(pts, 2, strokeWidth * 0.6f),
            )
        }
    }

    /**
     * Converts selected PDF text line rects into crisp vector underline [StrokeElement]s beneath each line.
     */
    fun buildUnderlineStrokes(
        layerId: String,
        lineRects: List<WorldBounds>,
        colorArgb: Int,
        widthWorld: Float = 2.0f,
        opacity: Float = 0.95f,
    ): List<StrokeElement> {
        return lineRects.mapNotNull { rect ->
            if (rect.width < 1f) return@mapNotNull null
            val y = rect.bottom + 1.2f
            val pts = floatArrayOf(rect.left, y, rect.right, y)
            StrokeElement(
                id = UUID.randomUUID().toString(),
                layerId = layerId,
                toolType = ToolType.PEN,
                colorArgb = colorArgb,
                widthWorld = widthWorld.coerceIn(1f, 6f),
                opacity = opacity.coerceIn(0.2f, 1f),
                softness = 0f,
                adaptiveWidth = false,
                points = pts,
                boundingBox = StrokeElement.computeBounds(pts, 2, widthWorld),
            )
        }
    }

    /**
     * Converts selected PDF text into a movable [TextElement] placed cleanly below the selection.
     */
    fun buildTextBoxFromSelection(
        layerId: String,
        selectedText: String,
        lineRects: List<WorldBounds>,
        colorArgb: Int = 0xFF1A1C1E.toInt(),
    ): TextElement {
        val union = WorldBounds.unionAll(lineRects)
        val boxWidth = union.width.coerceIn(160f, 360f)
        val x = union.left
        val y = union.bottom + 12f
        val fontSize = 14f
        return TextElement(
            id = UUID.randomUUID().toString(),
            layerId = layerId,
            text = selectedText,
            x = x,
            y = y,
            widthWorld = boxWidth,
            fontSizeWorld = fontSize,
            colorArgb = colorArgb,
            opacity = 1f,
            rotationDeg = 0f,
            isBold = false,
            isItalic = false,
            alignment = TextAlignment.LEFT,
            backgroundColorArgb = 0xEBF8FAFC.toInt(),
        )
    }
}

/**
 * Lazy on-demand single-page PDF text layout extractor with a tiny 3-page LRU cache.
 *
 * Zero RAM Overhead When Unused:
 * - Never initializes PDFBox until the user actually uses the `PDF Select` tool on a PDF page.
 * - Opens `PDDocument` with `MemoryUsageSetting.setupTempFileOnly()`, extracts ONLY the requested
 *   single page on `Dispatchers.IO`, and closes `PDDocument` immediately in `finally`.
 */
class PdfTextLayoutExtractor(context: Context) {
    private val appContext = context.applicationContext
    private val pageCache = LruCache<String, PdfPageTextLayout>(3)

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInitialized() {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(appContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    fun getCached(sourceUriOrPath: String, pdfPageIndex: Int, virtualRotationDeg: Int): PdfPageTextLayout? {
        val key = cacheKey(sourceUriOrPath, pdfPageIndex, virtualRotationDeg)
        return synchronized(pageCache) { pageCache.get(key) }
    }

    suspend fun extractPageLayout(
        sourceUriOrPath: String,
        pdfPageIndex: Int,
        virtualRotationDeg: Int,
    ): PdfPageTextLayout = withContext(Dispatchers.IO) {
        val key = cacheKey(sourceUriOrPath, pdfPageIndex, virtualRotationDeg)
        synchronized(pageCache) { pageCache.get(key) }?.let { return@withContext it }

        ensurePdfBoxInitialized()
        val doc = openSourcePdDocument(sourceUriOrPath)
        try {
            if (pdfPageIndex !in 0 until doc.numberOfPages) {
                return@withContext PdfPageTextLayout(sourceUriOrPath, pdfPageIndex, virtualRotationDeg, emptyList())
            }
            val pdPage = doc.getPage(pdfPageIndex)
            val crop = pdPage.cropBox ?: pdPage.mediaBox
            val nativeRot = PageGeometry.normalizeRotation(pdPage.rotation)
            val basePageW = if (nativeRot == 90 || nativeRot == 270) crop.height else crop.width
            val basePageH = if (nativeRot == 90 || nativeRot == 270) crop.width else crop.height

            val extracted = ArrayList<PdfTextGlyphBox>(256)
            var currentLineIndex = 0
            var lastBaselineY = Float.NaN

            val stripper = object : PDFTextStripper() {
                override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
                    if (textPositions == null) return
                    for (tp in textPositions) {
                        val unicode = tp.unicode ?: continue
                        if (unicode.isEmpty()) continue
                        val yBase = tp.yDirAdj
                        if (!lastBaselineY.isNaN() && abs(yBase - lastBaselineY) > max(4f, tp.heightDir * 0.55f)) {
                            currentLineIndex++
                        }
                        lastBaselineY = yBase

                        val rect = PdfTextSelectionHelper.mapTextPositionToAnchoredRect(
                            xDirAdj = tp.xDirAdj,
                            yDirAdj = tp.yDirAdj,
                            widthDirAdj = tp.widthDirAdj,
                            heightDir = tp.heightDir,
                            pageWidthPt = basePageW,
                            pageHeightPt = basePageH,
                            virtualRotationDeg = virtualRotationDeg,
                        )
                        val ch = unicode[0]
                        if (ch == '\r' || ch == '\n') continue
                        extracted.add(
                            PdfTextGlyphBox(
                                char = ch,
                                left = rect.left,
                                top = rect.top,
                                right = rect.right,
                                bottom = rect.bottom,
                                lineIndex = currentLineIndex,
                            ),
                        )
                    }
                }
            }
            stripper.sortByPosition = true
            stripper.startPage = pdfPageIndex + 1
            stripper.endPage = pdfPageIndex + 1
            stripper.getText(doc)

            val layout = PdfPageTextLayout(
                sourceKey = sourceUriOrPath,
                pdfPageIndex = pdfPageIndex,
                rotationDegrees = virtualRotationDeg,
                glyphs = extracted,
            )
            synchronized(pageCache) { pageCache.put(key, layout) }
            layout
        } finally {
            runCatching { doc.close() }
        }
    }

    fun clearCache() {
        synchronized(pageCache) { pageCache.evictAll() }
    }

    private fun openSourcePdDocument(sourceUriOrPath: String): PDDocument {
        val memSetting = MemoryUsageSetting.setupTempFileOnly()
        return if (sourceUriOrPath.startsWith("content://") || sourceUriOrPath.startsWith("file://")) {
            val ins = appContext.contentResolver.openInputStream(Uri.parse(sourceUriOrPath))
                ?: throw IOException("Source PDF is not accessible.")
            ins.use { PDDocument.load(it, memSetting) }
        } else {
            val file = File(sourceUriOrPath)
            if (!file.exists()) throw IOException("Source PDF file not found.")
            PDDocument.load(file, memSetting)
        }
    }

    private fun cacheKey(source: String, pageIdx: Int, rot: Int): String =
        "$source#$pageIdx#${PageGeometry.normalizeRotation(rot)}"
}
