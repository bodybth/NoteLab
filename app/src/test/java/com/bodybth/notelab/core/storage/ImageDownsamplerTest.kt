package com.bodybth.notelab.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageDownsamplerTest {

    @Test
    fun inSampleSizeUsesPowerOfTwoKeepingLargePhotosMemorySafe() {
        // 12MP phone photo: 4032x3024 -> sample=2 yields 2016x1512 (close to 1600 without overshrinking)
        assertEquals(2, ImageDownsampler.calculateInSampleSize(4032, 3024, maxDimPx = 1600))
        // 48MP photo: 8000x6000 -> sample=4 yields 2000x1500
        assertEquals(4, ImageDownsampler.calculateInSampleSize(8000, 6000, maxDimPx = 1600))
        // Already within 1600px -> sample=1
        assertEquals(1, ImageDownsampler.calculateInSampleSize(1200, 900, maxDimPx = 1600))
        assertEquals(1, ImageDownsampler.calculateInSampleSize(1600, 1600, maxDimPx = 1600))
        // Invalid dimensions default safely to 1
        assertEquals(1, ImageDownsampler.calculateInSampleSize(0, -10, maxDimPx = 1600))
    }

    @Test
    fun computeTargetSizeClampsMaxDimensionTo1600WhilePreservingAspectRatio() {
        // Landscape 4000x3000 (4:3) -> 1600x1200
        val (lw, lh) = ImageDownsampler.computeTargetSize(4000, 3000, maxDimPx = 1600)
        assertEquals(1600, lw)
        assertEquals(1200, lh)

        // Portrait 2400x4800 (1:2) -> 800x1600
        val (pw, ph) = ImageDownsampler.computeTargetSize(2400, 4800, maxDimPx = 1600)
        assertEquals(800, pw)
        assertEquals(1600, ph)

        // Tall strip 1200x9600 (1:8) -> 200x1600
        val (sw, sh) = ImageDownsampler.computeTargetSize(1200, 9600, maxDimPx = 1600)
        assertEquals(200, sw)
        assertEquals(1600, sh)

        // Smaller than ceiling -> never upscales
        val (smallW, smallH) = ImageDownsampler.computeTargetSize(640, 480, maxDimPx = 1600)
        assertEquals(640, smallW)
        assertEquals(480, smallH)

        // Invariant check across extreme ratios
        assertTrue(lw <= 1600 && lh <= 1600)
        assertTrue(pw <= 1600 && ph <= 1600)
        assertTrue(sw <= 1600 && sh <= 1600)
    }
}
