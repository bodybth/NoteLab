package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.ShapeElement
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeElement
import com.bodybth.notelab.core.model.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class PageBinarySerializerV2Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsMultiLayerSnapshotWithStrokesAndShapes() {
        val pageId = "page_v2_test"
        val layers = listOf(
            Layer(id = "l1", pageId = pageId, name = "Background Notes", isVisible = true, isLocked = true, opacity = 0.85f, orderIndex = 0),
            Layer(id = "l2", pageId = pageId, name = "Diagrams", isVisible = false, isLocked = false, opacity = 0.60f, orderIndex = 1),
        )
        val stroke = StrokeElement(
            id = "stroke_1",
            layerId = "l1",
            toolType = ToolType.PENCIL,
            colorArgb = 0xFF2E7D32.toInt(),
            widthWorld = 5f,
            opacity = 0.9f,
            softness = 0.72f,
            adaptiveWidth = true,
            points = floatArrayOf(-20f, 10f, 40f, 80f, 120f, 65f),
        )
        val shape = ShapeElement(
            id = "shape_1",
            layerId = "l2",
            shapeType = ShapeType.AXES,
            colorArgb = 0xFF1565C0.toInt(),
            widthWorld = 3.5f,
            opacity = 0.95f,
            fillEnabled = true,
            fillColorArgb = 0xFFBBDEFB.toInt(),
            fillOpacity = 0.25f,
            startX = 10f,
            startY = 20f,
            endX = 240f,
            endY = 180f,
            rotationDeg = 15f,
        )

        val rawBytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                snapshot = PageSnapshot(pageId, layers, listOf(stroke, shape)),
                outputStream = out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION,
            )
            out.toByteArray()
        }

        val loaded = PageBinarySerializer.readSnapshot(ByteArrayInputStream(rawBytes))
        assertEquals(pageId, loaded.pageId)
        assertEquals(2, loaded.layers.size)
        assertEquals("Background Notes", loaded.layers[0].name)
        assertTrue(loaded.layers[0].isLocked)
        assertEquals(0.85f, loaded.layers[0].opacity, 0.001f)
        assertEquals("Diagrams", loaded.layers[1].name)
        assertFalse(loaded.layers[1].isVisible)

        assertEquals(2, loaded.elements.size)
        assertEquals(stroke, loaded.elements[0])
        assertEquals(shape, loaded.elements[1])
    }

    @Test
    fun backwardsCompatibleReadingVersion1BinaryFiles() {
        val pageId = "legacy_v1_page"
        val defaultLayer = Layer.createDefault(pageId)
        val legacyStroke = StrokeElement(
            id = "legacy_s1",
            layerId = defaultLayer.id,
            toolType = ToolType.PEN,
            colorArgb = 0xFF1A1C1E.toInt(),
            widthWorld = 3.5f,
            opacity = 1f,
            points = floatArrayOf(0f, 0f, 100f, 50f),
        )

        val v1Bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                snapshot = PageSnapshot(pageId, listOf(defaultLayer), listOf(legacyStroke)),
                outputStream = out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION_V1,
            )
            out.toByteArray()
        }

        // Verify header explicitly declares magic "NLAB" and version == 1
        assertEquals('N'.code.toByte(), v1Bytes[0])
        assertEquals('L'.code.toByte(), v1Bytes[1])
        assertEquals('A'.code.toByte(), v1Bytes[2])
        assertEquals('B'.code.toByte(), v1Bytes[3])
        assertEquals(0.toByte(), v1Bytes[4])
        assertEquals(1.toByte(), v1Bytes[5])

        val loaded = PageBinarySerializer.readSnapshot(ByteArrayInputStream(v1Bytes))
        assertEquals(pageId, loaded.pageId)
        assertEquals(1, loaded.layers.size)
        assertEquals(1, loaded.elements.size)
        val restored = loaded.elements[0] as StrokeElement
        assertEquals("legacy_s1", restored.id)
        assertEquals(2, restored.pointCount)
    }

    @Test
    fun walReplayRestoresAddElementReplaceElementsAndSetLayersAfterCrash() {
        val walFile = File(tempFolder.root, "page_crash.wal")
        val initialStroke = StrokeElement(
            id = "s_orig",
            layerId = "l1",
            toolType = ToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthWorld = 3f,
            opacity = 1f,
            points = floatArrayOf(0f, 0f, 100f, 0f),
        )
        val shape = ShapeElement(
            id = "sh_1",
            layerId = "l2",
            shapeType = ShapeType.CIRCLE_ELLIPSE,
            colorArgb = 0xFFC62828.toInt(),
            widthWorld = 4f,
            startX = 10f,
            startY = 10f,
            endX = 90f,
            endY = 90f,
        )
        val splitPiece = initialStroke.cloneWithNewId("s_piece_1")
        val updatedLayers = listOf(
            Layer(id = "l1", pageId = "p1", name = "Ink", isVisible = true, isLocked = false, opacity = 1f, orderIndex = 0),
            Layer(id = "l2", pageId = "p1", name = "Shapes", isVisible = true, isLocked = true, opacity = 0.75f, orderIndex = 1),
        )

        WalJournal.appendRecord(walFile, WalRecord.AddStroke(initialStroke))
        WalJournal.appendRecord(walFile, WalRecord.SetLayers(updatedLayers))
        WalJournal.appendRecord(walFile, WalRecord.AddElement(shape))
        WalJournal.appendRecord(walFile, WalRecord.ReplaceElements(removeIds = listOf("s_orig"), addElements = listOf(splitPiece)))

        val elements = LinkedHashMap<String, Element>()
        val layers = ArrayList<Layer>()
        val replayed = WalJournal.replayInto(walFile, elements, layers)

        assertEquals(4, replayed)
        assertEquals(2, layers.size)
        assertEquals("Shapes", layers[1].name)
        assertTrue(layers[1].isLocked)
        assertEquals(2, elements.size)
        assertFalse(elements.containsKey("s_orig"))
        assertTrue(elements.containsKey("s_piece_1"))
        assertEquals(shape, elements["sh_1"])
    }
}
