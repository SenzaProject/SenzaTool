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
 * Mode Agresif (bawaan) menyasar juga aplikasi bawaan yang punya ikon peluncur dan aplikasi sistem yang sudah diperbarui
 * (Chrome, YouTube, Google, aplikasi vendor). Layanan inti (android, com.android.*, Play Services, telepon, jam/alarm,
 * keyboard, launcher, dll) tidak pernah disentuh. Selain itu, saat layar mati Doze dalam dipaksa ([dozeOn]) dan aplikasi
 * Whitelist dikecualikan dari Doze supaya notifikasinya tetap sampai.
 *
 * Yang selalu dilindungi: aplikasi ini, SystemUI, layanan telepon, launcher, keyboard, serta aplikasi telepon dan SMS bawaan pilihan.
 * Pemicu layar mati ada di [ToolkitService]. Semua perintah dijalankan lewat root dan dicatat di log.
 */
class HibernationEngine(private val ctx: Context, private val log: OperationLog) {

    data class Res(val ok: Boolean, val message: String)

    companion object {
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        val DELAYS = listOf(0, 30, 120)

        /** Selang sapuan ulang selama layar mati (menit): aplikasi yang dihidupkan lagi oleh sistem dihentikan lagi. */
        const val RESWEEP_MIN = 30

        /** Paket inti yang TIDAK PERNAH disasar, walau mode Agresif: mematikannya merusak sistem. */
        private val CORE_PREFIX = listOf(
            "android", "com.android.", "com.google.android.gms", "com.google.android.gsf",
            "com.google.android.webview", "com.google.android.inputmethod", "com.google.android.permissioncontroller",
            "com.google.android.ext.", "com.google.android.networkstack", "com.google.android.providers.",
            "com.google.android.cellbroadcast", "com.google.android.bluetooth", "com.google.android.connectivity",
            "com.google.android.tethering", "com.google.android.wifi", "com.google.android.modulemetadata",
            "com.google.android.captiveportallogin", "com.google.android.apps.nexuslauncher", "com.google.android.documentsui",
            "com.google.android.setupwizard", "com.google.android.telephony", "com.google.android.euicc",
            "com.google.android.adservices", "com.google.android.healthconnect", "com.google.android.safetycore",
            "com.mediatek", "com.qualcomm", "com.qti", "org.codeaurora", "vendor.", "com.sprd", "com.unisoc"
        )
        private val CORE_WORDS = Regex(
            "clock|alarm|dialer|contact|telecom|telephon|phone|mms|sms|messag|launcher|systemui|settings|inputmethod|" +
                "keyboard|bluetooth|nfc|wifi|vpn|accessib|webview|permission|packageinstaller|setupwizard|emergency|" +
                "fingerprint|biometric|security|carrier|cellbroadcast|wallpaper|notification|battery|thermal|volte",
            RegexOption.IGNORE_CASE
        )

        /** True bila paket ini layanan inti yang tidak boleh disentuh oleh mode Agresif. */
        // Berawalan com.android. tetapi aman dihentikan dan termasuk penyedot baterai besar.
        private val NOT_CORE = setOf("com.android.chrome")

        fun isCore(pkg: String): Boolean = pkg !in NOT_CORE && (pkg == "android" || CORE_PREFIX.any { pkg.startsWith(it) && (it.endsWith(".") || pkg == it || pkg.startsWith("$it.")) } || CORE_WORDS.containsMatchIn(pkg))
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

    /** Agresif: sasar juga aplikasi bawaan berikon dan aplikasi sistem yang diperbarui. Standar: hanya pihak ketiga. */
    var aggressive: Boolean
        get() = prefs.getBoolean("aggr", true)
        set(v) { prefs.edit().putBoolean("aggr", v).apply() }

    /** Paksa Doze dalam begitu layar mati (dan tahan sampai layar menyala). */
    var forceDoze: Boolean
        get() = prefs.getBoolean("doze", true)
        set(v) { prefs.edit().putBoolean("doze", v).apply() }

    /** Paket Whitelist yang sudah kita kecualikan dari Doze, supaya bisa dicabut persis. */
    private var idleWhite: Set<String>
        get() = csv("idlewl")
        set(v) { prefs.edit().putString("idlewl", v.filter { PKG.matches(it) }.joinToString(",")).apply() }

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

    private fun pkgLines(out: String): List<String> = out.lines().map { it.trim() }.filter { PKG.matches(it) }

    /**
     * Sasaran: aplikasi pihak ketiga + aplikasi sistem yang sudah diperbarui (Chrome, YouTube, dst).
     * Mode Agresif menambah aplikasi bawaan yang punya ikon peluncur. Layanan inti dan paket terlindungi tidak ikut.
     * Null bila daftar tidak terbaca.
     */
    private fun targets(): List<String>? {
        val r = root("pm list packages -3 | cut -d: -f2", "hibernation: daftar aplikasi pihak ketiga", 25_000)
        val third = pkgLines(r.output)
        if (!r.ok || third.isEmpty()) return null
        val set = LinkedHashSet(third)
        // Aplikasi sistem yang sudah diperbarui dipasang di /data/app: ini penyedot baterai terbesar (Chrome, YouTube, Google).
        val upd = root("pm list packages -f -s | grep '^package:/data/app' | sed 's/.*=//'", "hibernation: aplikasi sistem yang diperbarui", 25_000)
        pkgLines(upd.output).filterNot { isCore(it) }.forEach { set.add(it) }
        if (aggressive) {
            val sys = pkgLines(root("pm list packages -s | cut -d: -f2", "hibernation: aplikasi sistem", 25_000).output).toSet()
            val q = root(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null || " +
                    "pm query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null",
                "hibernation: aplikasi bawaan berikon", 25_000
            )
            q.output.lines().mapNotNull { l -> l.trim().substringBefore('/', "").takeIf { it.isNotEmpty() && '/' in l } }
                .filter { PKG.matches(it) && it in sys && !isCore(it) }
                .forEach { set.add(it) }
        }
        val skip = protectedPkgs() + whitelist
        return set.filter { it !in skip }
    }

    private fun setOps(pkgs: List<String>, mode: String, label: String) {
        pkgs.chunked(30).forEach { chunk ->
            val restrict = mode == "ignore"
            val cmd = chunk.joinToString("; ") {
                "cmd appops set '$it' RUN_ANY_IN_BACKGROUND $mode; cmd appops set '$it' RUN_IN_BACKGROUND $mode; " +
                    // Alarm tepat membangunkan HP dari tidur; dilarang untuk aplikasi sasaran (aplikasi alarm ada di Whitelist/terlindungi).
                    "cmd appops set '$it' SCHEDULE_EXACT_ALARM $mode >/dev/null 2>&1; " +
                    // Bucket "restricted": job dan alarm aplikasi ditahan sistem.
                    "am set-standby-bucket '$it' ${if (restrict) "restricted" else "active"} >/dev/null 2>&1"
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
        syncIdleWhitelist()
        return Res(true, "${t.size} aplikasi dibatasi, ${white().size} di Whitelist.")
    }

    private fun white(): Set<String> = whitelist

    /** Aplikasi Whitelist dikecualikan dari Doze (notifikasi/alarm tetap sampai); yang keluar dari Whitelist dicabut lagi. */
    private fun syncIdleWhitelist() {
        val w = whitelist
        val old = idleWhite
        val add = w.filter { it !in old }
        val drop = old.filter { it !in w }
        if (add.isNotEmpty()) root(add.joinToString("; ") { "cmd deviceidle whitelist +'$it'" }, "hibernation: kecualikan Whitelist dari Doze", 40_000)
        if (drop.isNotEmpty()) root(drop.joinToString("; ") { "cmd deviceidle whitelist -'$it'" }, "hibernation: cabut pengecualian Doze", 40_000)
        idleWhite = w
    }

    /** Paksa Doze dalam. Dipanggil saat layar mati setelah sapuan. Aman dipanggil berulang. */
    fun dozeOn() {
        if (!forceDoze) return
        root("cmd deviceidle enable all >/dev/null 2>&1; cmd deviceidle force-idle", "hibernation: paksa Doze", 20_000)
    }

    /** Lepas Doze paksa. Dipanggil saat layar menyala. */
    fun dozeOff() {
        root("cmd deviceidle unforce", "hibernation: lepas Doze paksa", 20_000)
    }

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
            val iw = idleWhite.toList()
            if (iw.isNotEmpty()) root(iw.joinToString("; ") { "cmd deviceidle whitelist -'$it'" }, "hibernation: cabut pengecualian Doze", 40_000)
            idleWhite = emptySet()
            dozeOff()
            enabled = false
            Res(true, "Hibernation dimatikan. ${b.size} aplikasi dipulihkan; aplikasi yang tadi dihentikan jalan lagi saat dibuka.")
        }
    }

    /**
     * Hentikan sasaran. Blocking: panggil dari thread IO.
     * [full] true (sapuan pertama setelah layar mati / tombol uji): force-stop SEMUA sasaran, termasuk yang sedang tidak
     * berjalan, karena force-stop juga membatalkan alarm dan job yang akan membangunkannya. false (sapuan ulang berkala):
     * hanya yang kembali berjalan, supaya murah.
     * [block] true: aplikasi baru (terpasang setelah mode aktif) ikut dilarang jalan di latar belakang.
     * Mengembalikan jumlah aplikasi yang benar-benar sedang berjalan lalu dihentikan.
     */
    fun sweep(block: Boolean = enabled, full: Boolean = true): Int = synchronized(lock) {
        val t = targets() ?: return@synchronized 0
        if (block) {
            val fresh = t.filter { it !in blocked }
            if (fresh.isNotEmpty()) {
                setOps(fresh, "ignore", "hibernation: larang latar belakang (app baru)")
                blocked = blocked + fresh
            }
        }
        val ps = root("ps -A -o NAME", "hibernation: proses berjalan", 20_000)
        // Nama proses bisa "paket", "paket:layanan", atau "paket.nama"; cocokkan lewat awalan paket.
        val names = ps.output.lines().map { it.trim().substringBefore(':') }.filter { it.isNotEmpty() }.toSet()
        val running = t.filter { p -> p in names || names.any { it.startsWith("$p.") } }
        val stop = if (full) t else running
        stop.chunked(40).forEach { c ->
            root(c.joinToString("; ") { "am force-stop '$it'" }, "hibernation: hentikan aplikasi", 90_000)
        }
        // Proses cache yang tersisa (layanan sisa, proses kosong).
        root("am kill-all", "hibernation: bersihkan proses cache", 20_000)
        running.size
    }

    /** Untuk tombol uji di UI. */
    suspend fun sweepNow(): Res = withContext(Dispatchers.IO) {
        if (!rootOk()) return@withContext Res(false, "Butuh akses root.")
        val n = sweep(block = enabled, full = true)
        Res(true, if (n == 0) "Tidak ada aplikasi di luar Whitelist yang sedang berjalan." else "$n aplikasi dihentikan.")
    }
}
