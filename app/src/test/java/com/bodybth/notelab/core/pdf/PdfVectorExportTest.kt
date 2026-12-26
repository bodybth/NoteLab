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

    @Test
    fun vectorNotebookTemplateExportProducesValidMultiPagePdfWithGridAndIsometricTemplates() {
        val gridPage = VirtualPage(
            id = "nb_grid",
            documentId = "doc_nb",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
            templateType = com.bodybth.notelab.core.model.PageTemplateType.GRID,
            paperTint = com.bodybth.notelab.core.model.PaperTint.WARM_CREAM,
            templateSpacing = com.bodybth.notelab.core.model.TemplateSpacing.MEDIUM,
        )
        val isoPage = VirtualPage(
            id = "nb_iso",
            documentId = "doc_nb",
            orderIndex = 1,
            width = 842f,
            height = 595f,
            isInfinite = false,
            templateType = com.bodybth.notelab.core.model.PageTemplateType.ISOMETRIC,
            paperTint = com.bodybth.notelab.core.model.PaperTint.SOFT_DARK,
            templateSpacing = com.bodybth.notelab.core.model.TemplateSpacing.NARROW,
        )
        val stroke = StrokeElement(
            id = "nb_s1",
            layerId = "l1",
            toolType = ToolType.PEN,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3.5f,
            opacity = 1f,
            points = floatArrayOf(40f, 40f, 180f, 160f, 320f, 240f),
        )

        val outFile = File(tempFolder.root, "notebook_templates_export.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            for (page in listOf(gridPage, isoPage)) {
                val pdPage = PDPage(PDRectangle(PageGeometry.totalWidth(page), PageGeometry.totalHeight(page)))
                doc.addPage(pdPage)
                PDPageContentStream(doc, pdPage).use { cs ->
                    PdfVectorTemplateWriter.fillPaperBackground(cs, page)
                    PdfVectorTemplateWriter.writeTemplate(cs, page)
                    PdfVectorStrokeWriter.writeStrokes(cs, page, listOf(stroke))
                }
            }
            doc.save(outFile)
        }

        assertTrue("Notebook PDF must be non-empty", outFile.exists() && outFile.length() > 1_000L)
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(2, reloaded.numberOfPages)
            assertEquals(595f, reloaded.getPage(0).mediaBox.width, 0.5f)
            assertEquals(842f, reloaded.getPage(1).mediaBox.width, 0.5f)
        }
    }

    @Test
    fun visibleOnlyLayerExportExcludesHiddenLayersAndExportsShapesAsVectors() {
        val page = VirtualPage(
            id = "p_layers",
            documentId = "doc_layers",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
        )
        val layers = listOf(
            com.bodybth.notelab.core.model.Layer(
                id = "l_bottom",
                pageId = page.id,
                name = "Bottom",
                isVisible = true,
                opacity = 0.8f,
                orderIndex = 0,
            ),
            com.bodybth.notelab.core.model.Layer(
                id = "l_hidden",
                pageId = page.id,
                name = "Hidden Scratch",
                isVisible = false,
                opacity = 1.0f,
                orderIndex = 1,
            ),
            com.bodybth.notelab.core.model.Layer(
                id = "l_top",
                pageId = page.id,
                name = "Diagrams",
                isVisible = true,
                opacity = 0.9f,
                orderIndex = 2,
            ),
        )

        val visibleStroke = StrokeElement(
            id = "s_vis",
            layerId = "l_bottom",
            toolType = ToolType.PEN,
            colorArgb = 0xFF1A1C1E.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(20f, 20f, 180f, 60f),
        )
        val hiddenStroke = StrokeElement(
            id = "s_hid",
            layerId = "l_hidden",
            toolType = ToolType.PEN,
            colorArgb = 0xFFC62828.toInt(),
            widthWorld = 5f,
            opacity = 1f,
            points = floatArrayOf(50f, 50f, 200f, 200f),
        )
        val shapes = listOf(
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_rect",
                layerId = "l_top",
                shapeType = com.bodybth.notelab.core.model.ShapeType.RECTANGLE,
                colorArgb = 0xFF1565C0.toInt(),
                widthWorld = 3f,
                fillEnabled = true,
                startX = 40f,
                startY = 100f,
                endX = 240f,
                endY = 220f,
            ),
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_circle",
                layerId = "l_top",
                shapeType = com.bodybth.notelab.core.model.ShapeType.CIRCLE_ELLIPSE,
                colorArgb = 0xFF2E7D32.toInt(),
                widthWorld = 3f,
                fillEnabled = true,
                startX = 280f,
                startY = 100f,
                endX = 400f,
                endY = 220f,
            ),
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_axes",
                layerId = "l_top",
                shapeType = com.bodybth.notelab.core.model.ShapeType.AXES,
                colorArgb = 0xFF1A1C1E.toInt(),
                widthWorld = 2.5f,
                startX = 60f,
                startY = 300f,
                endX = 360f,
                endY = 520f,
            ),
        )

        val allElements = listOf(hiddenStroke, shapes[0], visibleStroke, shapes[1], shapes[2])
        val ordered = PdfVectorStrokeWriter.collectVisibleOrderedElements(layers, allElements)

        // Hidden layer element must be excluded, and l_bottom must precede l_top!
        assertEquals(4, ordered.size)
        assertEquals("s_vis", ordered[0].first.id)
        assertEquals(0.8f, ordered[0].second, 0.001f)
        assertEquals("sh_rect", ordered[1].first.id)
        assertEquals(0.9f, ordered[1].second, 0.001f)

        val outFile = File(tempFolder.root, "shapes_and_layers_export.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pdPage = PDPage(PDRectangle(page.width, page.height))
            doc.addPage(pdPage)
            PDPageContentStream(doc, pdPage).use { cs ->
                PdfVectorStrokeWriter.writeVisibleLayers(cs, page, layers, allElements)
            }
            doc.save(outFile)
        }

        assertTrue("Shapes & layers PDF must be valid and non-empty", outFile.exists() && outFile.length() > 400L)
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(1, reloaded.numberOfPages)
        }
    }

    @Test
    fun phase41ExpandedShapesAndTextExportCleanlyAsPdfVectors() {
        val page = VirtualPage(
            id = "p_shapes41",
            documentId = "doc_shapes41",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
        )
        val layer = com.bodybth.notelab.core.model.Layer.createDefault(page.id)
        val elements = listOf(
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_semi",
                layerId = layer.id,
                shapeType = com.bodybth.notelab.core.model.ShapeType.SEMICIRCLE,
                colorArgb = 0xFF1565C0.toInt(),
                widthWorld = 3f,
                fillEnabled = true,
                startX = 40f,
                startY = 60f,
                endX = 180f,
                endY = 140f,
            ),
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_arc",
                layerId = layer.id,
                shapeType = com.bodybth.notelab.core.model.ShapeType.ARC,
                colorArgb = 0xFFC62828.toInt(),
                widthWorld = 3f,
                startX = 220f,
                startY = 60f,
                endX = 360f,
                endY = 140f,
            ),
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_diamond",
                layerId = layer.id,
                shapeType = com.bodybth.notelab.core.model.ShapeType.DIAMOND,
                colorArgb = 0xFF2E7D32.toInt(),
                widthWorld = 3f,
                fillEnabled = true,
                startX = 40f,
                startY = 200f,
                endX = 180f,
                endY = 320f,
            ),
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_para",
                layerId = layer.id,
                shapeType = com.bodybth.notelab.core.model.ShapeType.PARALLELOGRAM,
                colorArgb = 0xFF6A1B9A.toInt(),
                widthWorld = 3f,
                fillEnabled = true,
                startX = 220f,
                startY = 200f,
                endX = 380f,
                endY = 300f,
            ),
            com.bodybth.notelab.core.model.ShapeElement(
                id = "sh_dbl_arrow",
                layerId = layer.id,
                shapeType = com.bodybth.notelab.core.model.ShapeType.DOUBLE_ARROW,
                colorArgb = 0xFFEF6C00.toInt(),
                widthWorld = 3f,
                startX = 60f,
                startY = 380f,
                endX = 360f,
                endY = 380f,
            ),
            com.bodybth.notelab.core.model.TextElement(
                id = "txt_export",
                layerId = layer.id,
                text = "Phase 4.1 Vector Geometry",
                x = 60f,
                y = 440f,
                widthWorld = 280f,
                fontSizeWorld = 18f,
                colorArgb = 0xFF1A1C1E.toInt(),
            ),
        )

        val outFile = File(tempFolder.root, "phase41_shapes_and_text.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pdPage = PDPage(PDRectangle(page.width, page.height))
            doc.addPage(pdPage)
            PDPageContentStream(doc, pdPage).use { cs ->
                PdfVectorStrokeWriter.writeVisibleLayers(cs, page, listOf(layer), elements)
            }
            doc.save(outFile)
        }

        assertTrue("Phase 4.1 PDF must exist and be non-empty", outFile.exists() && outFile.length() > 500L)
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(1, reloaded.numberOfPages)
        }
    }

    @Test
    fun phase5ImagesArabicTextAndStickyNotesExportCleanlyToPdf() {
        val page = VirtualPage(
            id = "p_phase5",
            documentId = "doc_phase5",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
        )
        val layer = com.bodybth.notelab.core.model.Layer.createDefault(page.id)

        // Create a real valid 1x1 PNG asset in a temporary assetsDir (works in pure JVM without Android BitmapFactory)
        val assetsDir = tempFolder.newFolder("export_assets")
        val tinyPngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x02, 0x00, 0x00, 0x00, 0x90.toByte(), 0x77, 0x53, 0xDE.toByte(),
            0x00, 0x00, 0x00, 0x0C, 0x49, 0x44, 0x41, 0x54,
            0x08, 0xD7.toByte(), 0x63, 0xF8.toByte(), 0xCF.toByte(), 0xC0.toByte(), 0x00, 0x00,
            0x03, 0x01, 0x01, 0x00, 0x18, 0xDD.toByte(), 0x8D.toByte(), 0xB0.toByte(),
            0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
            0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
        )
        File(assetsDir, "diagram_png_1.png").writeBytes(tinyPngBytes)

        val elements = listOf(
            com.bodybth.notelab.core.model.ImageElement(
                id = "img_export_1",
                layerId = layer.id,
                assetId = "diagram_png_1",
                x = 50f,
                y = 60f,
                widthWorld = 240f,
                heightWorld = 160f,
                rotationDeg = 5f,
                opacity = 0.95f,
            ),
            com.bodybth.notelab.core.model.TextElement(
                id = "txt_arabic_en",
                layerId = layer.id,
                text = "Thermodynamics: القوانين الأساسية\nΔU = Q - W",
                x = 50f,
                y = 260f,
                widthWorld = 320f,
                fontSizeWorld = 18f,
                colorArgb = 0xFF1565C0.toInt(),
                isBold = true,
                isItalic = true,
                alignment = com.bodybth.notelab.core.model.TextAlignment.CENTER,
                backgroundColorArgb = 0xB8FFF9C4.toInt(),
            ),
            com.bodybth.notelab.core.model.StickyNoteElement(
                id = "sticky_expanded",
                layerId = layer.id,
                x = 50f,
                y = 380f,
                widthWorld = 220f,
                heightWorld = 140f,
                title = "Key Insight",
                body = "Use isentropic relation for ideal gas.",
                noteColorArgb = com.bodybth.notelab.core.model.StickyNoteElement.COLOR_YELLOW,
                isCollapsed = false,
            ),
            com.bodybth.notelab.core.model.StickyNoteElement(
                id = "sticky_collapsed",
                layerId = layer.id,
                x = 420f,
                y = 80f,
                title = "Slide Pin",
                body = "Review slide 12 before exam",
                noteColorArgb = com.bodybth.notelab.core.model.StickyNoteElement.COLOR_MINT,
                isCollapsed = true,
            ),
        )

        val outFile = File(tempFolder.root, "phase5_images_text_sticky.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pdPage = PDPage(PDRectangle(page.width, page.height))
            doc.addPage(pdPage)
            PDPageContentStream(doc, pdPage).use { cs ->
                PdfVectorStrokeWriter.writeVisibleLayers(
                    contentStream = cs,
                    page = page,
                    layers = listOf(layer),
                    elements = elements,
                    outDoc = doc,
                    outPage = pdPage,
                    assetsDir = assetsDir,
                )
            }
            doc.save(outFile)
        }

        assertTrue("Phase 5 PDF must exist and be non-empty", outFile.exists() && outFile.length() > 800L)
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(1, reloaded.numberOfPages)
            val annots = reloaded.getPage(0).annotations
            assertEquals("Collapsed sticky note must export as 1 PDAnnotationText popup", 1, annots.size)
            assertEquals("Review slide 12 before exam", annots[0].contents)
        }
    }
}
