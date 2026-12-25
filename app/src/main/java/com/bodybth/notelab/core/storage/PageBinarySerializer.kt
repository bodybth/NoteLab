package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import com.bodybth.notelab.core.model.StrokeElement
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
 *  - 2 bytes format version: 1
 *  - 1 byte compression flag: 1 = DEFLATE
 *  - DEFLATE-compressed payload:
 *      - pageId (UTF)
 *      - layerCount (Int) + Layer records
 *      - elementCount (Int) + [typeTag (Byte) + elementPayload] records
 */
object PageBinarySerializer {
    private val MAGIC = byteArrayOf('N'.code.toByte(), 'L'.code.toByte(), 'A'.code.toByte(), 'B'.code.toByte())
    const val FORMAT_VERSION: Short = 1
    private const val COMPRESSION_DEFLATE: Byte = 1

    fun writeSnapshot(snapshot: PageSnapshot, outputStream: OutputStream) {
        val headerOut = DataOutputStream(BufferedOutputStream(outputStream, 8192))
        headerOut.write(MAGIC)
        headerOut.writeShort(FORMAT_VERSION.toInt())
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
            for (element in snapshot.elements) {
                writeElement(dataOut, element)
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
        if (version != FORMAT_VERSION) {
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
        val layers = ArrayList<Layer>(layerCount)
        repeat(layerCount) {
            layers.add(readLayer(dataIn))
        }

        val elementCount = dataIn.readInt()
        if (elementCount < 0 || elementCount > 5_000_000) {
            throw IOException("Corrupt element count: $elementCount")
        }
        val elements = ArrayList<Element>(elementCount)
        repeat(elementCount) {
            val element = readElement(dataIn)
            if (element != null) {
                elements.add(element)
            }
        }

        return PageSnapshot(
            pageId = pageId,
            layers = layers,
            elements = elements,
        )
    }

    private fun writeLayer(out: DataOutputStream, layer: Layer) {
        out.writeUTF(layer.id)
        out.writeUTF(layer.pageId)
        out.writeUTF(layer.name)
        out.writeBoolean(layer.isVisible)
        out.writeBoolean(layer.isLocked)
        out.writeFloat(layer.opacity)
        out.writeInt(layer.orderIndex)
    }

    private fun readLayer(input: DataInputStream): Layer {
        val id = input.readUTF()
        val pageId = input.readUTF()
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

    internal fun writeElement(out: DataOutputStream, element: Element) {
        out.writeByte(element.typeTag.toInt())
        when (element) {
            is StrokeElement -> writeStrokeBody(out, element)
        }
    }

    internal fun readElement(input: DataInputStream): Element? {
        val typeTag = input.readByte()
        return when (typeTag) {
            Element.TYPE_STROKE -> readStrokeBody(input)
            else -> throw IOException("Unknown element typeTag: $typeTag")
        }
    }

    internal fun writeStrokeBody(out: DataOutputStream, stroke: StrokeElement) {
        out.writeUTF(stroke.id)
        out.writeUTF(stroke.layerId)
        out.writeByte(stroke.toolType.id.toInt())
        out.writeInt(stroke.colorArgb)
        out.writeFloat(stroke.widthWorld)
        out.writeFloat(stroke.opacity)
        out.writeFloat(stroke.softness)
        out.writeBoolean(stroke.adaptiveWidth)
        out.writeFloat(stroke.boundingBox.left)
        out.writeFloat(stroke.boundingBox.top)
        out.writeFloat(stroke.boundingBox.right)
        out.writeFloat(stroke.boundingBox.bottom)
        val floatCount = stroke.points.size
        out.writeInt(floatCount)
        for (i in 0 until floatCount) {
            out.writeFloat(stroke.points[i])
        }
    }

    internal fun readStrokeBody(input: DataInputStream): StrokeElement {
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
        val floatCount = input.readInt()
        if (floatCount < 0 || floatCount > 2_000_000 || floatCount % 2 != 0) {
            throw EOFException("Invalid stroke floatCount: $floatCount")
        }
        val points = FloatArray(floatCount)
        for (i in 0 until floatCount) {
            points[i] = input.readFloat()
        }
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
        )
    }
}
