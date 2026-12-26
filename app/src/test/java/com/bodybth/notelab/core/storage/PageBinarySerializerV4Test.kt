package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.ImageElement
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.NormalizedCropRect
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.TextAlignment
import com.bodybth.notelab.core.model.TextElement
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class PageBinarySerializerV4Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsV4ImagesStyledArabicEnglishTextAndStickyNotes() {
        val pageId = "page_v4_full"
        val layers = listOf(
            Layer(id = "l1", pageId = pageId, name = "Notes", isVisible = true, isLocked = false, opacity = 1f, orderIndex = 0),
            Layer(id = "l2", pageId = pageId, name = "Diagrams", isVisible = true, isLocked = false, opacity = 0.85f, orderIndex = 1),
        )
        val image = ImageElement(
            id = "img_1",
            layerId = "l2",
            groupId = "grp_fig",
            assetId = "asset_circuit_01",
            x = -40f,
            y = 120f,
            widthWorld = 320f,
            heightWorld = 180f,
            rotationDeg = 12.5f,
            opacity = 0.92f,
            cropRect = NormalizedCropRect(left = 0.1f, top = 0.15f, right = 0.85f, bottom = 0.9f),
        )
        val styledText = TextElement(
            id = "txt_bilingual",
            layerId = "l1",
            groupId = "grp_fig",
            text = "First Law: ΔU = Q - W\nالقانون الأول للديناميكا الحرارية",
            x = 25f,
            y = 340f,
            widthWorld = 300f,
            fontSizeWorld = 20f,
            colorArgb = 0xFF1565C0.toInt(),
            opacity = 0.95f,
            rotationDeg = -4f,
            isBold = true,
            isItalic = true,
            alignment = TextAlignment.CENTER,
            backgroundColorArgb = 0xB8FFF9C4.toInt(),
        )
        val collapsedSticky = StickyNoteElement(
            id = "sticky_pin",
            layerId = "l1",
            x = 410f,
            y = 60f,
            widthWorld = 220f,
            heightWorld = 160f,
            title = "Exam Tip",
            body = "Remember adiabatic: Q = 0 • عملية أديباتية",
            noteColorArgb = StickyNoteElement.COLOR_MINT,
            isCollapsed = true,
        )
        val expandedSticky = StickyNoteElement(
            id = "sticky_open",
            layerId = "l2",
            groupId = "grp_note",
            x = 60f,
            y = 500f,
            widthWorld = 240f,
            heightWorld = 175f,
            title = "Summary",
            body = "Entropy always increases in isolated systems.",
            noteColorArgb = StickyNoteElement.COLOR_LAVENDER,
            isCollapsed = false,
        )

        val bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                snapshot = PageSnapshot(pageId, layers, listOf(image, styledText, collapsedSticky, expandedSticky)),
                outputStream = out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION_V4,
            )
            out.toByteArray()
        }

        // Header declares NLAB version 4
        assertEquals('N'.code.toByte(), bytes[0])
        assertEquals('L'.code.toByte(), bytes[1])
        assertEquals('A'.code.toByte(), bytes[2])
        assertEquals('B'.code.toByte(), bytes[3])
        assertEquals(0.toByte(), bytes[4])
        assertEquals(4.toByte(), bytes[5])

        val loaded = PageBinarySerializer.readSnapshot(ByteArrayInputStream(bytes))
        assertEquals(pageId, loaded.pageId)
        assertEquals(2, loaded.layers.size)
        assertEquals(4, loaded.elements.size)

        val restoredImg = loaded.elements[0] as ImageElement
        assertEquals(image.assetId, restoredImg.assetId)
        assertEquals(image.groupId, restoredImg.groupId)
        assertEquals(image.rotationDeg, restoredImg.rotationDeg, 0.001f)
        assertNotNull(restoredImg.cropRect)
        assertEquals(0.1f, restoredImg.cropRect!!.left, 0.001f)
        assertEquals(0.9f, restoredImg.cropRect!!.bottom, 0.001f)

        val restoredTxt = loaded.elements[1] as TextElement
        assertEquals(styledText.text, restoredTxt.text)
        assertTrue(restoredTxt.isBold)
        assertTrue(restoredTxt.isItalic)
        assertEquals(TextAlignment.CENTER, restoredTxt.alignment)
        assertEquals(styledText.backgroundColorArgb, restoredTxt.backgroundColorArgb)

        val restoredPin = loaded.elements[2] as StickyNoteElement
        assertEquals("Exam Tip", restoredPin.title)
        assertEquals(collapsedSticky.body, restoredPin.body)
        assertEquals(StickyNoteElement.COLOR_MINT, restoredPin.noteColorArgb)
        assertTrue(restoredPin.isCollapsed)

        val restoredOpen = loaded.elements[3] as StickyNoteElement
        assertFalse(restoredOpen.isCollapsed)
        assertEquals("grp_note", restoredOpen.groupId)
    }

    @Test
    fun backwardsCompatibleReadingVersions1And2And3() {
        val pageId = "compat_page"
        val layer = Layer.createDefault(pageId)
        val stroke = StrokeElement(
            id = "s1",
            layerId = layer.id,
            groupId = "grp_1",
            toolType = ToolType.PEN,
            colorArgb = 0xFF1A1C1E.toInt(),
            widthWorld = 3.5f,
            opacity = 1f,
            points = floatArrayOf(0f, 0f, 100f, 100f),
        )
        val shape = ShapeElement(
            id = "sh1",
            layerId = layer.id,
            groupId = "grp_1",
            shapeType = ShapeType.RECTANGLE,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3f,
            startX = 10f,
            startY = 20f,
            endX = 140f,
            endY = 90f,
        )
        val text = TextElement(
            id = "t1",
            layerId = layer.id,
            text = "Legacy v3 Text",
            x = 20f,
            y = 140f,
            widthWorld = 200f,
            fontSizeWorld = 16f,
            colorArgb = 0xFF1A1C1E.toInt(),
        )

        // Version 1 (strokes only)
        val v1Bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                PageSnapshot(pageId, listOf(layer), listOf(stroke)),
                out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION_V1,
            )
            out.toByteArray()
        }
        val fromV1 = PageBinarySerializer.readSnapshot(ByteArrayInputStream(v1Bytes))
        assertEquals(1, fromV1.elements.size)
        assertEquals("s1", fromV1.elements[0].id)

        // Version 2 (strokes + shapes)
        val v2Bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                PageSnapshot(pageId, listOf(layer), listOf(stroke, shape)),
                out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION_V2,
            )
            out.toByteArray()
        }
        val fromV2 = PageBinarySerializer.readSnapshot(ByteArrayInputStream(v2Bytes))
        assertEquals(2, fromV2.elements.size)
        assertEquals("sh1", fromV2.elements[1].id)

        // Version 3 (strokes + shapes + v3 text + groupId)
        val v3Bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                PageSnapshot(pageId, listOf(layer), listOf(stroke, shape, text)),
                out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION_V3,
            )
            out.toByteArray()
        }
        val fromV3 = PageBinarySerializer.readSnapshot(ByteArrayInputStream(v3Bytes))
        assertEquals(3, fromV3.elements.size)
        assertEquals("grp_1", fromV3.elements[0].groupId)
        val restoredV3Text = fromV3.elements[2] as TextElement
        assertEquals("Legacy v3 Text", restoredV3Text.text)
        assertFalse(restoredV3Text.isBold)
        assertEquals(TextAlignment.LEFT, restoredV3Text.alignment)
    }

    @Test
    fun walV4ReplayRestoresImagesStyledTextAndStickyNotesAfterCrash() {
        val walFile = File(tempFolder.root, "page_v4_crash.wal")
        val img = ImageElement(
            id = "img_wal",
            layerId = "l1",
            assetId = "snip_99",
            x = 15f,
            y = 25f,
            widthWorld = 200f,
            heightWorld = 120f,
            cropRect = NormalizedCropRect(0.2f, 0.2f, 0.8f, 0.8f),
        )
        val sticky = StickyNoteElement(
            id = "sticky_wal",
            layerId = "l1",
            x = 50f,
            y = 50f,
            title = "Formula",
            body = "PV = nRT",
            noteColorArgb = StickyNoteElement.COLOR_SKY,
            isCollapsed = true,
        )
        val styledText = TextElement(
            id = "txt_wal",
            layerId = "l1",
            text = "ملحوظة مهمة",
            x = 10f,
            y = 200f,
            widthWorld = 240f,
            fontSizeWorld = 22f,
            colorArgb = 0xFFC62828.toInt(),
            isBold = true,
            alignment = TextAlignment.RIGHT,
            backgroundColorArgb = 0xB8E3F2FD.toInt(),
        )
        val updatedSticky = sticky.withContent(title = "Formula (Updated)", body = "PV = nRT, R = 8.314", isCollapsed = false)

        WalJournal.appendRecord(walFile, WalRecord.AddElement(img))
        WalJournal.appendRecord(walFile, WalRecord.AddElement(sticky))
        WalJournal.appendRecord(walFile, WalRecord.AddElement(styledText))
        WalJournal.appendRecord(
            walFile,
            WalRecord.ReplaceElements(removeIds = listOf(sticky.id), addElements = listOf(updatedSticky)),
        )

        val elements = LinkedHashMap<String, Element>()
        val layers = ArrayList<Layer>()
        val replayed = WalJournal.replayInto(walFile, elements, layers)

        assertEquals(4, replayed)
        assertEquals(3, elements.size)
        val restoredImg = elements["img_wal"] as ImageElement
        assertEquals("snip_99", restoredImg.assetId)
        assertEquals(0.2f, restoredImg.cropRect!!.left, 0.001f)

        val restoredSticky = elements["sticky_wal"] as StickyNoteElement
        assertEquals("Formula (Updated)", restoredSticky.title)
        assertFalse(restoredSticky.isCollapsed)

        val restoredTxt = elements["txt_wal"] as TextElement
        assertEquals("ملحوظة مهمة", restoredTxt.text)
        assertTrue(restoredTxt.isBold)
        assertEquals(TextAlignment.RIGHT, restoredTxt.alignment)
    }
}
