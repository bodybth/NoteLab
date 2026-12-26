package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.PdfVectorStrokeWriter
import com.bodybth.notelab.core.storage.PageBinarySerializer
import com.bodybth.notelab.core.storage.WalJournal
import com.bodybth.notelab.core.storage.WalRecord
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LassoGroupingAndTextPasteTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        NoteLabClipboard.clear()
    }

    @Test
    fun groupIdAllowsOneTapWholeGroupSelectionAndClipboardRemapsGroupIds() {
        val groupId = "grp_circuit_1"
        val strokeA = StrokeElement(
            id = "s_a",
            layerId = "l1",
            groupId = groupId,
            toolType = ToolType.PEN,
            colorArgb = 0xFF1A1C1E.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(40f, 40f, 90f, 40f),
        )
        val strokeB = StrokeElement(
            id = "s_b",
            layerId = "l1",
            groupId = groupId,
            toolType = ToolType.PEN,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(140f, 40f, 190f, 40f),
        )
        val freeStroke = StrokeElement(
            id = "s_free",
            layerId = "l1",
            groupId = null,
            toolType = ToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(40f, 140f, 120f, 140f),
        )
        val all = listOf(strokeA, strokeB, freeStroke)

        // 1-Tap on strokeA selects BOTH strokeA and strokeB via shared groupId
        val tappedGroup = LassoController.selectBySingleTap(
            worldX = 65f,
            worldY = 40f,
            hitRadiusWorld = 12f,
            candidates = all,
            allowedLayerIds = setOf("l1"),
        )
        assertEquals(2, tappedGroup.size)
        assertTrue(tappedGroup.all { it.groupId == groupId })

        val lasso = LassoController()
        lasso.setSelection("p1", tappedGroup)
        assertTrue(lasso.isGroupedSelection)

        // 1-Tap on an ungrouped freehand stroke returns empty (freehand strokes require lasso loop)
        val tappedFree = LassoController.selectBySingleTap(
            worldX = 80f,
            worldY = 140f,
            hitRadiusWorld = 12f,
            candidates = all,
            allowedLayerIds = setOf("l1"),
        )
        assertTrue(tappedFree.isEmpty())

        // Ungrouping clears groupId on all members
        val ungrouped = tappedGroup.map { it.withGroup(null) }
        lasso.setSelection("p1", ungrouped)
        assertFalse(lasso.isGroupedSelection)

        // Copying and pasting a grouped selection gives the pasted clone a fresh independent groupId
        NoteLabClipboard.copy(tappedGroup)
        val pasted = NoteLabClipboard.createPastedElements(
            targetCenterX = 400f,
            targetCenterY = 300f,
            targetLayerId = "l1",
        )
        assertEquals(2, pasted.size)
        val pastedGroupId = pasted[0].groupId
        assertTrue("Pasted group must preserve grouping", pastedGroupId != null)
        assertEquals(pastedGroupId, pasted[1].groupId)
        assertNotEquals("Pasted group must have a fresh independent groupId", groupId, pastedGroupId)
    }

    @Test
    fun oneTapSelectsIndividualShapeAndTextElementDirectly() {
        val textEl = TextElement(
            id = "txt_1",
            layerId = "l1",
            text = "Bernoulli Equation: P + 1/2 rho v^2 = const",
            x = 100f,
            y = 100f,
            widthWorld = 240f,
            fontSizeWorld = 18f,
            colorArgb = 0xFF1A1C1E.toInt(),
        )
        val shapeEl = ShapeElement(
            id = "sh_1",
            layerId = "l1",
            shapeType = ShapeType.SEMICIRCLE,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3f,
            startX = 400f,
            startY = 100f,
            endX = 520f,
            endY = 160f,
        )
        val all = listOf(textEl, shapeEl)

        val hitText = LassoController.selectBySingleTap(
            worldX = 160f,
            worldY = 118f,
            hitRadiusWorld = 12f,
            candidates = all,
            allowedLayerIds = setOf("l1"),
        )
        assertEquals(1, hitText.size)
        assertEquals("txt_1", hitText[0].id)

        val lasso = LassoController()
        lasso.setSelection("p1", hitText)
        assertEquals(textEl.id, lasso.singleSelectedTextElement?.id)

        val hitShape = LassoController.selectBySingleTap(
            worldX = 460f,
            worldY = 130f,
            hitRadiusWorld = 12f,
            candidates = all,
            allowedLayerIds = setOf("l1"),
        )
        assertEquals(1, hitShape.size)
        assertEquals("sh_1", hitShape[0].id)
    }

    @Test
    fun textElementAndGroupIdRoundTripThroughBinaryV3WalReplayAndSearchablePdfExport() {
        val pageId = "page_v3_text"
        val layer = Layer.createDefault(pageId)
        val groupedStroke = StrokeElement(
            id = "s_grp",
            layerId = layer.id,
            groupId = "grp_42",
            toolType = ToolType.PEN,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3.5f,
            opacity = 0.9f,
            points = floatArrayOf(20f, 20f, 120f, 80f),
        )
        val initialText = TextElement(
            id = "txt_base",
            layerId = layer.id,
            groupId = "grp_42",
            text = "First Law of Thermodynamics",
            x = 60f,
            y = 140f,
            widthWorld = 280f,
            fontSizeWorld = 18f,
            colorArgb = 0xFF1A1C1E.toInt(),
            opacity = 0.95f,
            rotationDeg = 12f,
        )

        // 1. Binary V3 serialization round-trip
        val snap = PageSnapshot(
            pageId = pageId,
            layers = listOf(layer),
            elements = listOf(groupedStroke, initialText),
        )
        val rawBytes = java.io.ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                snapshot = snap,
                outputStream = out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION,
            )
            out.toByteArray()
        }
        val decoded = PageBinarySerializer.readSnapshot(java.io.ByteArrayInputStream(rawBytes))
        assertEquals(2, decoded.elements.size)
        assertEquals("grp_42", decoded.elements[0].groupId)
        val decodedText = decoded.elements[1] as TextElement
        assertEquals("First Law of Thermodynamics", decodedText.text)
        assertEquals("grp_42", decodedText.groupId)
        assertEquals(12f, decodedText.rotationDeg, 0.01f)

        // 2. WAL replay adding a pasted external TextElement
        val walFile = File(tempFolder.root, "page_v3.wal")
        val pastedText = TextElement(
            id = "txt_pasted",
            layerId = layer.id,
            text = "External Clipboard Note 2026",
            x = 80f,
            y = 260f,
            widthWorld = 300f,
            fontSizeWorld = 16f,
            colorArgb = 0xFF2E7D32.toInt(),
        )
        WalJournal.appendRecord(walFile, WalRecord.AddElement(pastedText))
        val replayedElements = LinkedHashMap<String, com.bodybth.notelab.core.model.Element>().apply {
            decoded.elements.forEach { put(it.id, it) }
        }
        val replayedLayers = ArrayList<Layer>(decoded.layers)
        val replayedCount = WalJournal.replayInto(walFile, replayedElements, replayedLayers)
        assertEquals(1, replayedCount)
        assertEquals(3, replayedElements.size)
        assertTrue(replayedElements.values.any { it is TextElement && it.text == "External Clipboard Note 2026" })

        // 3. Vector PDF Export writes searchable text without crashing
        val page = VirtualPage(
            id = pageId,
            documentId = "doc_text",
            orderIndex = 0,
            width = 595f,
            height = 842f,
            isInfinite = false,
        )
        val outPdf = File(tempFolder.root, "text_vector_export.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pdPage = PDPage(PDRectangle(page.width, page.height))
            doc.addPage(pdPage)
            PDPageContentStream(doc, pdPage).use { cs ->
                PdfVectorStrokeWriter.writeVisibleLayers(cs, page, replayedLayers, replayedElements.values.toList())
            }
            doc.save(outPdf)
        }

        PDDocument.load(outPdf, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            assertEquals(1, reloaded.numberOfPages)
            val extracted = PDFTextStripper().getText(reloaded)
            assertTrue("Expected searchable exported text, got: $extracted", extracted.contains("Thermodynamics"))
            assertTrue("Expected pasted clipboard text in PDF, got: $extracted", extracted.contains("Clipboard Note 2026"))
        }
    }
}
