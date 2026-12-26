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
import com.bodybth.notelab.core.model.WorldBounds
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * Versioned binary format for per-page snapshots (`page_{pageId}.nl`).
 *
 * File Layout:
 *  - 4 bytes magic: "NLAB"
 *  - 2 bytes format version:
 *      - `1` (Phase 1–3: StrokeElement + single/multi layers)
 *      - `2` (Phase 4: StrokeElement + ShapeElement + Multi-Layer)
 *      - `3` (Phase 4.1: StrokeElement + ShapeElement + TextElement + optional persistent `groupId`)
 *      - `4` (Phase 5: + ImageElement referencing external assetId, StickyNoteElement, rich TextElement styling)
 *  - 1 byte compression flag: 1 = DEFLATE
 *
 * Strictly backwards-compatible: `readSnapshot` seamlessly reads `version = 1`, `2`, `3`, and `4` files.
 */
object PageBinarySerializer {
    private val MAGIC = byteArrayOf('N'.code.toByte(), 'L'.code.toByte(), 'A'.code.toByte(), 'B'.code.toByte())
    const val FORMAT_VERSION_V1: Short = 1
    const val FORMAT_VERSION_V2: Short = 2
    const val FORMAT_VERSION_V3: Short = 3
    const val FORMAT_VERSION_V4: Short = 4
    const val FORMAT_VERSION: Short = 5
    private const val COMPRESSION_DEFLATE: Byte = 1

    fun writeSnapshot(
        snapshot: PageSnapshot,
        outputStream: OutputStream,
        formatVersion: Short = FORMAT_VERSION,
    ) {
        val headerOut = DataOutputStream(BufferedOutputStream(outputStream, 8192))
        headerOut.write(MAGIC)
        headerOut.writeShort(formatVersion.toInt())
        headerOut.writeByte(COMPRESSION_DEFLATE.toInt())
        headerOut.flush()

        val deflater = Deflater(Deflater.BEST_SPEED)
        val deflateOut = DeflaterOutputStream(headerOut, deflater, 8192)
        val dataOut = DataOutputStream(BufferedOutputStream(deflateOut, 8192))
        try {
            dataOut.writeUTF(snapshot.pageId)

            dataOut.writeInt(snapshot.layers.size)
            for (layer in snapshot.layers) {
                writeLayer(dataOut, layer)
            }

            dataOut.writeInt(snapshot.elements.size)
            val includeGroupId = formatVersion >= FORMAT_VERSION_V3
            val includeV4Fields = formatVersion >= FORMAT_VERSION_V4
            val includeV5Fields = formatVersion >= FORMAT_VERSION
            for (element in snapshot.elements) {
                writeElement(
                    out = dataOut,
                    element = element,
                    includeGroupId = includeGroupId,
                    includeV4Fields = includeV4Fields,
                    includeV5Fields = includeV5Fields,
                )
            }
            dataOut.flush()
            deflateOut.finish()
            headerOut.flush()
        } finally {
            deflater.end()
        }
    }

    fun readSnapshot(inputStream: InputStream): PageSnapshot {
        val buffered = BufferedInputStream(inputStream, 8192)
        val headerIn = DataInputStream(buffered)
        val magic = ByteArray(4)
        headerIn.readFully(magic)
        if (!magic.contentEquals(MAGIC)) {
            throw IOException("Invalid NoteLab page file magic header")
        }
        val version = headerIn.readShort()
        if (
            version != FORMAT_VERSION_V1 &&
            version != FORMAT_VERSION_V2 &&
            version != FORMAT_VERSION_V3 &&
            version != FORMAT_VERSION_V4 &&
            version != FORMAT_VERSION
        ) {
            throw IOException("Unsupported NoteLab page format version: $version")
        }
        val compression = headerIn.readByte()
        if (compression != COMPRESSION_DEFLATE) {
            throw IOException("Unsupported compression flag: $compression")
        }

        val dataIn = DataInputStream(BufferedInputStream(InflaterInputStream(buffered), 8192))
        val pageId = dataIn.readUTF()

        val layerCount = dataIn.readInt()
        if (layerCount < 0 || layerCount > 10_000) {
            throw IOException("Corrupt layer count: $layerCount")
        }
        val layers = ArrayList<Layer>(layerCount.coerceAtLeast(1))
        for (i in 0 until layerCount) {
            layers.add(readLayer(dataIn, pageId))
        }
        if (layers.isEmpty()) {
            layers.add(Layer.createDefault(pageId))
        }

        val elementCount = dataIn.readInt()
        if (elementCount < 0 || elementCount > 5_000_000) {
            throw IOException("Corrupt element count: $elementCount")
        }
        val includeGroupId = version >= FORMAT_VERSION_V3
        val includeV4Fields = version >= FORMAT_VERSION_V4
        val includeV5Fields = version >= FORMAT_VERSION
        val elements = ArrayList<Element>(elementCount.coerceAtMost(4096))
        for (i in 0 until elementCount) {
            elements.add(
                readElement(
                    input = dataIn,
                    includeGroupId = includeGroupId,
                    includeV4Fields = includeV4Fields,
                    includeV5Fields = includeV5Fields,
                ),
            )
        }

        return PageSnapshot(
            pageId = pageId,
            layers = layers,
            elements = elements,
        )
    }

    internal fun writeLayer(out: DataOutputStream, layer: Layer) {
        out.writeUTF(layer.id)
        out.writeUTF(layer.name)
        out.writeBoolean(layer.isVisible)
        out.writeBoolean(layer.isLocked)
        out.writeFloat(layer.opacity)
        out.writeInt(layer.orderIndex)
    }

    internal fun readLayer(input: DataInputStream, pageId: String): Layer {
        val id = input.readUTF()
        val name = input.readUTF()
        val isVisible = input.readBoolean()
        val isLocked = input.readBoolean()
        val opacity = input.readFloat()
        val orderIndex = input.readInt()
        return Layer(
            id = id,
            pageId = pageId,
            name = name,
            isVisible = isVisible,
            isLocked = isLocked,
            opacity = opacity,
            orderIndex = orderIndex,
        )
    }

    internal fun writeElement(
        out: DataOutputStream,
        element: Element,
        includeGroupId: Boolean = true,
        includeV4Fields: Boolean = true,
        includeV5Fields: Boolean = true,
    ) {
        when (element) {
            is StrokeElement -> {
                out.writeByte(Element.TYPE_STROKE.toInt())
                writeStrokeBody(out, element, includeGroupId = includeGroupId)
            }
            is ShapeElement -> {
                out.writeByte(Element.TYPE_SHAPE.toInt())
                writeShapeBody(out, element, includeGroupId = includeGroupId)
            }
            is TextElement -> {
                out.writeByte(Element.TYPE_TEXT.toInt())
                writeTextBody(out, element, includeGroupId = includeGroupId, includeV4Fields = includeV4Fields)
            }
            is ImageElement -> {
                out.writeByte(Element.TYPE_IMAGE.toInt())
                writeImageBody(out, element, includeGroupId = includeGroupId)
            }
            is StickyNoteElement -> {
                out.writeByte(Element.TYPE_STICKY_NOTE.toInt())
                writeStickyNoteBody(
                    out = out,
                    note = element,
                    includeGroupId = includeGroupId,
                    includeV5Fields = includeV5Fields,
                )
            }
        }
    }

    internal fun readElement(
        input: DataInputStream,
        includeGroupId: Boolean = true,
        includeV4Fields: Boolean = true,
        includeV5Fields: Boolean = true,
    ): Element {
        val typeTag = input.readByte()
        return when (typeTag) {
            Element.TYPE_STROKE -> readStrokeBody(input, includeGroupId = includeGroupId)
            Element.TYPE_SHAPE -> readShapeBody(input, includeGroupId = includeGroupId)
            Element.TYPE_TEXT -> readTextBody(input, includeGroupId = includeGroupId, includeV4Fields = includeV4Fields)
            Element.TYPE_IMAGE -> readImageBody(input, includeGroupId = includeGroupId)
            Element.TYPE_STICKY_NOTE -> readStickyNoteBody(
                input = input,
                includeGroupId = includeGroupId,
                includeV5Fields = includeV5Fields,
            )
            else -> throw IOException("Unsupported element type tag: $typeTag")
        }
    }

    internal fun writeStrokeBody(
        out: DataOutputStream,
        stroke: StrokeElement,
        includeGroupId: Boolean = false,
    ) {
        out.writeUTF(stroke.id)
        out.writeUTF(stroke.layerId)
        out.writeByte(stroke.toolType.id.toInt())
        out.writeInt(stroke.colorArgb)
        out.writeFloat(stroke.widthWorld)
        out.writeFloat(stroke.opacity)
        out.writeFloat(stroke.softness)
        out.writeBoolean(stroke.adaptiveWidth)

        val bounds = stroke.boundingBox
        out.writeFloat(bounds.left)
        out.writeFloat(bounds.top)
        out.writeFloat(bounds.right)
        out.writeFloat(bounds.bottom)

        val pointCount = stroke.pointCount
        out.writeInt(pointCount)
        for (i in 0 until pointCount * 2) {
            out.writeFloat(stroke.points[i])
        }
        if (includeGroupId) {
            writeOptionalUtf(out, stroke.groupId)
        }
    }

    internal fun readStrokeBody(
        input: DataInputStream,
        includeGroupId: Boolean = false,
    ): StrokeElement {
        val id = input.readUTF()
        val layerId = input.readUTF()
        val toolType = ToolType.fromId(input.readByte())
        val colorArgb = input.readInt()
        val widthWorld = input.readFloat()
        val opacity = input.readFloat()
        val softness = input.readFloat()
        val adaptiveWidth = input.readBoolean()

        val left = input.readFloat()
        val top = input.readFloat()
        val right = input.readFloat()
        val bottom = input.readFloat()

        val pointCount = input.readInt()
        if (pointCount < 0 || pointCount > 2_000_000) {
            throw IOException("Corrupt point count: $pointCount")
        }
        val points = FloatArray(pointCount * 2)
        for (i in 0 until pointCount * 2) {
            points[i] = try {
                input.readFloat()
            } catch (e: EOFException) {
                throw IOException("Unexpected EOF while reading stroke points", e)
            }
        }
        val groupId = if (includeGroupId) readOptionalUtf(input) else null

        return StrokeElement(
            id = id,
            layerId = layerId,
            toolType = toolType,
            colorArgb = colorArgb,
            widthWorld = widthWorld,
            opacity = opacity,
            softness = softness,
            adaptiveWidth = adaptiveWidth,
            points = points,
            boundingBox = WorldBounds(left, top, right, bottom),
            groupId = groupId,
        )
    }

    internal fun writeShapeBody(
        out: DataOutputStream,
        shape: ShapeElement,
        includeGroupId: Boolean = false,
    ) {
        out.writeUTF(shape.id)
        out.writeUTF(shape.layerId)
        out.writeByte(shape.shapeType.id.toInt())
        out.writeInt(shape.colorArgb)
        out.writeFloat(shape.widthWorld)
        out.writeFloat(shape.opacity)
        out.writeBoolean(shape.fillEnabled)
        out.writeInt(shape.fillColorArgb)
        out.writeFloat(shape.fillOpacity)
        out.writeFloat(shape.startX)
        out.writeFloat(shape.startY)
        out.writeFloat(shape.endX)
        out.writeFloat(shape.endY)
        out.writeFloat(shape.rotationDeg)
        val b = shape.boundingBox
        out.writeFloat(b.left)
        out.writeFloat(b.top)
        out.writeFloat(b.right)
        out.writeFloat(b.bottom)
        if (includeGroupId) {
            writeOptionalUtf(out, shape.groupId)
        }
    }

    internal fun readShapeBody(
        input: DataInputStream,
        includeGroupId: Boolean = false,
    ): ShapeElement {
        val id = input.readUTF()
        val layerId = input.readUTF()
        val shapeType = ShapeType.fromId(input.readByte())
        val colorArgb = input.readInt()
        val widthWorld = input.readFloat()
        val opacity = input.readFloat()
        val fillEnabled = input.readBoolean()
        val fillColorArgb = input.readInt()
        val fillOpacity = input.readFloat()
        val startX = input.readFloat()
        val startY = input.readFloat()
        val endX = input.readFloat()
        val endY = input.readFloat()
        val rotationDeg = input.readFloat()
        val left = input.readFloat()
        val top = input.readFloat()
        val right = input.readFloat()
        val bottom = input.readFloat()
        val groupId = if (includeGroupId) readOptionalUtf(input) else null

        return ShapeElement(
            id = id,
            layerId = layerId,
            shapeType = shapeType,
            colorArgb = colorArgb,
            widthWorld = widthWorld,
            opacity = opacity,
            fillEnabled = fillEnabled,
            fillColorArgb = fillColorArgb,
            fillOpacity = fillOpacity,
            startX = startX,
            startY = startY,
            endX = endX,
            endY = endY,
            rotationDeg = rotationDeg,
            boundingBox = WorldBounds(left, top, right, bottom),
            groupId = groupId,
        )
    }

    internal fun writeTextBody(
        out: DataOutputStream,
        textEl: TextElement,
        includeGroupId: Boolean = true,
        includeV4Fields: Boolean = true,
    ) {
        out.writeUTF(textEl.id)
        out.writeUTF(textEl.layerId)
        writeLengthPrefixedUtf8(out, textEl.text)
        out.writeFloat(textEl.x)
        out.writeFloat(textEl.y)
        out.writeFloat(textEl.widthWorld)
        out.writeFloat(textEl.fontSizeWorld)
        out.writeInt(textEl.colorArgb)
        out.writeFloat(textEl.opacity)
        out.writeFloat(textEl.rotationDeg)
        val b = textEl.boundingBox
        out.writeFloat(b.left)
        out.writeFloat(b.top)
        out.writeFloat(b.right)
        out.writeFloat(b.bottom)
        if (includeGroupId) {
            writeOptionalUtf(out, textEl.groupId)
        }
        if (includeV4Fields) {
            out.writeBoolean(textEl.isBold)
            out.writeBoolean(textEl.isItalic)
            out.writeByte(textEl.alignment.id.toInt())
            out.writeInt(textEl.backgroundColorArgb)
        }
    }

    internal fun readTextBody(
        input: DataInputStream,
        includeGroupId: Boolean = true,
        includeV4Fields: Boolean = true,
    ): TextElement {
        val id = input.readUTF()
        val layerId = input.readUTF()
        val text = readLengthPrefixedUtf8(input)
        val x = input.readFloat()
        val y = input.readFloat()
        val widthWorld = input.readFloat()
        val fontSizeWorld = input.readFloat()
        val colorArgb = input.readInt()
        val opacity = input.readFloat()
        val rotationDeg = input.readFloat()
        val left = input.readFloat()
        val top = input.readFloat()
        val right = input.readFloat()
        val bottom = input.readFloat()
        val groupId = if (includeGroupId) readOptionalUtf(input) else null
        val isBold = if (includeV4Fields) input.readBoolean() else false
        val isItalic = if (includeV4Fields) input.readBoolean() else false
        val alignment = if (includeV4Fields) TextAlignment.fromId(input.readByte()) else TextAlignment.LEFT
        val bgColor = if (includeV4Fields) input.readInt() else 0

        return TextElement(
            id = id,
            layerId = layerId,
            text = text,
            x = x,
            y = y,
            widthWorld = widthWorld,
            fontSizeWorld = fontSizeWorld,
            colorArgb = colorArgb,
            opacity = opacity,
            rotationDeg = rotationDeg,
            boundingBox = WorldBounds(left, top, right, bottom),
            groupId = groupId,
            isBold = isBold,
            isItalic = isItalic,
            alignment = alignment,
            backgroundColorArgb = bgColor,
        )
    }

    internal fun writeImageBody(
        out: DataOutputStream,
        image: ImageElement,
        includeGroupId: Boolean = true,
    ) {
        out.writeUTF(image.id)
        out.writeUTF(image.layerId)
        out.writeUTF(image.assetId)
        out.writeFloat(image.x)
        out.writeFloat(image.y)
        out.writeFloat(image.widthWorld)
        out.writeFloat(image.heightWorld)
        out.writeFloat(image.rotationDeg)
        out.writeFloat(image.opacity)
        val crop = image.cropRect
        if (crop == null) {
            out.writeBoolean(false)
        } else {
            out.writeBoolean(true)
            out.writeFloat(crop.left)
            out.writeFloat(crop.top)
            out.writeFloat(crop.right)
            out.writeFloat(crop.bottom)
        }
        val b = image.boundingBox
        out.writeFloat(b.left)
        out.writeFloat(b.top)
        out.writeFloat(b.right)
        out.writeFloat(b.bottom)
        if (includeGroupId) {
            writeOptionalUtf(out, image.groupId)
        }
    }

    internal fun readImageBody(
        input: DataInputStream,
        includeGroupId: Boolean = true,
    ): ImageElement {
        val id = input.readUTF()
        val layerId = input.readUTF()
        val assetId = input.readUTF()
        val x = input.readFloat()
        val y = input.readFloat()
        val widthWorld = input.readFloat()
        val heightWorld = input.readFloat()
        val rotationDeg = input.readFloat()
        val opacity = input.readFloat()
        val crop = if (input.readBoolean()) {
            NormalizedCropRect(
                left = input.readFloat(),
                top = input.readFloat(),
                right = input.readFloat(),
                bottom = input.readFloat(),
            ).clamped()
        } else {
            null
        }
        val left = input.readFloat()
        val top = input.readFloat()
        val right = input.readFloat()
        val bottom = input.readFloat()
        val groupId = if (includeGroupId) readOptionalUtf(input) else null

        return ImageElement(
            id = id,
            layerId = layerId,
            assetId = assetId,
            x = x,
            y = y,
            widthWorld = widthWorld,
            heightWorld = heightWorld,
            rotationDeg = rotationDeg,
            opacity = opacity,
            cropRect = crop,
            boundingBox = WorldBounds(left, top, right, bottom),
            groupId = groupId,
        )
    }

    internal fun writeStickyNoteBody(
        out: DataOutputStream,
        note: StickyNoteElement,
        includeGroupId: Boolean = true,
        includeV5Fields: Boolean = true,
    ) {
        out.writeUTF(note.id)
        out.writeUTF(note.layerId)
        out.writeFloat(note.x)
        out.writeFloat(note.y)
        out.writeFloat(note.widthWorld)
        out.writeFloat(note.heightWorld)
        writeLengthPrefixedUtf8(out, note.title)
        writeLengthPrefixedUtf8(out, note.body)
        out.writeInt(note.noteColorArgb)
        out.writeBoolean(note.isCollapsed)
        out.writeFloat(note.opacity)
        val b = note.boundingBox
        out.writeFloat(b.left)
        out.writeFloat(b.top)
        out.writeFloat(b.right)
        out.writeFloat(b.bottom)
        if (includeGroupId) {
            writeOptionalUtf(out, note.groupId)
        }
        if (includeV5Fields) {
            out.writeInt(note.textColorArgb)
        }
    }

    internal fun readStickyNoteBody(
        input: DataInputStream,
        includeGroupId: Boolean = true,
        includeV5Fields: Boolean = true,
    ): StickyNoteElement {
        val id = input.readUTF()
        val layerId = input.readUTF()
        val x = input.readFloat()
        val y = input.readFloat()
        val widthWorld = input.readFloat()
        val heightWorld = input.readFloat()
        val title = readLengthPrefixedUtf8(input)
        val body = readLengthPrefixedUtf8(input)
        val noteColorArgb = input.readInt()
        val isCollapsed = input.readBoolean()
        val opacity = input.readFloat()
        val left = input.readFloat()
        val top = input.readFloat()
        val right = input.readFloat()
        val bottom = input.readFloat()
        val groupId = if (includeGroupId) readOptionalUtf(input) else null
        val textColorArgb = if (includeV5Fields) input.readInt() else StickyNoteElement.DEFAULT_TEXT_COLOR

        return StickyNoteElement(
            id = id,
            layerId = layerId,
            x = x,
            y = y,
            widthWorld = widthWorld,
            heightWorld = heightWorld,
            title = title,
            body = body,
            noteColorArgb = noteColorArgb,
            textColorArgb = textColorArgb,
            isCollapsed = isCollapsed,
            opacity = opacity,
            boundingBox = WorldBounds(left, top, right, bottom),
            groupId = groupId,
        )
    }

    private fun writeLengthPrefixedUtf8(out: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readLengthPrefixedUtf8(input: DataInputStream): String {
        val len = input.readInt()
        if (len < 0 || len > 2_000_000) {
            throw IOException("Corrupt UTF-8 text length: $len")
        }
        val bytes = ByteArray(len)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun writeOptionalUtf(out: DataOutputStream, value: String?) {
        if (value == null) {
            out.writeBoolean(false)
        } else {
            out.writeBoolean(true)
            out.writeUTF(value)
        }
    }

    private fun readOptionalUtf(input: DataInputStream): String? =
        if (input.readBoolean()) input.readUTF() else null
}
