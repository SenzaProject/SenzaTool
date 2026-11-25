package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.platform.flashtool.ImageStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ImageStreamTest {

    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    /** Sparse: [RAW 1 blok 'A'] [DONT_CARE 1 blok] [FILL 1 blok pola 01 02 03 04] — blok 4096. */
    private fun sparse(): ByteArray {
        val blk = 4096
        val out = ByteArrayOutputStream()
        val h = le(28)
        h.putInt(ImageStream.SPARSE_MAGIC).putShort(1).putShort(0).putShort(28).putShort(12)
            .putInt(blk).putInt(3).putInt(3).putInt(0)
        out.write(h.array())
        fun chunk(type: Int, blocks: Int, totalSz: Int) {
            val c = le(12); c.putShort(type.toShort()).putShort(0).putInt(blocks).putInt(totalSz); out.write(c.array())
        }
        chunk(0xCAC1, 1, 12 + blk); out.write(ByteArray(blk) { 'A'.code.toByte() })
        chunk(0xCAC3, 1, 12)
        chunk(0xCAC2, 1, 12 + 4); out.write(byteArrayOf(1, 2, 3, 4))
        return out.toByteArray()
    }

    @Test
    fun rawImageIsSplitIntoSegments() {
        val data = ByteArray(4096 * 2 + 100) { (it % 251).toByte() }
        val got = ByteArrayOutputStream()
        val offsets = ArrayList<Long>()
        val n = ImageStream.forEachSegment(ByteArrayInputStream(data), 4096) { off, d -> offsets.add(off); got.write(d); true }
        assertEquals(data.size.toLong(), n)
        assertEquals(listOf(0L, 4096L, 8192L), offsets)
        assertArrayEquals(data, got.toByteArray())
    }

    @Test
    fun sparseExpandsAndSkipsDontCare() {
        val segs = ArrayList<Pair<Long, ByteArray>>()
        val n = ImageStream.forEachSegment(ByteArrayInputStream(sparse()), 4096) { off, d -> segs.add(off to d); true }
        assertEquals(2 * 4096L, n)
        assertEquals(0L, segs[0].first)
        assertTrue(segs[0].second.all { it == 'A'.code.toByte() })
        assertEquals(2 * 4096L, segs[1].first) // blok DONT_CARE (offset 4096) dilewati
        assertEquals(1.toByte(), segs[1].second[0])
        assertEquals(4.toByte(), segs[1].second[3])
        assertEquals(1.toByte(), segs[1].second[4])
    }

    @Test
    fun inspectReportsExpandedSize() {
        val info = ImageStream.inspect({ ByteArrayInputStream(sparse()) }, 999)
        assertTrue(info.sparse)
        assertEquals(3 * 4096L, info.expandedBytes)
        val raw = ImageStream.inspect({ ByteArrayInputStream(ByteArray(10)) }, 10)
        assertFalse(raw.sparse)
        assertEquals(10L, raw.expandedBytes)
    }

    @Test
    fun stopsWhenCallbackReturnsFalse() {
        val data = ByteArray(4096 * 3)
        var calls = 0
        ImageStream.forEachSegment(ByteArrayInputStream(data), 4096) { _, _ -> calls++; false }
        assertEquals(1, calls)
    }
}
