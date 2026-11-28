package com.senzaproject.senzatools.platform.root

import android.content.Context
import com.senzaproject.senzatools.data.OperationLog
import com.senzaproject.senzatools.utils.ShellResult
import com.senzaproject.senzatools.utils.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hibernation: saat layar mati, semua aplikasi pihak ketiga yang berjalan di latar belakang dihentikan (force-stop),
 * kecuali yang ada di Whitelist. Selama mode aktif, aplikasi di luar Whitelist juga dilarang jalan di latar belakang
 * (appops RUN_ANY_IN_BACKGROUND dan RUN_IN_BACKGROUND = ignore). Aplikasi yang berstatus "stopped" tidak menerima push,
 * jadi notifikasinya tidak muncul sampai aplikasi dibuka lagi. Aplikasi sistem tidak disentuh.
 *
 * Yang selalu dilindungi: aplikasi ini, SystemUI, layanan telepon, launcher, keyboard, serta aplikasi telepon dan SMS bawaan pilihan.
 * Pemicu layar mati ada di [ToolkitService]. Semua perintah dijalankan lewat root dan dicatat di log.
 */
class HibernationEngine(private val ctx: Context, private val log: OperationLog) {

    data class Res(val ok: Boolean, val message: String)

    companion object {
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        val DELAYS = listOf(0, 30, 120)
    }

    private val prefs = ctx.getSharedPreferences("senza_hibernation", Context.MODE_PRIVATE)
    private val lock = Any()

    var enabled: Boolean
        get() = prefs.getBoolean("on", false)
        private set(v) { prefs.edit().putBoolean("on", v).apply() }

    /** Jeda (detik) setelah layar mati sebelum aplikasi dihentikan. */
    var delaySec: Int
        get() = prefs.getInt("delay", 30)
        set(v) { prefs.edit().putInt("delay", v.coerceIn(0, 600)).apply() }

    var whitelist: Set<String>
        get() = csv("white")
        set(v) { prefs.edit().putString("white", v.filter { PKG.matches(it) }.joinToString(",")).apply() }

    /** Paket yang appops-nya sudah kita ubah, supaya bisa dipulihkan persis. */
    private var blocked: Set<String>
        get() = csv("blocked")
        set(v) { prefs.edit().putString("blocked", v.filter { PKG.matches(it) }.joinToString(",")).apply() }

    private fun csv(k: String): Set<String> =
        (prefs.getString(k, "") ?: "").split(',').map { it.trim() }.filter { PKG.matches(it) }.toSet()

    private fun root(cmd: String, label: String, timeoutMs: Long = 60_000): ShellResult {
        val r = Sys.execute(listOf("su", "-c", cmd), timeoutMs)
        log.add("ROOT", "$label: ${cmd.take(160)}", if (r.ok) "ok" else "exit=${r.exitCode}")
        return r
    }

    private fun rootOk(): Boolean {
        val r = Sys.execute(listOf("su", "-c", "id"), 30_000)
        return r.ok && r.output.contains("uid=0")
    }

    /** Paket yang tidak boleh disentuh: launcher, keyboard, aplikasi ini, SystemUI, telepon, dan aplikasi telepon/SMS bawaan pilihan. */
    private fun protectedPkgs(): Set<String> {
        val r = root(
            "echo H=\$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 | cut -d/ -f1); " +
                "echo I=\$(settings get secure default_input_method 2>/dev/null | cut -d/ -f1); " +
                "echo D=\$(cmd role get-role-holders --user 0 android.app.role.DIALER 2>/dev/null | head -n 1); " +
                "echo S=\$(cmd role get-role-holders --user 0 android.app.role.SMS 2>/dev/null | head -n 1)",
            "hibernation: baca paket yang dilindungi", 20_000
        )
        val found = r.output.lines().mapNotNull { l -> l.substringAfter('=', "").trim().takeIf { PKG.matches(it) } }
        return (found + ctx.packageName + listOf("com.android.systemui", "com.android.phone")).toSet()
    }

    /** Aplikasi pihak ketiga yang menjadi sasaran (bukan terlindungi, bukan Whitelist). Null bila daftar tidak terbaca. */
    private fun targets(): List<String>? {
        val r = root("pm list packages -3 | cut -d: -f2", "hibernation: daftar aplikasi pihak ketiga", 25_000)
        val all = r.output.lines().map { it.trim() }.filter { PKG.matches(it) }
        if (!r.ok || all.isEmpty()) return null
        val skip = protectedPkgs() + whitelist
        return all.filter { it !in skip }
    }

    private fun setOps(pkgs: List<String>, mode: String, label: String) {
        pkgs.chunked(30).forEach { chunk ->
            val cmd = chunk.joinToString("; ") {
                "cmd appops set '$it' RUN_ANY_IN_BACKGROUND $mode; cmd appops set '$it' RUN_IN_BACKGROUND $mode"
            }
            root(cmd, label, 90_000)
        }
    }

    private fun syncBlocking(): Res {
        val t = targets() ?: return Res(false, "Daftar aplikasi tidak terbaca. Pastikan akses root aktif.")
        val tset = t.toSet()
        val old = blocked
        val toBlock = t.filter { it !in old }
        val toRestore = old.filter { it !in tset }
        if (toBlock.isNotEmpty()) setOps(toBlock, "ignore", "hibernation: larang latar belakang")
        if (toRestore.isNotEmpty()) setOps(toRestore, "default", "hibernation: pulihkan (masuk Whitelist)")
        blocked = (old - toRestore.toSet()) + toBlock
        return Res(true, "${t.size} aplikasi dibatasi, ${white().size} di Whitelist.")
    }

    private fun white(): Set<String> = whitelist

    /** Aktifkan: batasi semua aplikasi pihak ketiga di luar Whitelist. Bisa memakan waktu puluhan detik. */
    suspend fun enable(): Res = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!rootOk()) return@synchronized Res(false, "Butuh akses root. Izinkan di root manager dulu.")
            val r = syncBlocking()
            if (r.ok) enabled = true
            r
        }
    }

    /** Terapkan ulang setelah Whitelist berubah saat mode aktif. */
    suspend fun sync(): Res = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!enabled) return@synchronized Res(false, "Hibernation belum aktif.")
            if (!rootOk()) return@synchronized Res(false, "Butuh akses root.")
            syncBlocking()
        }
    }

    suspend fun disable(): Res = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!rootOk()) return@synchronized Res(false, "Butuh akses root untuk memulihkan aplikasi.")
            val b = blocked.toList()
            if (b.isNotEmpty()) setOps(b, "default", "hibernation: pulihkan semua")
            blocked = emptySet()
            enabled = false
            Res(true, "Hibernation dimatikan. ${b.size} aplikasi dipulihkan; aplikasi yang tadi dihentikan jalan lagi saat dibuka.")
        }
    }

    /**
     * Hentikan semua sasaran yang sedang berjalan. Blocking: panggil dari thread IO.
     * [block] true: aplikasi baru (terpasang setelah mode aktif) ikut dilarang jalan di latar belakang.
     */
    fun sweep(block: Boolean = enabled): Int = synchronized(lock) {
        val t = targets() ?: return@synchronized 0
        if (block) {
            val fresh = t.filter { it !in blocked }
            if (fresh.isNotEmpty()) {
                setOps(fresh, "ignore", "hibernation: larang latar belakang (app baru)")
                blocked = blocked + fresh
            }
        }
        val ps = root("ps -A -o NAME", "hibernation: proses berjalan", 20_000)
        val running = ps.output.lines().map { it.trim().substringBefore(':') }.toSet()
        val kill = t.filter { it in running }
        kill.chunked(40).forEach { c ->
            root(c.joinToString("; ") { "am force-stop '$it'" }, "hibernation: hentikan aplikasi", 90_000)
        }
        kill.size
    }

    /** Untuk tombol uji di UI. */
    suspend fun sweepNow(): Res = withContext(Dispatchers.IO) {
        if (!rootOk()) return@withContext Res(false, "Butuh akses root.")
        val n = sweep(block = enabled)
        Res(true, if (n == 0) "Tidak ada aplikasi di luar Whitelist yang sedang berjalan." else "$n aplikasi dihentikan.")
    }
}
