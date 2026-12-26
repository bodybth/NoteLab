package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.StickyNoteElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class StickyNoteV5SerializationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun v5RoundTripAndWalReplayPreserveCustomTextColor() {
        val pageId = "page_sticky_v5"
        val layer = Layer.createDefault(pageId)
        val sticky = StickyNoteElement(
            id = "sticky_custom_text",
            layerId = layer.id,
            x = 125f,
            y = 240f,
            widthWorld = 240f,
            heightWorld = 180f,
            title = "Important Formula",
            body = "ΔS ≥ 0 for isolated systems",
            noteColorArgb = StickyNoteElement.COLOR_MINT,
            textColorArgb = StickyNoteElement.TEXT_COLOR_NAVY,
            isCollapsed = false,
        )

        val bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                snapshot = PageSnapshot(pageId, listOf(layer), listOf(sticky)),
                outputStream = out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION,
            )
            out.toByteArray()
        }

        // Format header declares version 5
        assertEquals(0.toByte(), bytes[4])
        assertEquals(5.toByte(), bytes[5])

        val loaded = PageBinarySerializer.readSnapshot(ByteArrayInputStream(bytes))
        val restored = loaded.elements.single() as StickyNoteElement
        assertEquals(StickyNoteElement.TEXT_COLOR_NAVY, restored.textColorArgb)
        assertEquals(StickyNoteElement.COLOR_MINT, restored.noteColorArgb)
        assertEquals(125f, restored.x, 0.001f)
        assertEquals(240f, restored.y, 0.001f)
        assertFalse(restored.isCollapsed)

        // WAL v5 replay also preserves custom text color and collapsed toggle
        val walFile = File(tempFolder.root, "sticky_v5.wal")
        val updated = restored.withContent(textColorArgb = StickyNoteElement.TEXT_COLOR_BROWN, isCollapsed = true)
        WalJournal.appendRecord(walFile, WalRecord.AddElement(restored))
        WalJournal.appendRecord(walFile, WalRecord.ReplaceElements(listOf(restored.id), listOf(updated)))

        val replayMap = LinkedHashMap<String, Element>()
        WalJournal.replayInto(walFile, replayMap)
        val replayed = replayMap[restored.id] as StickyNoteElement
        assertEquals(StickyNoteElement.TEXT_COLOR_BROWN, replayed.textColorArgb)
        assertTrue(replayed.isCollapsed)
    }

    @Test
    fun readingLegacyV4StickyNoteDefaultsTextColorToHighContrastCharcoal() {
        val pageId = "page_legacy_v4"
        val layer = Layer.createDefault(pageId)
        val sticky = StickyNoteElement(
            id = "sticky_v4",
            layerId = layer.id,
            x = 40f,
            y = 60f,
            title = "Legacy Note",
            body = "Saved in Phase 5.0",
            noteColorArgb = StickyNoteElement.COLOR_YELLOW,
            textColorArgb = StickyNoteElement.TEXT_COLOR_WHITE, // omitted in v4 payload
            isCollapsed = true,
        )

        val v4Bytes = ByteArrayOutputStream().use { out ->
            PageBinarySerializer.writeSnapshot(
                snapshot = PageSnapshot(pageId, listOf(layer), listOf(sticky)),
                outputStream = out,
                formatVersion = PageBinarySerializer.FORMAT_VERSION_V4,
            )
            out.toByteArray()
        }

        val loaded = PageBinarySerializer.readSnapshot(ByteArrayInputStream(v4Bytes))
        val restored = loaded.elements.single() as StickyNoteElement
        assertEquals(StickyNoteElement.DEFAULT_TEXT_COLOR, restored.textColorArgb)
    }

    @Test
    fun inPlaceCollapseTogglePreservesExactAnchorOriginAndValidButtonBounds() {
        val collapsed = StickyNoteElement(
            id = "sticky_toggle",
            layerId = "l1",
            x = 180f,
            y = 320f,
            widthWorld = 220f,
            heightWorld = 168f,
            isCollapsed = true,
        )

        // Expand in place -> exact same (x, y)
        val expanded = collapsed.toggleCollapsed()
        assertFalse(expanded.isCollapsed)
        assertEquals(180f, expanded.x, 0.001f)
        assertEquals(320f, expanded.y, 0.001f)
        assertTrue(expanded.boundingBox.width > collapsed.boundingBox.width)

        // Collapse and Edit buttons sit cleanly inside the expanded header without overlapping
        val collapseBtn = expanded.collapseButtonBounds()
        val editBtn = expanded.editButtonBounds()
        assertTrue(editBtn.right < collapseBtn.left)
        assertTrue(collapseBtn.right <= expanded.x + expanded.widthWorld)
        assertTrue(collapseBtn.top >= expanded.y)

        // Collapse back -> exact same (x, y) and collapsed badge bounds
        val collapsedAgain = expanded.toggleCollapsed()
        assertTrue(collapsedAgain.isCollapsed)
        assertEquals(180f, collapsedAgain.x, 0.001f)
        assertEquals(320f, collapsedAgain.y, 0.001f)
        assertEquals(collapsed.boundingBox, collapsedAgain.boundingBox)
    }
}
