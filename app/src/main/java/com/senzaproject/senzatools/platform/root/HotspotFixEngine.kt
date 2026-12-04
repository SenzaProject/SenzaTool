package com.senzaproject.senzatools.platform.root

import com.senzaproject.senzatools.analyzer.system.AvcDenial

/**
 * Aturan policy SELinux yang dibuat dari denial hotspot. Murni (tanpa Android) supaya bisa diuji di JVM.
 * Semua bidang divalidasi ketat sebelum masuk ke skrip root: teks dari log TIDAK pernah dipakai mentah.
 */
object HotspotRules {
    const val MAX = 80

    private val TYPE = Regex("^[A-Za-z0-9_]+$")
    private val CLASS = Regex("^[a-z0-9_]+$")
    private val PERMS = Regex("^[a-z0-9_]+( [a-z0-9_]+)*$")
    private val LINE = Regex("^allow [A-Za-z0-9_]+ [A-Za-z0-9_]+ [a-z0-9_]+ \\{ [a-z0-9_]+( [a-z0-9_]+)* \\}$")
    private val RELATED = Regex(
        "hostapd|wificond|wpa|wifi|wlan|softap|netd|tether|dnsmasq|network_stack|ipacm|netmgr|dhcp|connsys|wmt",
        RegexOption.IGNORE_CASE
    )
    private val BLOCKED_SOURCE = setOf("su", "magisk", "shell", "adbd")

    /** Denial yang berkaitan dengan hotspot: domain/target/proses menyangkut wifi, hostapd, netd, tethering, dst. */
    fun related(d: AvcDenial): Boolean {
        val s = d.sType
        if (s in BLOCKED_SOURCE || s.startsWith("untrusted_app") || s == "isolated_app" || s == "ephemeral_app") return false
        if (d.tType == "su" || d.tType == "magisk") return false
        return RELATED.containsMatchIn(s) || RELATED.containsMatchIn(d.tType) || (d.comm?.let { RELATED.containsMatchIn(it) } == true)
    }

    fun rule(d: AvcDenial): String? {
        if (!TYPE.matches(d.sType) || !TYPE.matches(d.tType) || !CLASS.matches(d.tclass) || !PERMS.matches(d.perms)) return null
        return "allow ${d.sType} ${d.tType} ${d.tclass} { ${d.perms} }"
    }

    fun select(list: List<AvcDenial>, max: Int = MAX): List<String> =
        list.filter { related(it) }.mapNotNull { rule(it) }.distinct().take(max)

    fun valid(line: String): Boolean = LINE.matches(line)

    /** Gabung aturan lama (yang masih valid) dengan yang baru, tanpa duplikat, urut abjad. */
    fun merge(old: List<String>, fresh: List<String>): List<String> =
        (old.filter { valid(it) } + fresh.filter { valid(it) }).distinct().sorted().take(MAX * 2)
}

/**
 * Fix Hotspot: hotspot mati di SELinux Enforcing karena policy ROM memblokir hostapd/netd/wificond (dll).
 * Alur: SELinux sementara Permissive agar semua denial hotspot tercatat -> pengguna menyalakan hotspot ->
 * denial yang berkaitan dibaca -> dibuat aturan allow -> aturan disuntik langsung ke policy yang sedang berjalan
 * lewat magiskpolicy (Magisk / KernelSU / APatch) dan disimpan untuk dipasang ulang tiap boot -> SELinux kembali Enforcing.
 */
class HotspotFixEngine(private val sh: SystemShell, sleep: (Long) -> Unit = { Thread.sleep(it) }) {

    data class Res(val ok: Boolean, val message: String)
    data class Start(val ok: Boolean, val message: String, val wasEnforcing: Boolean)

    companion object {
        const val DIR = "/data/adb/senza_hotspot"
        const val RULES = "$DIR/rules.txt"
        const val BOOT = "$DIR/boot.sh"
        const val SERVICE = "/data/adb/service.d/senza_hotspot.sh"
        const val MARK = "$DIR/.restore"
        const val WINDOW_S = 30

        /** Skrip yang memasang ulang semua aturan tersimpan. Dipakai app langsung dan tiap boot. */
        fun bootScript(): String = listOf(
            "#!/system/bin/sh",
            "# Senza Tools: Fix Hotspot. Pasang ulang aturan policy SELinux (live). Aman dijalankan berulang.",
            "D=$DIR",
            "[ -f \"\$D/rules.txt\" ] || exit 0",
            "MP=\"\"",
            "for c in magiskpolicy /data/adb/magisk/magiskpolicy /data/adb/ksu/bin/magiskpolicy /data/adb/ap/bin/magiskpolicy supolicy; do",
            "  if command -v \"\$c\" >/dev/null 2>&1; then MP=\"\$c\"; break; fi",
            "done",
            "[ -n \"\$MP\" ] || exit 1",
            "set --",
            "while IFS= read -r r; do",
            "  case \"\$r\" in allow\\ *) set -- \"\$@\" \"\$r\" ;; esac",
            "done < \"\$D/rules.txt\"",
            "[ \"\$#\" -gt 0 ] || exit 0",
            "\"\$MP\" --live \"\$@\""
        ).joinToString("\n")
    }

    private val selinux = SelinuxEngine(sh, sleep)

    private fun policyTool(): String? {
        val cmd = "for c in magiskpolicy /data/adb/magisk/magiskpolicy /data/adb/ksu/bin/magiskpolicy /data/adb/ap/bin/magiskpolicy supolicy; do " +
            "p=\$(command -v \"\$c\" 2>/dev/null); if [ -n \"\$p\" ]; then echo \"\$p\"; break; fi; done"
        val r = sh.root(cmd, "cari magiskpolicy", 8_000, 5)
        return r.lines.firstOrNull { it.isNotBlank() }?.trim()
    }

    /** Aturan yang sudah tersimpan dari Fix Hotspot sebelumnya. */
    fun savedRules(): List<String> {
        if (!sh.rootVerified) return emptyList()
        val r = sh.root("cat $RULES 2>/dev/null", "baca aturan hotspot", 8_000, 500)
        return r.lines.map { it.trim() }.filter { HotspotRules.valid(it) }
    }

    /** Langkah 1: SELinux sementara Permissive. Setelah ini pengguna menyalakan hotspot selama [WINDOW_S] detik. */
    fun start(): Start {
        if (!sh.rootVerified) return Start(false, "Butuh akses root yang sudah diverifikasi.", false)
        if (policyTool() == null) return Start(false, "magiskpolicy tidak ditemukan. Fix Hotspot butuh Magisk, KernelSU, atau APatch.", false)
        val wasEnforcing = selinux.status().mode == "Enforcing"
        if (wasEnforcing) {
            // Pengaman: bila aplikasi dimatikan sistem di tengah jalan, root mengembalikan Enforcing sendiri.
            sh.root(
                "mkdir -p $DIR; : > $MARK; nohup sh -c 'sleep 180; [ -f $MARK ] && { setenforce 1; rm -f $MARK; }' >/dev/null 2>&1 &",
                "pengaman Enforcing", 8_000, 5
            )
            val r = selinux.setPermissive(true)
            if (!r.ok) {
                restore(true)
                return Start(false, r.message, true)
            }
        }
        return Start(true, "", wasEnforcing)
    }

    /** Langkah 2: baca denial hotspot, pasang aturan, lalu kembalikan SELinux seperti semula. */
    fun finish(wasEnforcing: Boolean): Res {
        val res = try {
            work()
        } catch (e: Throwable) {
            Res(false, "Gagal: ${e.message ?: e.javaClass.simpleName}")
        }
        val back = restore(wasEnforcing)
        return if (back.ok) res else Res(false, res.message + " " + back.message)
    }

    private fun work(): Res {
        val scan = selinux.scanDenials()
        if (scan.denials.isEmpty() && !scan.complete) return Res(false, "Log denial tidak terbaca lengkap. Coba lagi.")
        val fresh = HotspotRules.select(scan.denials)
        if (fresh.isEmpty()) return Res(false, "Tidak ada denial hotspot yang terbaca. Nyalakan hotspot saat hitung mundur, lalu coba lagi.")
        val all = HotspotRules.merge(savedRules(), fresh)
        val inst = install(all)
        if (!inst.ok) return inst
        return Res(true, "${fresh.size} aturan dipasang (total ${all.size}). Matikan lalu nyalakan hotspot untuk menguji.")
    }

    private fun install(rules: List<String>): Res {
        val cmd = buildString {
            append("mkdir -p $DIR /data/adb/service.d\n")
            append("cat > $RULES <<'SENZA_RULES'\n").append(rules.joinToString("\n")).append("\nSENZA_RULES\n")
            append("cat > $BOOT <<'SENZA_BOOT'\n").append(bootScript()).append("\nSENZA_BOOT\n")
            append("chmod 755 $BOOT && cp $BOOT $SERVICE && chmod 755 $SERVICE && sh $BOOT")
        }
        val r = sh.root(cmd, "pasang aturan hotspot", 30_000, 20)
        if (r.ok) return Res(true, "")
        val why = r.stderr.ifBlank { r.lines.lastOrNull().orEmpty() }.trim().take(120)
        return Res(false, "Gagal memasang aturan ke policy. $why".trim())
    }

    /** Kembalikan mode SELinux seperti sebelum [start]. Aman dipanggil berulang. */
    fun restore(wasEnforcing: Boolean): Res {
        if (!sh.rootVerified) return Res(true, "")
        sh.root("rm -f $MARK", "hapus pengaman", 5_000, 5)
        if (!wasEnforcing) return Res(true, "")
        val r = selinux.setPermissive(false)
        return if (r.ok) Res(true, "") else Res(false, "SELinux belum kembali ke Enforcing: ${r.message}")
    }

    /** Hapus aturan dan skrip boot. Aturan yang sudah aktif di memori hilang saat restart. */
    fun remove(): Res {
        if (!sh.rootVerified) return Res(false, "Butuh akses root yang sudah diverifikasi.")
        val r = sh.root("rm -rf $DIR $SERVICE", "hapus Fix Hotspot", 10_000, 5)
        return if (r.ok) Res(true, "Fix Hotspot dihapus. Berlaku penuh setelah restart.") else Res(false, "Gagal menghapus.")
    }
}
