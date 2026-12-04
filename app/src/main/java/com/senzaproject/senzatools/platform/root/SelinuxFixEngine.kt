package com.senzaproject.senzatools.platform.root

import com.senzaproject.senzatools.analyzer.system.AvcDenial

/**
 * Satu perbaikan SELinux: [related] memilih denial yang relevan, [restart] (opsional) menjalankan ulang layanan
 * setelah aturan dipasang (mis. HAL NFC yang gagal start saat boot).
 */
class FixSpec(val id: String, val dir: String, val related: Regex, val restart: String? = null) {
    val rules get() = "$dir/rules.txt"
    val boot get() = "$dir/boot.sh"
    val mark get() = "$dir/.restore"
    val service get() = "/data/adb/service.d/senza_$id.sh"
}

object FixSpecs {
    val HOTSPOT = FixSpec(
        "hotspot", "/data/adb/senza_hotspot",
        Regex("hostapd|wificond|wpa|wifi|wlan|softap|netd|tether|dnsmasq|network_stack|ipacm|netmgr|dhcp|connsys|wmt", RegexOption.IGNORE_CASE)
    )
    val NFC = FixSpec(
        "nfc", "/data/adb/senza_nfc",
        Regex("nfc|nxp|st21|st54|pn5|sn1|secure_element|(^|_)ese(_|$)", RegexOption.IGNORE_CASE),
        // Restart semua layanan init yang namanya memuat nfc (nama HAL beda-beda tiap ROM).
        "for s in \$(getprop | sed -n 's/^\\[init\\.svc\\.\\(.*nfc.*\\)\\]: \\[.*/\\1/p'); do setprop ctl.restart \"\$s\"; done"
    )
}

/**
 * Aturan policy SELinux yang dibuat dari denial. Murni (tanpa Android) supaya bisa diuji di JVM.
 * Semua bidang divalidasi ketat sebelum masuk ke skrip root: teks dari log TIDAK pernah dipakai mentah.
 */
object FixRules {
    const val MAX = 80

    private val TYPE = Regex("^[A-Za-z0-9_]+$")
    private val CLASS = Regex("^[a-z0-9_]+$")
    private val PERMS = Regex("^[a-z0-9_]+( [a-z0-9_]+)*$")
    private val LINE = Regex("^allow [A-Za-z0-9_]+ [A-Za-z0-9_]+ [a-z0-9_]+ \\{ [a-z0-9_]+( [a-z0-9_]+)* \\}$")
    private val PERM_LINE = Regex("^permissive [A-Za-z0-9_]+$")
    private val BLOCKED_SOURCE = setOf("su", "magisk", "shell", "adbd")
    private val NEVER_PERMISSIVE = setOf(
        "init", "vendor_init", "kernel", "system_server", "zygote", "netd", "servicemanager", "hwservicemanager",
        "vold", "keystore", "su", "magisk"
    )

    private fun blocked(d: AvcDenial): Boolean {
        val s = d.sType
        return s in BLOCKED_SOURCE || s.startsWith("untrusted_app") || s == "isolated_app" || s == "ephemeral_app" ||
            d.tType == "su" || d.tType == "magisk"
    }

    fun related(spec: FixSpec, d: AvcDenial): Boolean {
        val s = d.sType
        if (blocked(d)) return false
        val re = spec.related
        return re.containsMatchIn(s) || re.containsMatchIn(d.tType) || (d.comm?.let { re.containsMatchIn(it) } == true)
    }

    fun rule(d: AvcDenial): String? {
        if (!TYPE.matches(d.sType) || !TYPE.matches(d.tType) || !CLASS.matches(d.tclass) || !PERMS.matches(d.perms)) return null
        return "allow ${d.sType} ${d.tType} ${d.tclass} { ${d.perms} }"
    }

    fun select(spec: FixSpec, list: List<AvcDenial>, max: Int = MAX): List<String> =
        list.filter { related(spec, it) }.mapNotNull { rule(it) }.distinct().take(max)

    /** Mode kuat: semua denial selama jendela (bukan hanya yang namanya cocok), selain domain aplikasi. */
    fun selectWindow(list: List<AvcDenial>, max: Int = MAX): List<String> =
        list.filter { !blocked(it) }.mapNotNull { rule(it) }.distinct().take(max)

    /** Mode kuat: jadikan domain layanan terkait (hostapd, wificond, nfc, ...) permissive, melewati denial yang tidak tercatat (dontaudit). */
    fun permissiveDomains(spec: FixSpec, list: List<AvcDenial>): List<String> =
        list.filter { related(spec, it) }.map { it.sType }
            .filter { TYPE.matches(it) && it !in NEVER_PERMISSIVE && spec.related.containsMatchIn(it) }
            .distinct().take(10).map { "permissive $it" }

    fun valid(line: String): Boolean = LINE.matches(line) || PERM_LINE.matches(line)

    /** Gabung aturan lama (yang masih valid) dengan yang baru, tanpa duplikat, urut abjad. */
    fun merge(old: List<String>, fresh: List<String>): List<String> =
        (old.filter { valid(it) } + fresh.filter { valid(it) }).distinct().sorted().take(MAX * 2)
}

/**
 * Fix SELinux (dipakai Fix Hotspot dan Fix NFC): fitur mati di Enforcing karena policy ROM memblokir layanannya.
 * Alur: SELinux sementara Permissive agar semua denial tercatat -> pengguna memakai fiturnya -> denial yang berkaitan
 * dibaca (dmesg penuh, termasuk denial saat boot) -> dibuat aturan allow -> disuntik ke policy yang berjalan lewat
 * magiskpolicy (Magisk / KernelSU / APatch) dan disimpan untuk dipasang ulang tiap boot -> SELinux kembali Enforcing.
 */
class SelinuxFixEngine(private val sh: SystemShell, val spec: FixSpec, sleep: (Long) -> Unit = { Thread.sleep(it) }) {

    data class Res(val ok: Boolean, val message: String)
    data class Start(val ok: Boolean, val message: String, val wasEnforcing: Boolean)

    companion object {
        const val WINDOW_S = 30

        /**
         * Cari alat patch policy: magiskpolicy/supolicy (Magisk, APatch, sebagian KernelSU) atau ksud (KernelSU dan turunannya:
         * KernelSU Next, KowSU, FinaSU, dst). Hasil: KIND=mp|ksud dan BIN=path.
         */
        private val PICK = listOf(
            "KIND=\"\"; BIN=\"\"",
            "for c in magiskpolicy /data/adb/magisk/magiskpolicy /data/adb/ksu/bin/magiskpolicy /data/adb/ap/bin/magiskpolicy supolicy; do",
            "  p=\$(command -v \"\$c\" 2>/dev/null); if [ -n \"\$p\" ]; then KIND=mp; BIN=\"\$p\"; break; fi",
            "done",
            "if [ -z \"\$BIN\" ]; then",
            "  for c in ksud /data/adb/ksud /data/adb/ksu/bin/ksud /data/adb/*/bin/*sud /data/adb/*sud; do",
            "    p=\$(command -v \"\$c\" 2>/dev/null); if [ -n \"\$p\" ]; then KIND=ksud; BIN=\"\$p\"; break; fi",
            "  done",
            "fi"
        ).joinToString("\n")

        /** Skrip yang memasang ulang semua aturan tersimpan. Dipakai app langsung dan tiap boot. */
        fun bootScript(spec: FixSpec): String = (listOf(
            "#!/system/bin/sh",
            "# Senza Tools: Fix ${spec.id}. Pasang ulang aturan policy SELinux (live). Aman dijalankan berulang.",
            "D=${spec.dir}",
            "[ -f \"\$D/rules.txt\" ] || exit 0",
            PICK,
            "if [ \"\$KIND\" = mp ]; then",
            "  set --",
            "  while IFS= read -r r; do",
            "    case \"\$r\" in allow\\ *|permissive\\ *) set -- \"\$@\" \"\$r\" ;; esac",
            "  done < \"\$D/rules.txt\"",
            "  [ \"\$#\" -gt 0 ] || exit 0",
            "  \"\$BIN\" --live \"\$@\" || exit 1",
            "elif [ \"\$KIND\" = ksud ]; then",
            "  \"\$BIN\" sepolicy apply \"\$D/rules.txt\" || exit 1",
            "else",
            "  exit 1",
            "fi"
        ) + listOfNotNull(spec.restart)).joinToString("\n")
    }

    private val selinux = SelinuxEngine(sh, sleep)

    /** Catatan langkah terakhir (alat, mode, denial terbaca/tidak terpilih, hasil pasang) untuk dibagikan saat debugging. */
    @Volatile
    var report: String = ""
        private set

    private fun log(line: String) { report += line + "\n" }

    @Volatile
    private var startUptime = 0.0

    private val TS = Regex("""\[\s*(\d+\.\d+)\]""")

    /** "mp:/path" atau "ksud:/path"; null bila tidak ada alat patch policy. */
    private fun policyTool(): String? {
        val r = sh.root("$PICK\n[ -n \"\$BIN\" ] && echo \"\$KIND:\$BIN\"", "cari alat patch policy", 8_000, 5)
        return r.lines.firstOrNull { it.startsWith("mp:") || it.startsWith("ksud:") }?.trim()
    }

    /** Daftar singkat isi /data/adb untuk membantu diagnosis bila alat tidak ditemukan. */
    private fun adbHint(): String {
        val r = sh.root("ls /data/adb /data/adb/ksu/bin 2>/dev/null | head -n 30", "lihat /data/adb", 8_000, 30)
        return r.lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").take(200)
    }

    /** Aturan yang sudah tersimpan dari perbaikan sebelumnya. */
    fun savedRules(): List<String> {
        if (!sh.rootVerified) return emptyList()
        val r = sh.root("cat ${spec.rules} 2>/dev/null", "baca aturan ${spec.id}", 8_000, 500)
        return r.lines.map { it.trim() }.filter { FixRules.valid(it) }
    }

    /** Langkah 1: SELinux sementara Permissive. Setelah ini pengguna memakai fiturnya selama [WINDOW_S] detik. */
    fun start(): Start {
        report = ""
        startUptime = sh.readFile("/proc/uptime")?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull() ?: 0.0
        if (!sh.rootVerified) return Start(false, "Butuh akses root yang sudah diverifikasi.", false)
        val tool = policyTool()
        if (tool == null) {
            val hint = adbHint()
            log("alat patch: tidak ditemukan. /data/adb: $hint")
            return Start(false, "Alat patch policy (magiskpolicy / ksud) tidak ditemukan." + if (hint.isNotEmpty()) " Isi /data/adb: $hint" else "", false)
        }
        log("alat patch: $tool")
        val st0 = selinux.status()
        val wasEnforcing = st0.mode == "Enforcing"
        log("mode awal: ${st0.mode ?: "?"} (${st0.describe()})")
        if (wasEnforcing) {
            // Pengaman: bila aplikasi dimatikan sistem di tengah jalan, root mengembalikan Enforcing sendiri.
            sh.root(
                "mkdir -p ${spec.dir}; : > ${spec.mark}; nohup sh -c 'sleep 180; [ -f ${spec.mark} ] && { setenforce 1; rm -f ${spec.mark}; }' >/dev/null 2>&1 &",
                "pengaman Enforcing", 8_000, 5
            )
            val r = selinux.setPermissive(true)
            log("setenforce 0: ${if (r.ok) "berhasil" else "GAGAL"} - ${r.message}")
            if (!r.ok) {
                restore(true)
                return Start(false, r.message, true)
            }
        }
        // Jalankan ulang layanan terkait (bila ada) supaya mencoba start lagi selagi Permissive.
        spec.restart?.let { sh.root(it, "restart layanan ${spec.id}", 10_000, 5) }
        return Start(true, "", wasEnforcing)
    }

    /** Langkah 2: baca denial, pasang aturan, lalu kembalikan SELinux seperti semula. */
    fun finish(wasEnforcing: Boolean, strong: Boolean = false): Res {
        val res = try {
            work(strong)
        } catch (e: Throwable) {
            Res(false, "Gagal: ${e.message ?: e.javaClass.simpleName}")
        }
        val back = restore(wasEnforcing)
        log("mode akhir: ${selinux.status().mode ?: "?"}")
        return if (back.ok) res else Res(false, res.message + " " + back.message)
    }

    private fun work(strong: Boolean): Res {
        val scan = selinux.scanDenials()
        log("denial dibaca: ${scan.denials.size} kelompok, ${scan.totalEvents} kejadian | " + scan.sources.joinToString(" | ") { "${it.name}: ${it.note}" })
        if (scan.denials.isEmpty() && !scan.complete) return Res(false, "Log denial tidak terbaca lengkap. Coba lagi.")
        var fresh = FixRules.select(spec, scan.denials)
        if (strong) {
            val (txt, _) = selinux.captureAvcText("dmesg")
            val win = txt?.lineSequence()
                ?.filter { l -> TS.find(l)?.groupValues?.get(1)?.toDoubleOrNull()?.let { it >= startUptime - 2.0 } == true }
                ?.joinToString("\n").orEmpty()
            val winDen = com.senzaproject.senzatools.analyzer.system.SelinuxAnalyzer.parse(win)
            log("mode kuat: ${winDen.size} kelompok denial selama jendela (dmesg sejak ${startUptime.toInt()}s)")
            fresh = (fresh + FixRules.selectWindow(winDen) + FixRules.permissiveDomains(spec, scan.denials + winDen))
                .distinct().take(FixRules.MAX * 2)
        }
        log("terpilih sebagai ${spec.id}: ${fresh.size}")
        fresh.forEach { log("  $it") }
        val skipped = scan.denials.filter { !FixRules.related(spec, it) }.take(15)
        if (skipped.isNotEmpty()) {
            log("tidak terpilih (teratas):")
            skipped.forEach { log("  ${it.sType} -> ${it.tType} ${it.tclass} { ${it.perms} } x${it.count}") }
        }
        if (fresh.isEmpty()) return Res(false, "Tidak ada denial ${spec.id} yang terbaca. Coba lagi, lalu gunakan fiturnya saat hitung mundur.")
        val all = FixRules.merge(savedRules(), fresh)
        val inst = install(all)
        if (!inst.ok) return inst
        return Res(true, "${fresh.size} aturan dipasang (total ${all.size}). Cek fiturnya sekarang; bila belum muncul, restart lalu cek lagi.")
    }

    private fun install(rules: List<String>): Res {
        val cmd = buildString {
            append("mkdir -p ${spec.dir} /data/adb/service.d\n")
            append("cat > ${spec.rules} <<'SENZA_RULES'\n").append(rules.joinToString("\n")).append("\nSENZA_RULES\n")
            append("cat > ${spec.boot} <<'SENZA_BOOT'\n").append(bootScript(spec)).append("\nSENZA_BOOT\n")
            append("chmod 755 ${spec.boot} && cp ${spec.boot} ${spec.service} && chmod 755 ${spec.service} && sh ${spec.boot}")
        }
        val r = sh.root(cmd, "pasang aturan ${spec.id}", 30_000, 20)
        log("pasang: ${if (r.ok) "ok" else "GAGAL (kode ${r.exitCode})"} ${r.lines.take(3).joinToString(" | ")} ${r.stderr.take(100)}".trim())
        if (r.ok) return Res(true, "")
        val why = r.stderr.ifBlank { r.lines.lastOrNull().orEmpty() }.trim().take(120)
        return Res(false, "Gagal memasang aturan ke policy. $why".trim())
    }

    /** Kembalikan mode SELinux seperti sebelum [start]. Aman dipanggil berulang. */
    fun restore(wasEnforcing: Boolean): Res {
        if (!sh.rootVerified) return Res(true, "")
        sh.root("rm -f ${spec.mark}", "hapus pengaman", 5_000, 5)
        if (!wasEnforcing) return Res(true, "")
        val r = selinux.setPermissive(false)
        return if (r.ok) Res(true, "") else Res(false, "SELinux belum kembali ke Enforcing: ${r.message}")
    }

    /** Hapus aturan dan skrip boot. Aturan yang sudah aktif di memori hilang saat restart. */
    fun remove(): Res {
        if (!sh.rootVerified) return Res(false, "Butuh akses root yang sudah diverifikasi.")
        val r = sh.root("rm -rf ${spec.dir} ${spec.service}", "hapus Fix ${spec.id}", 10_000, 5)
        return if (r.ok) Res(true, "Dihapus. Berlaku penuh setelah restart.") else Res(false, "Gagal menghapus.")
    }
}
