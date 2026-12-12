package com.senzaproject.senzatools.advanced

/*
 * Logika murni Boost Touch (tanpa Android) supaya bisa diuji di JVM biasa.
 * Isi: parser /proc/bus/input/devices, pemilih node kontrol sentuh di kernel, dan penyusun perintah coba-terapkan.
 *
 * Prinsip keamanan: node hanya dipilih bila NAMA-nya dikenal DAN nilai awalnya masuk akal
 * (angka tunggal 20..1000 untuk laju Hz, atau 0/1 untuk saklar). Semua path divalidasi sebelum masuk skrip root.
 */
object BoostTouchLogic {
    const val TARGET_HZ = 480
    const val DIR = "/data/adb/senza_touch"

    /** Nilai dicoba dari tertinggi ke terendah; yang tertinggi yang dibaca balik oleh driver dipakai. */
    val LADDER = listOf(480, 360, 300, 240, 180, 120)

    enum class Kind { RATE, MODE }

    data class TouchDevice(val name: String, val sysfs: String, val handlers: String)

    data class Candidate(val path: String, val raw: String, val kind: Kind?, val orig: Int?)

    private val PATH_OK = Regex("^/(proc|sys)/[A-Za-z0-9_./:@-]+$")
    fun validPath(p: String): Boolean = PATH_OK.matches(p) && !p.contains("..")

    // ------------------------------------------------------------------ /proc/bus/input/devices

    private val TOUCH_NAME = Regex(
        "touch|goodix|gt9|gt1x|fts|focal|ilitek|ili\\d|nvt|novatek|himax|hynitron|hyn_|cst\\d|chipone|icnl|synaptics|atmel|sec_ts|tpd|(^|[_ -])tp($|[_ -])|(^|[_ -])ts($|[_ -])",
        RegexOption.IGNORE_CASE
    )
    private val NOT_TOUCH = Regex("finger|fpc|_fp|fp_|uinput|keypad|gpio|pwrkey|power|hall|accel|proxim|sensor|headset|jack|pen$|stylus|ts-?pen", RegexOption.IGNORE_CASE)

    fun parseTouchDevices(text: String): List<TouchDevice> {
        val out = ArrayList<TouchDevice>()
        for (block in text.split(Regex("\\r?\\n\\s*\\r?\\n"))) {
            var name = ""; var sysfs = ""; var handlers = ""; var prop = 0L
            for (raw in block.lineSequence()) {
                val l = raw.trim()
                when {
                    l.startsWith("N: Name=") -> name = l.removePrefix("N: Name=").trim().trim('"')
                    l.startsWith("S: Sysfs=") -> sysfs = l.removePrefix("S: Sysfs=").trim()
                    l.startsWith("H: Handlers=") -> handlers = l.removePrefix("H: Handlers=").trim()
                    l.startsWith("B: PROP=") -> prop = l.removePrefix("B: PROP=").trim().split(" ").lastOrNull()?.toLongOrNull(16) ?: 0L
                }
            }
            if (name.isEmpty() || sysfs.isEmpty()) continue
            val direct = prop and 0x2L != 0L          // INPUT_PROP_DIRECT = layar sentuh
            if (NOT_TOUCH.containsMatchIn(name)) continue
            if (direct || TOUCH_NAME.containsMatchIn(name)) out += TouchDevice(name, sysfs, handlers)
        }
        return out
    }

    /** Direktori sysfs yang dipindai untuk node kontrol milik driver layar sentuh. Hanya path yang lolos validasi. */
    fun sysfsDirs(devs: List<TouchDevice>): List<String> {
        val out = LinkedHashSet<String>()
        for (d in devs) {
            val node = "/sys" + d.sysfs
            val dev = node.substringBeforeLast("/input/", node)
            for (p in listOf(dev, node)) if (validPath(p)) out += p
        }
        return out.toList()
    }

    /** Direktori vendor yang umum dipakai driver sentuh (glob dibiarkan ke shell). */
    val VENDOR_DIRS = listOf(
        "/proc/touchpanel", "/proc/tp*", "/proc/goodix*", "/proc/gt*", "/proc/ilitek*", "/proc/nvt*", "/proc/fts*",
        "/proc/focaltech*", "/proc/himax*", "/proc/hynitron*", "/proc/chipone*", "/proc/tpd*",
        "/sys/class/touch", "/sys/class/touch_dev", "/sys/class/tp", "/sys/class/tpd", "/sys/class/sec/tsp",
        "/sys/devices/virtual/touch", "/sys/touchpanel", "/sys/kernel/touchpanel", "/sys/kernel/touch"
    )

    // ------------------------------------------------------------------ klasifikasi node

    private val EXCLUDE = Regex(
        "pen|stylus|finger_?print|(^|_)fp(_|$)|gesture|esd|proxim|palm|glove|wake|doze|idle|sleep|suspend|resume|debug|log|version|firmware|(^|_)fw|update|test|rawdata|diff|baseline|cali|hover|refresh|display|lcd|fps"
    )
    private val RATE_NAME = Regex("^([a-z0-9]+_){0,3}(report|reporting|sample|sampling|scan|poll|polling)_?(rate|freq|frequency)(_hz)?$")
    private val MODE_NAME = Regex(
        "^([a-z0-9]+_){0,3}(game_?mode|game_?switch(_enable)?|game_?enable|high_?(report|rate|sample|sampling|freq)[a-z]*(_?(mode|enable|switch))?|fast_?report[a-z]*|report_?rate_?(boost|mode|enable|switch))$"
    )

    /** Angka tunggal di [raw]; null bila tidak ada angka atau lebih dari satu (ambigu, node dilewati). */
    fun singleInt(raw: String): Int? {
        val m = Regex("-?\\d+").findAll(raw).map { it.value }.toList()
        return if (m.size == 1) m[0].toIntOrNull() else null
    }

    fun classify(path: String, raw: String): Candidate {
        val base = path.substringAfterLast('/').lowercase()
        val orig = singleInt(raw)
        if (!validPath(path) || EXCLUDE.containsMatchIn(base) || orig == null) return Candidate(path, raw, null, orig)
        val kind = when {
            RATE_NAME.matches(base) && orig in 20..1000 -> Kind.RATE
            (RATE_NAME.matches(base) || MODE_NAME.matches(base)) && orig in 0..1 -> Kind.MODE
            MODE_NAME.matches(base) && orig in 20..1000 -> Kind.RATE
            else -> null
        }
        return Candidate(path, raw, kind, orig)
    }

    /** Daftar node hasil temuan: "path<TAB>isi" per baris. */
    fun parseProbe(lines: List<String>): List<Candidate> =
        lines.mapNotNull { l ->
            val i = l.indexOf('\t')
            if (i <= 0) null else classify(l.substring(0, i).trim(), l.substring(i + 1))
        }.distinctBy { it.path }

    /** Pilih node yang boleh disentuh: maksimal [max], laju (RATE) lebih dulu. */
    fun select(c: List<Candidate>, max: Int = 12): List<Candidate> =
        c.filter { it.kind != null && it.orig != null }.sortedBy { if (it.kind == Kind.RATE) 0 else 1 }.take(max)

    // ------------------------------------------------------------------ perintah root

    /** Perintah temuan node: keluaran "path<TAB>isi" per node. [dirs] harus sudah lolos [validPath]. */
    fun probeCommand(dirs: List<String>): String {
        val all = (dirs.filter { validPath(it) } + VENDOR_DIRS).joinToString(" ")
        return listOf(
            "rd() { if command -v timeout >/dev/null 2>&1; then timeout 2 head -c 200 \"\$1\" 2>/dev/null; else head -c 200 \"\$1\" 2>/dev/null; fi; }",
            "for d in $all; do",
            "  [ -d \"\$d\" ] && find \"\$d\" -maxdepth 2 -type f \\( -iname '*rate*' -o -iname '*freq*' -o -iname '*game*' -o -iname '*high*' \\) 2>/dev/null",
            "done | sort -u | head -n 120 | while IFS= read -r f; do",
            "  printf '%s\\t' \"\$f\"; rd \"\$f\" | tr '\\n' ' '; echo",
            "done"
        ).joinToString("\n")
    }

    /**
     * Coba tulis nilai pada satu node, tertinggi dulu, lalu baca balik. Keluaran:
     * "OK|path|nilai" bila ada nilai yang terbaca balik, selain itu "FAIL|path" (nilai awal dikembalikan).
     * Nilai yang terbaca balik hanya membuktikan driver menyimpannya, bukan bahwa panel benar-benar melaju sebesar itu.
     */
    fun tryCommand(c: Candidate): String {
        require(validPath(c.path)) { "Path tidak valid" }
        val orig = requireNotNull(c.orig)
        val values = if (c.kind == Kind.MODE) listOf(1) else LADDER
        return listOf(
            "p='${c.path}'",
            "for v in ${values.joinToString(" ")}; do",
            "  { echo \"\$v\" > \"\$p\"; } 2>/dev/null || continue",
            "  c=\$(head -c 300 \"\$p\" 2>/dev/null | tr '\\n' ' ')",
            "  case \" \$(echo \"\$c\" | tr -c '0-9' ' ') \" in *\" \$v \"*) echo \"OK|\$p|\$v\"; exit 0 ;; esac",
            "done",
            "{ echo $orig > \"\$p\"; } 2>/dev/null",
            "echo \"FAIL|\$p\""
        ).joinToString("\n")
    }

    data class Applied(val path: String, val kind: Kind, val orig: Int, val value: Int)

    fun parseTry(lines: List<String>, c: Candidate): Applied? {
        val ok = lines.firstOrNull { it.startsWith("OK|${c.path}|") } ?: return null
        val v = ok.substringAfterLast('|').trim().toIntOrNull() ?: return null
        return Applied(c.path, c.kind ?: return null, c.orig ?: return null, v)
    }

    fun listText(a: List<Applied>): String = a.joinToString("\n") { "${it.path}|${it.orig}|${it.value}" }

    fun parseList(text: String): List<Applied> = text.lines().mapNotNull { l ->
        val p = l.trim().split("|")
        if (p.size != 3 || !validPath(p[0])) return@mapNotNull null
        val o = p[1].toIntOrNull() ?: return@mapNotNull null
        val v = p[2].toIntOrNull() ?: return@mapNotNull null
        Applied(p[0], if (v <= 1) Kind.MODE else Kind.RATE, o, v)
    }

    fun bootLauncher(): String = listOf(
        "#!/system/bin/sh",
        "# Senza Tools: jalankan penjaga Boost Touch di latar belakang. Aman dijalankan berulang.",
        "[ -f $DIR/nodes.list ] || exit 0",
        "( nohup sh $DIR/senza_touch.sh boot >/dev/null 2>&1 </dev/null & )",
        "exit 0"
    ).joinToString("\n")

    /** Rata-rata laju tertinggi yang diterima driver; null bila tidak ada node laju. */
    fun bestRate(a: List<Applied>): Int? = a.filter { it.kind == Kind.RATE }.maxOfOrNull { it.value }
}
