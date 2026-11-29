package com.senzaproject.senzatools.platform.root

import android.content.Context
import com.senzaproject.senzatools.data.OperationLog
import com.senzaproject.senzatools.utils.ShellResult
import com.senzaproject.senzatools.utils.Sys
import java.io.File

/**
 * Pemasang watchdog root yang membuat fitur Toolkit tetap berjalan walau app ditutup atau dipaksa berhenti.
 *
 * Force-stop mematikan seluruh proses dan layanan app, jadi app tidak bisa menjaga dirinya sendiri. Yang dipasang di sini
 * berjalan di luar app sebagai proses root terpisah:
 *  - assets/senza_watchdog.sh: memeriksa tiap ~15 detik; bila penjaga thermal mati ia dihidupkan lagi, dan bila layanan
 *    Hibernation / Brightness Fix mati ia dinyalakan lagi lewat `am start-foreground-service` (komponen eksplisit boleh
 *    membangunkan app yang berstatus force-stop).
 *  - /data/adb/service.d/99-senzatools.sh: dijalankan Magisk / KernelSU / APatch saat boot, jadi fitur kembali jalan setelah
 *    restart walau app belum pernah dibuka lagi (app yang di-force-stop tidak menerima siaran BOOT_COMPLETED).
 * Keduanya hanya terpasang selama ada fitur yang aktif, dan dibersihkan saat semuanya dimatikan.
 */
class ToolkitDaemon(private val ctx: Context, private val log: OperationLog) {

    companion object {
        private const val DIR = "/data/adb/senza_toolkit"
        private const val SCRIPT = "$DIR/watchdog.sh"
        private const val FLAG = "$DIR/app.on"
        private const val HOOK_DIR = "/data/adb/service.d"
        private const val HOOK = "$HOOK_DIR/99-senzatools.sh"
        private const val THERMAL_DIR = "/data/adb/senza_thermal"
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    }

    private fun flag(file: String, key: String): Boolean =
        ctx.getSharedPreferences(file, Context.MODE_PRIVATE).getBoolean(key, false)

    private fun root(cmd: String, label: String, timeoutMs: Long = 30_000): ShellResult {
        val r = Sys.execute(listOf("su", "-c", cmd), timeoutMs)
        log.add("ROOT", "$label: ${cmd.take(160)}", if (r.ok) "ok" else "exit=${r.exitCode}")
        return r
    }

    private fun asset(name: String): String = ctx.assets.open(name).bufferedReader().use { it.readText() }

    /**
     * Samakan watchdog dengan fitur yang sedang aktif. Blocking (memanggil su): jalankan dari thread latar.
     * Fitur yang dihitung: Hibernation, Brightness Fix (layanan app), dan penjaga thermal.
     */
    @Synchronized
    fun sync() {
        val appOn = flag("senza_hibernation", "on") || flag("senza_brightness", "on")
        val thermalOn = flag("senza_thermal", "active")
        if (!PKG.matches(ctx.packageName)) return
        if (!appOn && !thermalOn) {
            // Tidak ada yang perlu dijaga: bersihkan bila root tersedia.
            root(
                "rm -f '$FLAG'; if [ -f '$SCRIPT' ]; then sh '$SCRIPT' stop; fi; " +
                    "rm -f '$HOOK' '$SCRIPT' '$DIR/watchdog.pid'",
                "watchdog: bersihkan (tidak ada fitur aktif)"
            )
            return
        }
        val s1 = File(ctx.cacheDir, "senza_watchdog.sh.tmp")
        val s2 = File(ctx.cacheDir, "senza_service_hook.sh.tmp")
        try {
            s1.writeText(asset("senza_watchdog.sh").replace("#PKG#", ctx.packageName))
            s2.writeText(asset("senza_service_hook.sh"))
            val flagCmd = if (appOn) "touch '$FLAG'" else "rm -f '$FLAG'"
            root(
                "mkdir -p '$DIR' '$HOOK_DIR' && " +
                    "cat '${s1.absolutePath}' > '$SCRIPT' && chmod 700 '$SCRIPT' && " +
                    "cat '${s2.absolutePath}' > '$HOOK' && chmod 755 '$HOOK' && " +
                    "$flagCmd; " +
                    // Beri app pengecualian hemat daya supaya tidak dibekukan saat layar mati.
                    "cmd deviceidle whitelist +${ctx.packageName} >/dev/null 2>&1; " +
                    "sh '$SCRIPT' start",
                "watchdog: pasang dan jalankan", 45_000
            )
        } catch (t: Throwable) {
            log.add("NORMAL", "watchdog: gagal memasang", t.message ?: "error")
        } finally {
            s1.delete(); s2.delete()
        }
    }
}
