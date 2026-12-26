package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.StrokeElement
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32

sealed class WalRecord {
    data class AddStroke(val stroke: StrokeElement) : WalRecord()
    data class RemoveStrokes(val strokeIds: List<String>) : WalRecord()
    data class RestoreStrokes(val strokes: List<StrokeElement>) : WalRecord()
    data object ClearPage : WalRecord()

    // Phase 4 & 4.1 extensible records (shapes, text, groups, partial erase splits, lasso transforms, multi-layer updates)
    data class AddElement(val element: Element) : WalRecord()
    data class ReplaceElements(
        val removeIds: List<String>,
        val addElements: List<Element>,
    ) : WalRecord()
    data class SetLayers(val layers: List<Layer>) : WalRecord()
}

/**
 * Crash-safe binary Write-Ahead Log (`page_{pageId}.wal`).
 *
 * Each record is length-prefixed and protected by a CRC32 checksum:
 *   [2B magic 0x5741 "WA"] [1B opCode] [4B payloadLen] [payload bytes] [4B crc32(opCode + payload)]
 *
 * OpCodes 5 & 6 decode legacy v2 element records (without groupId); OpCodes 8 & 9 encode/decode
 * v3 element records (with groupId and TextElement).
 */
object WalJournal {
    private const val RECORD_MAGIC: Short = 0x5741 // "WA"
    private const val OP_ADD_STROKE: Byte = 1
    private const val OP_REMOVE_STROKES: Byte = 2
    private const val OP_RESTORE_STROKES: Byte = 3
    private const val OP_CLEAR_PAGE: Byte = 4
    private const val OP_ADD_ELEMENT_V2: Byte = 5
    private const val OP_REPLACE_ELEMENTS_V2: Byte = 6
    private const val OP_SET_LAYERS: Byte = 7
    private const val OP_ADD_ELEMENT_V3: Byte = 8
    private const val OP_REPLACE_ELEMENTS_V3: Byte = 9
    private const val OP_ADD_ELEMENT_V4: Byte = 10
    private const val OP_REPLACE_ELEMENTS_V4: Byte = 11
    private const val OP_ADD_ELEMENT_V5: Byte = 12
    private const val OP_REPLACE_ELEMENTS_V5: Byte = 13
    private const val MAX_PAYLOAD_BYTES = 16 * 1024 * 1024

    fun appendRecord(walFile: File, record: WalRecord) {
        walFile.parentFile?.mkdirs()
        val opCode: Byte
        val payloadOut = ByteArrayOutputStream(256)
        val dataOut = DataOutputStream(payloadOut)

        when (record) {
            is WalRecord.AddStroke -> {
                if (record.stroke.groupId == null) {
                    opCode = OP_ADD_STROKE
                    PageBinarySerializer.writeStrokeBody(dataOut, record.stroke, includeGroupId = false)
                } else {
                    opCode = OP_ADD_ELEMENT_V5
                    PageBinarySerializer.writeElement(
                        dataOut,
                        record.stroke,
                        includeGroupId = true,
                        includeV4Fields = true,
                        includeV5Fields = true,
                    )
                }
            }
            is WalRecord.RemoveStrokes -> {
                opCode = OP_REMOVE_STROKES
                dataOut.writeInt(record.strokeIds.size)
                for (id in record.strokeIds) {
                    dataOut.writeUTF(id)
                }
            }
            is WalRecord.RestoreStrokes -> {
                opCode = OP_RESTORE_STROKES
                dataOut.writeInt(record.strokes.size)
                for (stroke in record.strokes) {
                    PageBinarySerializer.writeStrokeBody(dataOut, stroke, includeGroupId = false)
                }
            }
            WalRecord.ClearPage -> {
                opCode = OP_CLEAR_PAGE
            }
            is WalRecord.AddElement -> {
                opCode = OP_ADD_ELEMENT_V5
                PageBinarySerializer.writeElement(
                    dataOut,
                    record.element,
                    includeGroupId = true,
                    includeV4Fields = true,
                    includeV5Fields = true,
                )
            }
            is WalRecord.ReplaceElements -> {
                opCode = OP_REPLACE_ELEMENTS_V5
                dataOut.writeInt(record.removeIds.size)
                for (id in record.removeIds) {
                    dataOut.writeUTF(id)
                }
                dataOut.writeInt(record.addElements.size)
                for (el in record.addElements) {
                    PageBinarySerializer.writeElement(
                        dataOut,
                        el,
                        includeGroupId = true,
                        includeV4Fields = true,
                        includeV5Fields = true,
                    )
                }
            }
            is WalRecord.SetLayers -> {
                opCode = OP_SET_LAYERS
                dataOut.writeInt(record.layers.size)
                for (layer in record.layers) {
                    dataOut.writeUTF(layer.pageId)
                    PageBinarySerializer.writeLayer(dataOut, layer)
                }
            }
        }
        dataOut.flush()
        val payload = payloadOut.toByteArray()

        val crc = CRC32()
        crc.update(opCode.toInt())
        crc.update(payload)
        val checksum = crc.value.toInt()

        FileOutputStream(walFile, true).use { fos ->
            val frameOut = DataOutputStream(fos)
            frameOut.writeShort(RECORD_MAGIC.toInt())
            frameOut.writeByte(opCode.toInt())
            frameOut.writeInt(payload.size)
            frameOut.write(payload)
            frameOut.writeInt(checksum)
            frameOut.flush()
            fos.fd.sync()
        }
    }

    /**
     * Replays all valid checksummed records from [walFile] onto [orderedElements] (and optionally [layersOut]).
     * Returns the count of valid records applied. Truncated/corrupt trailing records are safely ignored.
     */
    fun replayInto(
        walFile: File,
        orderedElements: LinkedHashMap<String, Element>,
        layersOut: MutableList<Layer>? = null,
    ): Int {
        if (!walFile.exists() || walFile.length() == 0L) return 0

        var appliedCount = 0
        FileInputStream(walFile).use { fis ->
            val input = DataInputStream(BufferedInputStream(fis, 8192))
            while (true) {
                val magic = try {
                    input.readShort()
                } catch (_: EOFException) {
                    break
                }
                if (magic != RECORD_MAGIC) break

                val opCode = try {
                    input.readByte()
                } catch (_: EOFException) {
                    break
                }
                val payloadLen = try {
                    input.readInt()
                } catch (_: EOFException) {
                    break
                }
                if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_BYTES) break

                val payload = ByteArray(payloadLen)
                try {
                    input.readFully(payload)
                } catch (_: EOFException) {
                    break
                }

                val expectedCrc = try {
                    input.readInt()
                } catch (_: EOFException) {
                    break
                }

                val crc = CRC32()
                crc.update(opCode.toInt())
                crc.update(payload)
                if (crc.value.toInt() != expectedCrc) break

                val payloadIn = DataInputStream(ByteArrayInputStream(payload))
                try {
                    when (opCode) {
                        OP_ADD_STROKE -> {
                            val stroke = PageBinarySerializer.readStrokeBody(payloadIn, includeGroupId = false)
                            orderedElements[stroke.id] = stroke
                        }
                        OP_REMOVE_STROKES -> {
                            val count = payloadIn.readInt()
                            for (i in 0 until count) {
                                orderedElements.remove(payloadIn.readUTF())
                            }
                        }
                        OP_RESTORE_STROKES -> {
                            val count = payloadIn.readInt()
                            for (i in 0 until count) {
                                val stroke = PageBinarySerializer.readStrokeBody(payloadIn, includeGroupId = false)
                                orderedElements[stroke.id] = stroke
                            }
                        }
                        OP_CLEAR_PAGE -> {
                            orderedElements.clear()
                        }
                        OP_ADD_ELEMENT_V2 -> {
                            val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = false, includeV4Fields = false, includeV5Fields = false)
                            orderedElements[el.id] = el
                        }
                        OP_ADD_ELEMENT_V3 -> {
                            val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = true, includeV4Fields = false, includeV5Fields = false)
                            orderedElements[el.id] = el
                        }
                        OP_ADD_ELEMENT_V4 -> {
                            val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = true, includeV4Fields = true, includeV5Fields = false)
                            orderedElements[el.id] = el
                        }
                        OP_ADD_ELEMENT_V5 -> {
                            val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = true, includeV4Fields = true, includeV5Fields = true)
                            orderedElements[el.id] = el
                        }
                        OP_REPLACE_ELEMENTS_V2 -> {
                            val removeCount = payloadIn.readInt()
                            for (i in 0 until removeCount) {
                                orderedElements.remove(payloadIn.readUTF())
                            }
                            val addCount = payloadIn.readInt()
                            for (i in 0 until addCount) {
                                val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = false, includeV4Fields = false, includeV5Fields = false)
                                orderedElements[el.id] = el
                            }
                        }
                        OP_REPLACE_ELEMENTS_V3 -> {
                            val removeCount = payloadIn.readInt()
                            for (i in 0 until removeCount) {
                                orderedElements.remove(payloadIn.readUTF())
                            }
                            val addCount = payloadIn.readInt()
                            for (i in 0 until addCount) {
                                val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = true, includeV4Fields = false, includeV5Fields = false)
                                orderedElements[el.id] = el
                            }
                        }
                        OP_REPLACE_ELEMENTS_V4 -> {
                            val removeCount = payloadIn.readInt()
                            for (i in 0 until removeCount) {
                                orderedElements.remove(payloadIn.readUTF())
                            }
                            val addCount = payloadIn.readInt()
                            for (i in 0 until addCount) {
                                val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = true, includeV4Fields = true, includeV5Fields = false)
                                orderedElements[el.id] = el
                            }
                        }
                        OP_REPLACE_ELEMENTS_V5 -> {
                            val removeCount = payloadIn.readInt()
                            for (i in 0 until removeCount) {
                                orderedElements.remove(payloadIn.readUTF())
                            }
                            val addCount = payloadIn.readInt()
                            for (i in 0 until addCount) {
                                val el = PageBinarySerializer.readElement(payloadIn, includeGroupId = true, includeV4Fields = true, includeV5Fields = true)
                                orderedElements[el.id] = el
                            }
                        }
                        OP_SET_LAYERS -> {
                            val count = payloadIn.readInt()
                            val parsed = ArrayList<Layer>(count.coerceAtLeast(1))
                            for (i in 0 until count) {
                                val pid = payloadIn.readUTF()
                                parsed.add(PageBinarySerializer.readLayer(payloadIn, pid))
                            }
                            if (layersOut != null && parsed.isNotEmpty()) {
                                layersOut.clear()
                                layersOut.addAll(parsed)
                            }
                        }
                        else -> break
                    }
                    appliedCount++
                } catch (_: Exception) {
                    break
                }
            }
        }
        return appliedCount
    }
}
