package com.senzaproject.senzatools.platform.flashtool

import android.content.Context
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.net.Uri
import java.security.MessageDigest

/**
 * Tulis satu file image ke satu partisi (lewat XFlash), per segmen, lalu — kalau diminta —
 * baca ulang semua area yang barusan ditulis dan bandingkan SHA-256-nya dengan data yang dikirim.
 *
 * INI MENULIS KE PENYIMPANAN PERMANEN. Validasi ukuran dan konfirmasi pengguna harus sudah
 * dilakukan oleh pemanggil. Bagian DONT_CARE pada sparse image tidak ditulis (isi lama tetap),
 * dan karena itu juga tidak ikut diverifikasi.
 */
object ImageWriter {

    const val SEGMENT = 8 * 1024 * 1024

    data class Outcome(
        val ok: Boolean,
        val bytesWritten: Long,
        val sha256: String?,
        val verified: Boolean,
        val errorStage: String?,
        val message: String
    )

    /** Ukuran image setelah di-expand + apakah sparse. Null kalau file tidak terbaca. */
    fun inspect(ctx: Context, uri: Uri): ImageStream.Info? = try {
        val len = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (len < 0) null else ImageStream.inspect({ ctx.contentResolver.openInputStream(uri) }, len)
    } catch (_: Throwable) { null }

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    fun write(
        ctx: Context,
        conn: UsbDeviceConnection,
        intf: UsbInterface,
        entry: GptParser.Entry,
        uri: Uri,
        verify: Boolean,
        shouldCancel: () -> Boolean,
        onProgress: (phase: String, done: Long, total: Long) -> Unit
    ): Outcome {
        val info = inspect(ctx, uri)
            ?: return Outcome(false, 0, null, false, "write_file_size", "Gagal membaca file image.")
        if (info.expandedBytes > entry.sizeBytes) {
            return Outcome(false, 0, null, false, "write_too_big", "File lebih besar dari partisi \"${entry.name}\".")
        }
        val base = entry.firstLba * 512L
        val written = MessageDigest.getInstance("SHA-256")
        val ranges = ArrayList<LongArray>() // [offset, length]
        var error: XFlashProtocol.XResult.Error? = null
        var cancelled = false
        var total = 0L

        val stream = try { ctx.contentResolver.openInputStream(uri) } catch (_: Throwable) { null }
            ?: return Outcome(false, 0, null, false, "write_read_image", "Gagal membuka file image untuk \"${entry.name}\".")
        try {
            stream.use { input ->
                ImageStream.forEachSegment(input, SEGMENT) { off, data ->
                    if (shouldCancel()) { cancelled = true; return@forEachSegment false }
                    val r = XFlashProtocol.writeData(conn, intf, XFlashProtocol.STORAGE_EMMC, XFlashProtocol.PARTTYPE_USER, base + off, data)
                    if (r is XFlashProtocol.XResult.Error) { error = r; return@forEachSegment false }
                    written.update(data)
                    ranges.add(longArrayOf(off, data.size.toLong()))
                    total += data.size
                    onProgress("Menulis", total, info.expandedBytes)
                    true
                }
            }
        } catch (t: ImageStream.FormatException) {
            return Outcome(false, total, null, false, "write_image_format", t.message ?: "Format image tidak valid")
        } catch (t: Throwable) {
            return Outcome(false, total, null, false, "write_read_image", "Gagal membaca image: ${t.message ?: t}")
        }
        error?.let {
            return Outcome(false, total, null, false, it.stage, "${it.message} (baru $total byte terkirim — partisi \"${entry.name}\" mungkin setengah tertulis).")
        }
        if (cancelled) {
            return Outcome(false, total, null, false, "write_cancelled", "Dibatalkan (baru $total byte terkirim — partisi \"${entry.name}\" setengah tertulis, flash ulang sebelum reboot).")
        }

        val expected = hex(written.digest())
        if (!verify) {
            return Outcome(true, total, expected, false, null, "Selesai menulis $total byte ke \"${entry.name}\" (tanpa verifikasi).")
        }

        // Verifikasi: baca ulang semua rentang yang ditulis, hitung SHA-256 dengan urutan yang sama.
        val actual = MessageDigest.getInstance("SHA-256")
        var read = 0L
        for (r in ranges) {
            if (shouldCancel()) {
                return Outcome(false, total, expected, false, "verify_cancelled", "Verifikasi dibatalkan; data \"${entry.name}\" sudah ditulis tapi belum terverifikasi.")
            }
            val res = XFlashProtocol.readDataStream(
                conn, intf, XFlashProtocol.STORAGE_EMMC, XFlashProtocol.PARTTYPE_USER, base + r[0], r[1], shouldCancel
            ) { chunk, len ->
                actual.update(chunk, 0, len)
                read += len
                onProgress("Verifikasi", read, total)
            }
            if (res is XFlashProtocol.XResult.Error) {
                return Outcome(false, total, expected, false, "verify_${res.stage}", "Gagal baca ulang untuk verifikasi \"${entry.name}\": ${res.message}")
            }
        }
        val got = hex(actual.digest())
        return if (got == expected) {
            Outcome(true, total, expected, true, null, "\"${entry.name}\": $total byte ditulis, SHA-256 cocok (${expected.take(12)}…).")
        } else {
            Outcome(false, total, expected, false, "verify_mismatch",
                "SHA-256 \"${entry.name}\" TIDAK COCOK setelah ditulis (kirim ${expected.take(12)}…, terbaca ${got.take(12)}…). Jangan reboot; flash ulang partisi ini.")
        }
    }
}
