package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.WorldBounds
import com.bodybth.notelab.core.pdf.PdfBitmapConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportClamperAndRgb565Test {

    @Test
    fun tightClampingLocksHorizontalCenterAtFitWidthAndAllowsZeroSidewaysDrift() {
        // Document bounds: width = 600 (-300..300), height = 3000 (0..3000)
        val docBounds = WorldBounds(left = -300f, top = 0f, right = 300f, bottom = 3000f)
        // Fit-width zoom on a 1200x1800 tablet -> zoom = 2.0 (visibleWorld = 600x900)
        val (clampedX, clampedY) = ViewportClamper.clamp(
            viewportX = -450f, // user attempted to drift left
            viewportY = 200f,
            zoom = 2.0f,
            viewWidthPx = 1200f,
            viewHeightPx = 1800f,
            documentBounds = docBounds,
            freeMovementOfPaper = false,
        )
        // Horizontally locked to exact center (-300f), vertically preserved (200f)
        assertEquals(-300f, clampedX, 1e-3f)
        assertEquals(200f, clampedY, 1e-3f)

        // Vertical clamping prevents empty gray space above page 1 or below last page
        val (_, topClamped) = ViewportClamper.clamp(
            viewportX = -300f,
            viewportY = -120f,
            zoom = 2.0f,
            viewWidthPx = 1200f,
            viewHeightPx = 1800f,
            documentBounds = docBounds,
            freeMovementOfPaper = false,
        )
        assertEquals(0f, topClamped, 1e-3f)

        val (_, bottomClamped) = ViewportClamper.clamp(
            viewportX = -300f,
            viewportY = 2500f,
            zoom = 2.0f,
            viewWidthPx = 1200f,
            viewHeightPx = 1800f,
            documentBounds = docBounds,
            freeMovementOfPaper = false,
        )
        assertEquals(2100f, bottomClamped, 1e-3f) // 3000 - 900
    }

    @Test
    fun tightClampingWhenZoomedInClampsStrictlyToDocumentEdgesWhileFreeMovementAllowsOverscroll() {
        val docBounds = WorldBounds(left = -300f, top = 0f, right = 300f, bottom = 2000f)
        // Zoomed in 4x on 1200px screen -> visibleWorldW = 300 (smaller than docW = 600)
        val (tightLeft, _) = ViewportClamper.clamp(
            viewportX = -500f,
            viewportY = 100f,
            zoom = 4.0f,
            viewWidthPx = 1200f,
            viewHeightPx = 1600f,
            documentBounds = docBounds,
            freeMovementOfPaper = false,
        )
        assertEquals(-300f, tightLeft, 1e-3f)

        val (tightRight, _) = ViewportClamper.clamp(
            viewportX = 250f,
            viewportY = 100f,
            zoom = 4.0f,
            viewWidthPx = 1200f,
            viewHeightPx = 1600f,
            documentBounds = docBounds,
            freeMovementOfPaper = false,
        )
        assertEquals(0f, tightRight, 1e-3f) // docRight(300) - visibleW(300) = 0

        // Free movement ON allows overscroll into negative left surround
        val (freeLeft, _) = ViewportClamper.clamp(
            viewportX = -420f,
            viewportY = 100f,
            zoom = 4.0f,
            viewWidthPx = 1200f,
            viewHeightPx = 1600f,
            documentBounds = docBounds,
            freeMovementOfPaper = true,
        )
        assertTrue("Free movement should preserve overscroll past left edge", freeLeft < -300f)
        assertEquals(-420f, freeLeft, 1e-3f)
    }

    @Test
    fun dominantAxisPanDampingSuppressesSidewaysDriftOnVerticalScroll() {
        // Locked horizontally -> horizontal delta is strictly 0
        val (dxLocked, dyLocked) = ViewportClamper.dampPanDelta(
            deltaScreenX = 18f,
            deltaScreenY = 40f,
            freeMovementOfPaper = false,
            isHorizontallyLocked = true,
        )
        assertEquals(0f, dxLocked, 1e-4f)
        assertEquals(40f, dyLocked, 1e-4f)

        // Zoomed-in mostly-vertical scroll -> small sideways drift damped to 0
        val (dxDamped, dyDamped) = ViewportClamper.dampPanDelta(
            deltaScreenX = 6f,
            deltaScreenY = 40f,
            freeMovementOfPaper = false,
            isHorizontallyLocked = false,
        )
        assertEquals(0f, dxDamped, 1e-4f)
        assertEquals(40f, dyDamped, 1e-4f)

        // Free movement ON -> untouched delta
        val (dxFree, dyFree) = ViewportClamper.dampPanDelta(
            deltaScreenX = 6f,
            deltaScreenY = 40f,
            freeMovementOfPaper = true,
            isHorizontallyLocked = true,
        )
        assertEquals(6f, dxFree, 1e-4f)
        assertEquals(40f, dyFree, 1e-4f)
    }

    @Test
    fun rgb565ScratchConversionPreservesNonBlankInkAndColorPixels() {
        val argb = intArrayOf(
            0xFFFFFFFF.toInt(), // pure white background -> 0xFFFF
            0xFF000000.toInt(), // crisp black PDF text -> 0x0000
            0xFFFF0000.toInt(), // pure red diagram line -> 0xF800
            0xFF0000FF.toInt(), // pure blue line -> 0x001F
            0x80000000.toInt(), // 50% translucent black over white -> mid gray (not blank white!)
        )
        val outRgb565 = ShortArray(argb.size)
        PdfBitmapConverter.convertArgbPixelsToRgb565(argb, outRgb565)

        val white565 = 0xFFFF.toShort()
        assertEquals(white565, outRgb565[0])
        assertEquals(0x0000.toShort(), outRgb565[1])
        assertEquals(0xF800.toShort(), outRgb565[2])
        assertEquals(0x001F.toShort(), outRgb565[3])
        assertNotEquals("Translucent dark pixel must not become blank white", white565, outRgb565[4])
    }
}
