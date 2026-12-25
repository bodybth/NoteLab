package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.PageMargins
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PdfVectorExportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun vectorStrokeExportProducesValidNonEmptyPdfWithExpandedMargins() {
        val page = VirtualPage(
            id = "p_export",
            documentId = "doc_export",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
            margins = PageMargins(left = 100f, top = 50f, right = 200f, bottom = 50f),
            rotation = 0,
        )

        val strokes = listOf(
            StrokeElement(
                id = "pen_1",
                layerId = "l1",
                toolType = ToolType.PEN,
                colorArgb = 0xFF1565C0.toInt(),
                widthWorld = 3.5f,
                opacity = 1.0f,
                points = floatArrayOf(-50f, 20f, 100f, 120f, 300f, 220f, 650f, 400f),
            ),
            StrokeElement(
                id = "pencil_1",
                layerId = "l1",
                toolType = ToolType.PENCIL,
                colorArgb = 0xFF37474F.toInt(),
                widthWorld = 6.0f,
                opacity = 0.85f,
                softness = 0.65f,
                points = floatArrayOf(10f, 10f, 40f, 60f, 90f, 80f),
            ),
            StrokeElement(
                id = "hl_1",
                layerId = "l1",
                toolType = ToolType.HIGHLIGHTER,
                colorArgb = 0xFFFFEE58.toInt(),
                widthWorld = 22f,
                opacity = 0.42f,
                points = floatArrayOf(50f, 200f, 500f, 200f),
            ),
        )

        val outFile = File(tempFolder.root, "vector_export_test.pdf")
        val totalW = PageGeometry.totalWidth(page)
        val totalH = PageGeometry.totalHeight(page)

        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pdPage = PDPage(PDRectangle(totalW, totalH))
            doc.addPage(pdPage)
            PDPageContentStream(doc, pdPage).use { cs ->
                PdfVectorStrokeWriter.writeStrokes(cs, page, strokes)
            }
            doc.save(outFile)
        }

        assertTrue("Exported PDF must exist and be non-empty", outFile.exists() && outFile.length() > 200L)
        val header = outFile.readBytes().copyOfRange(0, 5).toString(Charsets.US_ASCII)
        assertEquals("%PDF-", header)

        // Reload with PDFBox to confirm structural integrity and expanded MediaBox dimensions
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(1, reloaded.numberOfPages)
            val box = reloaded.getPage(0).mediaBox
            assertEquals(totalW, box.width, 0.5f)
            assertEquals(totalH, box.height, 0.5f)
        }
    }
}
