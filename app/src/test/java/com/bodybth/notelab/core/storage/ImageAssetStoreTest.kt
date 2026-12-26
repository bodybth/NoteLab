package com.bodybth.notelab.core.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class ImageAssetStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * Simulates strict Android ContentResolver streams (Samsung Gallery / Photo Picker / SAF)
     * that cannot be reset, marked, or re-opened.
     */
    private class OneShotNonResettableStream(private val data: ByteArray) : InputStream() {
        private var pos = 0
        var closed = false

        override fun markSupported(): Boolean = false
        override fun mark(readlimit: Int) = throw UnsupportedOperationException("mark not supported")
        override fun reset() = throw IOException("reset not supported on one-shot stream")

        override fun read(): Int {
            if (closed) throw IOException("Stream already closed")
            return if (pos < data.size) data[pos++].toInt() and 0xFF else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (closed) throw IOException("Stream already closed")
            if (pos >= data.size) return -1
            val n = minOf(len, data.size - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun singlePassCopyReadsNonResettableStreamOnceWithoutFailure() {
        // Simulated 96KB image payload spanning multiple 32KB chunks
        val payload = ByteArray(96 * 1024 + 317) { idx -> (idx * 31).toByte() }
        val stream = OneShotNonResettableStream(payload)
        val tempDest = File(tempFolder.root, "image_import/single_pass.tmp")

        val copiedBytes = stream.use { ins ->
            ImageDownsampler.copyStreamSinglePass(ins, tempDest)
        }

        assertEquals(payload.size.toLong(), copiedBytes)
        assertTrue(tempDest.exists())
        assertArrayEquals(payload, tempDest.readBytes())
        assertTrue(stream.closed)
    }

    @Test
    fun singlePassCopyRejectsEmptyStreamAndCleansUpTempFile() {
        val emptyStream = OneShotNonResettableStream(ByteArray(0))
        val tempDest = File(tempFolder.root, "image_import/empty.tmp")

        try {
            emptyStream.use { ins ->
                ImageDownsampler.copyStreamSinglePass(ins, tempDest)
            }
            fail("Expected IOException for empty image stream")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("empty", ignoreCase = true))
        }
        assertTrue("Empty temp file must be deleted on failure", !tempDest.exists())
    }
}
