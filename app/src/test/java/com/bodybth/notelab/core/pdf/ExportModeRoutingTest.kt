package com.bodybth.notelab.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExportModeRoutingTest {

    @Test
    fun `full pdf and range pdf always resolve to application pdf and PDF launcher`() {
        val full = ExportModeRouter.resolveOutput(ExportModeOption.FULL_PDF, ImageExportFormat.PNG)
        assertEquals("application/pdf", full.mimeType)
        assertEquals("pdf", full.extension)
        assertEquals(ExportLauncherKind.PDF, full.launcherKind)
        assertTrue(full.isPdf)

        val range = ExportModeRouter.resolveOutput(ExportModeOption.RANGE_PDF, ImageExportFormat.JPG)
        assertEquals("application/pdf", range.mimeType)
        assertEquals("pdf", range.extension)
        assertEquals(ExportLauncherKind.PDF, range.launcherKind)
        assertTrue(range.isPdf)
    }

    @Test
    fun `current image resolves to selected PNG or JPG mime type and launcher`() {
        val png = ExportModeRouter.resolveOutput(ExportModeOption.CURRENT_IMAGE, ImageExportFormat.PNG)
        assertEquals("image/png", png.mimeType)
        assertEquals(ExportLauncherKind.PNG, png.launcherKind)
        assertFalse(png.isPdf)

        val jpg = ExportModeRouter.resolveOutput(ExportModeOption.CURRENT_IMAGE, ImageExportFormat.JPG)
        assertEquals("image/jpeg", jpg.mimeType)
        assertEquals(ExportLauncherKind.JPEG, jpg.launcherKind)
        assertFalse(jpg.isPdf)
    }

    @Test
    fun `stale image result is rejected after switching to Full PDF or Pages PDF`() {
        val pngResult = ExportResult(
            file = File("Physics_page1.png"),
            mimeType = "image/png",
            suggestedFileName = "Physics_page1.png",
        )
        assertTrue(ExportModeRouter.resultMatchesMode(pngResult, ExportModeOption.CURRENT_IMAGE, ImageExportFormat.PNG))
        assertFalse(ExportModeRouter.resultMatchesMode(pngResult, ExportModeOption.CURRENT_IMAGE, ImageExportFormat.JPG))
        assertFalse(ExportModeRouter.resultMatchesMode(pngResult, ExportModeOption.FULL_PDF, ImageExportFormat.PNG))
        assertFalse(ExportModeRouter.resultMatchesMode(pngResult, ExportModeOption.RANGE_PDF, ImageExportFormat.PNG))

        val pdfResult = ExportResult(
            file = File("Physics.pdf"),
            mimeType = "application/pdf",
            suggestedFileName = "Physics.pdf",
        )
        assertTrue(ExportModeRouter.resultMatchesMode(pdfResult, ExportModeOption.FULL_PDF, ImageExportFormat.PNG))
        assertTrue(ExportModeRouter.resultMatchesMode(pdfResult, ExportModeOption.RANGE_PDF, ImageExportFormat.JPG))
        assertFalse(ExportModeRouter.resultMatchesMode(pdfResult, ExportModeOption.CURRENT_IMAGE, ImageExportFormat.PNG))
        assertEquals(ExportLauncherKind.PDF, ExportModeRouter.resolveLauncherKind(pdfResult))
        assertEquals("application/pdf", ExportModeRouter.resolveMimeType(pdfResult))
    }

    @Test
    fun `default initial mode prefers Full PDF even for single-page canvas and Range PDF when range supplied`() {
        assertEquals(ExportModeOption.FULL_PDF, ExportModeRouter.defaultInitialMode(totalPages = 1, initialPageRange = null))
        assertEquals(ExportModeOption.FULL_PDF, ExportModeRouter.defaultInitialMode(totalPages = 12, initialPageRange = null))
        assertEquals(ExportModeOption.RANGE_PDF, ExportModeRouter.defaultInitialMode(totalPages = 12, initialPageRange = "2-4"))
    }
}
