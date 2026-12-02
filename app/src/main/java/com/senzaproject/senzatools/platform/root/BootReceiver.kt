package com.senzaproject.senzatools.platform.root

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.senzaproject.senzatools.license.License
import com.senzaproject.senzatools.utils.Sys
import kotlin.concurrent.thread

/**
 * Cadangan persistensi tanpa module: setelah boot, jalankan skrip penerap Senza Tools (bind-mount hasil edit
 * dan resetprop) lewat root. Tidak melakukan apa pun bila pengguna belum pernah menerapkan edit (skrip belum ada).
 * Bekerja dengan root manager apa pun yang sudah mengizinkan aplikasi ini; tidak ada dialog yang dimunculkan.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        // Hibernation / Brightness Fix: nyalakan lagi layanan pemantau layar bila fiturnya aktif.
        try {
            val s = (context.applicationContext as com.senzaproject.senzatools.SenzaApp).services
            if (License.unlocked && (s.hibernation.enabled || s.brightness.enabled)) ToolkitService.refresh(context, s)
        } catch (_: Throwable) {
        }
        val pending = goAsync()
        thread(name = "senza-boot-apply") {
            try {
                // Skrip fitur Pro (kernel, zRAM, rotasi, thermal, color) hanya dijalankan saat lisensi Pro aktif.
                val pro = License.unlocked
                Sys.execute(
                    listOf(
                        "su", "-c",
                        "for b in /data/adb/senza_edit /data/local/senza_edit; do [ -f \"\$b/senza_apply.sh\" ] && sh \"\$b/senza_apply.sh\"; done; " +
                            (if (pro) "[ -f /data/adb/senza_kernel/boot.sh ] && sh /data/adb/senza_kernel/boot.sh; " +
                                "[ -f /data/adb/senza_zram/boot.sh ] && sh /data/adb/senza_zram/boot.sh; " +
                                "[ -f /data/adb/senza_toolkit/rotation.sh ] && sh /data/adb/senza_toolkit/rotation.sh; " +
                                "[ -f /data/adb/senza_thermal/boot.sh ] && sh /data/adb/senza_thermal/boot.sh; " else "") +
                            "[ -f /data/adb/senza_dram/boot.sh ] && sh /data/adb/senza_dram/boot.sh; " +
                            (if (pro) "[ -f /data/adb/senza_color/boot.sh ] && sh /data/adb/senza_color/boot.sh; " else "") +
                            "true"
                    ),
                    40_000
                )
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }
    }
}
