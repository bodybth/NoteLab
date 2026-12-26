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

    // Phase 4 extensible records (shapes, partial erase splits, lasso transforms, multi-layer updates)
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
 * On replay after an abrupt kill/Force Stop, any partially written trailing record fails
 * EOF or CRC verification and is safely discarded while preserving all prior committed records.
 */
object WalJournal {
    private const val RECORD_MAGIC: Short = 0x5741 // "WA"
    private const val OP_ADD_STROKE: Byte = 1
    private const val OP_REMOVE_STROKES: Byte = 2
    private const val OP_RESTORE_STROKES: Byte = 3
    private const val OP_CLEAR_PAGE: Byte = 4
    private const val OP_ADD_ELEMENT: Byte = 5
    private const val OP_REPLACE_ELEMENTS: Byte = 6
    private const val OP_SET_LAYERS: Byte = 7
    private const val MAX_PAYLOAD_BYTES = 16 * 1024 * 1024

    fun appendRecord(walFile: File, record: WalRecord) {
        walFile.parentFile?.mkdirs()
        val opCode: Byte
        val payloadOut = ByteArrayOutputStream(256)
        val dataOut = DataOutputStream(payloadOut)

        when (record) {
            is WalRecord.AddStroke -> {
                opCode = OP_ADD_STROKE
                PageBinarySerializer.writeStrokeBody(dataOut, record.stroke)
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
                    PageBinarySerializer.writeStrokeBody(dataOut, stroke)
                }
            }
            WalRecord.ClearPage -> {
                opCode = OP_CLEAR_PAGE
            }
            is WalRecord.AddElement -> {
                opCode = OP_ADD_ELEMENT
                PageBinarySerializer.writeElement(dataOut, record.element)
            }
            is WalRecord.ReplaceElements -> {
                opCode = OP_REPLACE_ELEMENTS
                dataOut.writeInt(record.removeIds.size)
                for (id in record.removeIds) {
                    dataOut.writeUTF(id)
                }
                dataOut.writeInt(record.addElements.size)
                for (el in record.addElements) {
                    PageBinarySerializer.writeElement(dataOut, el)
                }
            }
            is WalRecord.SetLayers -> {
                opCode = OP_SET_LAYERS
                dataOut.writeInt(record.layers.size)
                for (layer in record.layers) {
                    PageBinarySerializer.writeLayer(dataOut, layer)
                }
            }
        }
        dataOut.flush()
        val payload = payloadOut.toByteArray()
        val crc = computeCrc(opCode, payload)

        FileOutputStream(walFile, true).use { fos ->
            val out = DataOutputStream(fos)
            out.writeShort(RECORD_MAGIC.toInt())
            out.writeByte(opCode.toInt())
            out.writeInt(payload.size)
            out.write(payload)
            out.writeInt(crc)
            out.flush()
            fos.fd.sync()
        }
    }

    fun readValidRecords(walFile: File): List<WalRecord> {
        if (!walFile.exists() || walFile.length() == 0L) return emptyList()
        val records = mutableListOf<WalRecord>()
        FileInputStream(walFile).use { fis ->
            val input = DataInputStream(BufferedInputStream(fis, 8192))
            while (true) {
                val magic = try {
                    input.readShort()
                } catch (_: EOFException) {
                    break
                }
                if (magic != RECORD_MAGIC) break

                val opCode: Byte
                val payloadLen: Int
                val payload: ByteArray
                val storedCrc: Int
                try {
                    opCode = input.readByte()
                    payloadLen = input.readInt()
                    if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_BYTES) break
                    payload = ByteArray(payloadLen)
                    input.readFully(payload)
                    storedCrc = input.readInt()
                } catch (_: EOFException) {
                    break
                }

                if (computeCrc(opCode, payload) != storedCrc) {
                    break
                }

                val parsed = parseRecord(opCode, payload) ?: break
                records.add(parsed)
            }
        }
        return records
    }

    fun replayInto(
        walFile: File,
        orderedElements: LinkedHashMap<String, Element>,
        layersOut: MutableList<Layer>? = null,
    ): Int {
        val records = readValidRecords(walFile)
        for (record in records) {
            when (record) {
                is WalRecord.AddStroke -> {
                    orderedElements[record.stroke.id] = record.stroke
                }
                is WalRecord.RemoveStrokes -> {
                    for (id in record.strokeIds) {
                        orderedElements.remove(id)
                    }
                }
                is WalRecord.RestoreStrokes -> {
                    for (stroke in record.strokes) {
                        orderedElements[stroke.id] = stroke
                    }
                }
                WalRecord.ClearPage -> {
                    orderedElements.clear()
                }
                is WalRecord.AddElement -> {
                    orderedElements[record.element.id] = record.element
                }
                is WalRecord.ReplaceElements -> {
                    for (id in record.removeIds) {
                        orderedElements.remove(id)
                    }
                    for (el in record.addElements) {
                        orderedElements[el.id] = el
                    }
                }
                is WalRecord.SetLayers -> {
                    if (layersOut != null && record.layers.isNotEmpty()) {
                        layersOut.clear()
                        layersOut.addAll(record.layers)
                    }
                }
            }
        }
        return records.size
    }

    private fun parseRecord(opCode: Byte, payload: ByteArray): WalRecord? {
        return try {
            val input = DataInputStream(ByteArrayInputStream(payload))
            when (opCode) {
                OP_ADD_STROKE -> WalRecord.AddStroke(PageBinarySerializer.readStrokeBody(input))
                OP_REMOVE_STROKES -> {
                    val count = input.readInt()
                    if (count < 0 || count > 500_000) return null
                    val ids = ArrayList<String>(count)
                    repeat(count) { ids.add(input.readUTF()) }
                    WalRecord.RemoveStrokes(ids)
                }
                OP_RESTORE_STROKES -> {
                    val count = input.readInt()
                    if (count < 0 || count > 500_000) return null
                    val strokes = ArrayList<StrokeElement>(count)
                    repeat(count) { strokes.add(PageBinarySerializer.readStrokeBody(input)) }
                    WalRecord.RestoreStrokes(strokes)
                }
                OP_CLEAR_PAGE -> WalRecord.ClearPage
                OP_ADD_ELEMENT -> {
                    val el = PageBinarySerializer.readElement(input) ?: return null
                    WalRecord.AddElement(el)
                }
                OP_REPLACE_ELEMENTS -> {
                    val removeCount = input.readInt()
                    if (removeCount < 0 || removeCount > 500_000) return null
                    val removeIds = ArrayList<String>(removeCount)
                    repeat(removeCount) { removeIds.add(input.readUTF()) }

                    val addCount = input.readInt()
                    if (addCount < 0 || addCount > 500_000) return null
                    val addElements = ArrayList<Element>(addCount)
                    repeat(addCount) {
                        PageBinarySerializer.readElement(input)?.let { addElements.add(it) }
                    }
                    WalRecord.ReplaceElements(removeIds, addElements)
                }
                OP_SET_LAYERS -> {
                    val count = input.readInt()
                    if (count < 0 || count > 1_000) return null
                    val layers = ArrayList<Layer>(count)
                    repeat(count) { layers.add(PageBinarySerializer.readLayer(input)) }
                    WalRecord.SetLayers(layers)
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun computeCrc(opCode: Byte, payload: ByteArray): Int {
        val crc = CRC32()
        crc.update(opCode.toInt())
        crc.update(payload)
        return crc.value.toInt()
    }
}
