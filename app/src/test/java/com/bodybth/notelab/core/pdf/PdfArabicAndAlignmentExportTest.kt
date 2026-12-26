package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.TextAlignment
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.VirtualPage
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PdfArabicAndAlignmentExportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun alignmentMathCentersLeftsAndRightsAccuratelyInsideTextBox() {
        val boxLeft = 100f
        val boxWidth = 300f
        val lineWidth = 60f

        assertEquals(100f, PdfTextLayoutHelper.computeAlignedLineX(boxLeft, boxWidth, lineWidth, TextAlignment.LEFT), 0.01f)
        assertEquals(220f, PdfTextLayoutHelper.computeAlignedLineX(boxLeft, boxWidth, lineWidth, TextAlignment.CENTER), 0.01f)
        assertEquals(340f, PdfTextLayoutHelper.computeAlignedLineX(boxLeft, boxWidth, lineWidth, TextAlignment.RIGHT), 0.01f)
    }

    @Test
    fun arabicTextIsDetectedShapedIntoPresentationFormsAndReorderedVisually() {
        assertTrue(PdfTextLayoutHelper.requiresBidiOrArabicShaping("سبحان الله"))
        assertTrue(PdfTextLayoutHelper.requiresBidiOrArabicShaping("سبحان الله\nAllah"))
        assertFalse(PdfTextLayoutHelper.requiresBidiOrArabicShaping("Allah"))
        assertFalse(PdfTextLayoutHelper.requiresBidiOrArabicShaping("Thermodynamics 101"))

        val visual = PdfTextLayoutHelper.shapeArabicAndReorderVisual("سبحان الله")
        assertTrue("Visual output must not be blank", visual.isNotBlank())
        // Must contain Presentation Forms-B connected glyphs (U+FE70..U+FEFF), NOT raw unshaped U+0633/U+0628
        assertTrue(
            "Arabic letters must be shaped into contextual Presentation Forms-B: $visual",
            visual.any { it.code in 0xFE70..0xFEFF },
        )
        assertFalse(
            "Unshaped raw Arabic Seen/Beh should not remain unshaped",
            visual.contains('\u0633') || visual.contains('\u0628'),
        )

        // Lam-Alef ligature ("لا") must form U+FEFB / U+FEFC
        val lamAlef = PdfTextLayoutHelper.shapeArabicLogical("لا إله إلا الله")
        assertTrue(
            "Lam-Alef ligature should be shaped cleanly",
            lamAlef.contains('\uFEFB') || lamAlef.contains('\uFEFC'),
        )
    }

    @Test
    fun centeredArabicOverEnglishTextAndCustomColorStickyExportCleanlyToPdf() {
        val page = VirtualPage(
            id = "p_arabic_align",
            documentId = "doc_arabic",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
        )
        val layer = Layer.createDefault(page.id)
        val centeredBilingual = TextElement(
            id = "txt_subhanallah",
            layerId = layer.id,
            text = "سبحان الله\nAllah",
            x = 120f,
            y = 140f,
            widthWorld = 320f,
            fontSizeWorld = 24f,
            colorArgb = 0xFF1E3A8A.toInt(),
            alignment = TextAlignment.CENTER,
            isBold = true,
            backgroundColorArgb = 0xB8FFF9C4.toInt(),
        )
        val sticky = StickyNoteElement(
            id = "sticky_ar",
            layerId = layer.id,
            x = 80f,
            y = 320f,
            widthWorld = 240f,
            heightWorld = 160f,
            title = "ملاحظة",
            body = "سبحان الله وبحمده\nCentered study note",
            noteColorArgb = StickyNoteElement.COLOR_YELLOW,
            textColorArgb = StickyNoteElement.TEXT_COLOR_BROWN,
            isCollapsed = false,
        )

        val outFile = File(tempFolder.root, "arabic_centered_export.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pdPage = PDPage(PDRectangle(page.width, page.height))
            doc.addPage(pdPage)
            PDPageContentStream(doc, pdPage).use { cs ->
                PdfVectorStrokeWriter.writeVisibleLayers(
                    contentStream = cs,
                    page = page,
                    layers = listOf(layer),
                    elements = listOf(centeredBilingual, sticky),
                    outDoc = doc,
                    outPage = pdPage,
                )
            }
            doc.save(outFile)
        }

        assertTrue("Exported Arabic/English PDF must be valid and non-empty", outFile.exists() && outFile.length() > 600L)
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(1, reloaded.numberOfPages)
        }
    }
}
