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
    private val BLOCKED_SOURCE = setOf("su", "magisk", "shell", "adbd")

    fun related(spec: FixSpec, d: AvcDenial): Boolean {
        val s = d.sType
        if (s in BLOCKED_SOURCE || s.startsWith("untrusted_app") || s == "isolated_app" || s == "ephemeral_app") return false
        if (d.tType == "su" || d.tType == "magisk") return false
        val re = spec.related
        return re.containsMatchIn(s) || re.containsMatchIn(d.tType) || (d.comm?.let { re.containsMatchIn(it) } == true)
    }

    fun rule(d: AvcDenial): String? {
        if (!TYPE.matches(d.sType) || !TYPE.matches(d.tType) || !CLASS.matches(d.tclass) || !PERMS.matches(d.perms)) return null
        return "allow ${d.sType} ${d.tType} ${d.tclass} { ${d.perms} }"
    }

    fun select(spec: FixSpec, list: List<AvcDenial>, max: Int = MAX): List<String> =
        list.filter { related(spec, it) }.mapNotNull { rule(it) }.distinct().take(max)

    fun valid(line: String): Boolean = LINE.matches(line)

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
            "    case \"\$r\" in allow\\ *) set -- \"\$@\" \"\$r\" ;; esac",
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
        if (!sh.rootVerified) return Start(false, "Butuh akses root yang sudah diverifikasi.", false)
        if (policyTool() == null) {
            val hint = adbHint()
            return Start(false, "Alat patch policy (magiskpolicy / ksud) tidak ditemukan." + if (hint.isNotEmpty()) " Isi /data/adb: $hint" else "", false)
        }
        val wasEnforcing = selinux.status().mode == "Enforcing"
        if (wasEnforcing) {
            // Pengaman: bila aplikasi dimatikan sistem di tengah jalan, root mengembalikan Enforcing sendiri.
            sh.root(
                "mkdir -p ${spec.dir}; : > ${spec.mark}; nohup sh -c 'sleep 180; [ -f ${spec.mark} ] && { setenforce 1; rm -f ${spec.mark}; }' >/dev/null 2>&1 &",
                "pengaman Enforcing", 8_000, 5
            )
            val r = selinux.setPermissive(true)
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
        val fresh = FixRules.select(spec, scan.denials)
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
