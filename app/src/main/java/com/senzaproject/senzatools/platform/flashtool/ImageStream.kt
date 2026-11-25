package com.senzaproject.senzatools.platform.flashtool

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Membaca file image sebagai deretan segmen (offset, data) yang siap ditulis ke partisi.
 *
 * - Image biasa (raw): dibaca berurutan, tiap segmen paling besar [segmentSize].
 * - Android sparse image (magic 0xED26FF3A, umum untuk system/vendor/product/userdata): di-expand
 *   per chunk. Chunk DONT_CARE dilewati (tidak ditulis), FILL dibangkitkan, RAW diteruskan.
 *
 * Memori yang dipakai hanya satu segmen, jadi image berukuran GB aman dibaca.
 */
object ImageStream {

    const val SPARSE_MAGIC = 0xED26FF3A.toInt()
    private const val CHUNK_RAW = 0xCAC1
    private const val CHUNK_FILL = 0xCAC2
    private const val CHUNK_DONT_CARE = 0xCAC3
    private const val CHUNK_CRC32 = 0xCAC4

    data class Info(val sparse: Boolean, val expandedBytes: Long)

    class FormatException(message: String) : Exception(message)

    private class SparseHeader(val fileHdrSz: Int, val chunkHdrSz: Int, val blkSz: Int, val totalBlks: Long, val totalChunks: Long)

    private fun le(b: ByteArray): ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    private fun readFully(input: InputStream, buf: ByteArray, len: Int = buf.size) {
        var got = 0
        while (got < len) {
            val n = input.read(buf, got, len - got)
            if (n < 0) throw EOFException("File image terpotong")
            got += n
        }
    }

    private fun skipFully(input: InputStream, count: Long) {
        var left = count
        val tmp = ByteArray(8192)
        while (left > 0) {
            val n = input.read(tmp, 0, minOf(left, tmp.size.toLong()).toInt())
            if (n < 0) throw EOFException("File image terpotong")
            left -= n
        }
    }

    private fun parseHeader(input: InputStream): SparseHeader? {
        val h = ByteArray(28)
        var got = 0
        while (got < 4) {
            val n = input.read(h, got, 4 - got)
            if (n < 0) return null
            got += n
        }
        if (le(h).int != SPARSE_MAGIC) return null
        val rest = ByteArray(24)
        readFully(input, rest)
        val b = le(rest)
        val major = b.short.toInt() and 0xFFFF
        b.short // minor
        if (major != 1) throw FormatException("Sparse image versi mayor $major tidak didukung")
        val fileHdrSz = b.short.toInt() and 0xFFFF
        val chunkHdrSz = b.short.toInt() and 0xFFFF
        val blkSz = b.int
        val totalBlks = b.int.toLong() and 0xFFFFFFFFL
        val totalChunks = b.int.toLong() and 0xFFFFFFFFL
        if (fileHdrSz < 28 || chunkHdrSz < 12 || blkSz <= 0 || blkSz % 4 != 0) {
            throw FormatException("Header sparse image tidak valid")
        }
        if (fileHdrSz > 28) skipFully(input, (fileHdrSz - 28).toLong())
        return SparseHeader(fileHdrSz, chunkHdrSz, blkSz, totalBlks, totalChunks)
    }

    /**
     * Ukuran setelah di-expand. Untuk raw, [rawLength] (panjang file) dipakai apa adanya; untuk sparse
     * dibaca dari header. [open] harus mengembalikan stream baru dari awal file setiap dipanggil.
     */
    fun inspect(open: () -> InputStream?, rawLength: Long): Info {
        val stream = open() ?: throw FormatException("File image tidak bisa dibuka")
        stream.use {
            val h = parseHeader(BufferedInputStream(it, 64))
            return if (h == null) Info(false, rawLength) else Info(true, h.totalBlks * h.blkSz)
        }
    }

    /**
     * Telusuri image dan panggil [onSegment] untuk tiap potongan data nyata. [onSegment] mengembalikan
     * false untuk berhenti (dibatalkan / error). Hasil: jumlah byte data yang diteruskan.
     */
    fun forEachSegment(
        input: InputStream,
        segmentSize: Int,
        onSegment: (offset: Long, data: ByteArray) -> Boolean
    ): Long {
        require(segmentSize > 0 && segmentSize % 4096 == 0) { "segmentSize harus kelipatan 4096" }
        val bin = BufferedInputStream(input, 1 shl 16)
        bin.mark(64)
        val header = parseHeader(bin)
        if (header == null) {
            bin.reset()
            return forEachRaw(bin, segmentSize, onSegment)
        }
        var pos = 0L
        var emitted = 0L
        val ch = ByteArray(12)
        for (i in 0 until header.totalChunks) {
            readFully(bin, ch)
            val b = le(ch)
            val type = b.short.toInt() and 0xFFFF
            b.short // reserved
            val chunkBlocks = b.int.toLong() and 0xFFFFFFFFL
            val totalSz = b.int.toLong() and 0xFFFFFFFFL
            if (header.chunkHdrSz > 12) skipFully(bin, (header.chunkHdrSz - 12).toLong())
            val dataBytes = chunkBlocks * header.blkSz
            when (type) {
                CHUNK_RAW -> {
                    if (totalSz - header.chunkHdrSz != dataBytes) throw FormatException("Chunk RAW tidak konsisten")
                    var left = dataBytes
                    while (left > 0) {
                        val n = minOf(left, segmentSize.toLong()).toInt()
                        val buf = ByteArray(n)
                        readFully(bin, buf)
                        if (!onSegment(pos, buf)) return emitted
                        pos += n; left -= n; emitted += n
                    }
                }
                CHUNK_FILL -> {
                    val pat = ByteArray(4)
                    readFully(bin, pat)
                    var left = dataBytes
                    while (left > 0) {
                        val n = minOf(left, segmentSize.toLong()).toInt()
                        val buf = ByteArray(n)
                        var k = 0
                        while (k < n) { buf[k] = pat[k and 3]; k++ }
                        if (!onSegment(pos, buf)) return emitted
                        pos += n; left -= n; emitted += n
                    }
                }
                CHUNK_DONT_CARE -> pos += dataBytes
                CHUNK_CRC32 -> skipFully(bin, 4)
                else -> throw FormatException("Tipe chunk sparse 0x${type.toString(16)} tidak dikenal")
            }
        }
        return emitted
    }

    private fun forEachRaw(input: InputStream, segmentSize: Int, onSegment: (Long, ByteArray) -> Boolean): Long {
        var pos = 0L
        val buf = ByteArray(segmentSize)
        while (true) {
            var got = 0
            while (got < segmentSize) {
                val n = input.read(buf, got, segmentSize - got)
                if (n < 0) break
                got += n
            }
            if (got == 0) break
            val seg = if (got == segmentSize) buf.copyOf() else buf.copyOf(got)
            if (!onSegment(pos, seg)) return pos
            pos += got
            if (got < segmentSize) break
        }
        return pos
    }
}
