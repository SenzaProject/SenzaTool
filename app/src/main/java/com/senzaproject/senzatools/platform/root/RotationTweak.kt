package com.senzaproject.senzatools.platform.root

import android.content.Context
import android.provider.Settings
import com.senzaproject.senzatools.platform.AccessManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Disable Tap Rotation: mematikan tombol kecil "ketuk untuk memutar layar" (rotation suggestion) yang muncul
 * di bilah navigasi saat putar-otomatis mati dan HP dimiringkan. Kunci yang dipakai: Settings.Secure show_rotation_suggestions.
 * Menulis Settings.Secure butuh root. Hasil dibaca ulang dan dibandingkan, tidak diasumsikan berhasil.
 */
class RotationTweak(private val ctx: Context, private val access: AccessManager) {

    data class Res(val ok: Boolean, val message: String)

    companion object {
        private const val KEY = "show_rotation_suggestions"
        private const val DIR = "/data/adb/senza_toolkit"
        private const val BOOT = "$DIR/rotation.sh"
    }

    private val prefs = ctx.getSharedPreferences("senza_tweaks", Context.MODE_PRIVATE)

    /** Pasang ulang otomatis tiap boot (lewat BootReceiver), karena sebagian ROM mengembalikan nilainya. */
    var bootOn: Boolean
        get() = prefs.getBoolean("rotation_boot", false)
        private set(v) { prefs.edit().putBoolean("rotation_boot", v).apply() }

    /** True bila tombol rotasi sudah dimatikan (nilai 0). Nilai kosong berarti bawaan sistem (aktif). */
    fun isDisabled(): Boolean = try {
        Settings.Secure.getInt(ctx.contentResolver, KEY, 1) == 0
    } catch (_: Throwable) {
        false
    }

    suspend fun setDisabled(disabled: Boolean, boot: Boolean): Res = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext Res(false, "Butuh akses root yang sudah diverifikasi.")
        val v = if (disabled) 0 else 1
        val r = access.runRootEdit("settings put secure $KEY $v", if (disabled) "matikan tombol rotasi" else "aktifkan tombol rotasi")
        if (!r.ok) return@withContext Res(false, "Gagal: ${r.output.trim().take(120)}")
        if (disabled && boot) {
            access.runRootEdit(
                "mkdir -p $DIR && cat > $BOOT <<'SENZA_ROT_EOF'\n#!/system/bin/sh\nsettings put secure $KEY 0\nSENZA_ROT_EOF\nchmod 700 $BOOT",
                "simpan skrip boot rotasi"
            )
            bootOn = true
        } else {
            access.runRootEdit("rm -f $BOOT", "hapus skrip boot rotasi")
            bootOn = false
        }
        if (isDisabled() == disabled) {
            Res(true, if (disabled) "Tombol rotasi dimatikan." + (if (boot) " Dipasang ulang tiap boot." else " Bisa kembali setelah restart di sebagian ROM.")
            else "Tombol rotasi dikembalikan ke bawaan.")
        } else Res(false, "Perintah selesai tapi nilainya belum berubah. ROM ini mungkin memakai pengaturan lain untuk tombol rotasi.")
    }
}
