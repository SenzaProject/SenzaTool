package com.senzaproject.senzatools.platform.root

import com.senzaproject.senzatools.advanced.BoostTouchLogic
import com.senzaproject.senzatools.advanced.BoostTouchLogic.Applied
import com.senzaproject.senzatools.advanced.BoostTouchLogic.Candidate

/**
 * Boost Touch: paksa laju lapor (sampling rate) layar sentuh setinggi yang diterima driver, target 480 Hz.
 *
 * Tidak ada tombol universal untuk ini; namanya beda di tiap driver sentuh (Goodix, FocalTech, ILITEK, Novatek, ...).
 * Karena itu mesin ini TIDAK memakai daftar path tetap, tetapi:
 *  1. membaca /proc/bus/input/devices untuk menemukan layar sentuh dan direktori sysfs drivernya;
 *  2. mencari node kontrol dengan nama yang dikenal (laju lapor / mode game) di direktori itu dan direktori vendor umum;
 *  3. menyaring ketat: hanya angka tunggal masuk akal (20..1000 untuk Hz, 0/1 untuk saklar);
 *  4. menulis 480, 360, 300, 240, ... ke tiap node dan membaca balik; nilai tertinggi yang terbaca dipakai,
 *     node yang menolak dikembalikan ke nilai awalnya;
 *  5. menyimpan daftar + nilai awal dan memasang penjaga boot yang menulis ulang bila driver mengembalikan nilainya
 *     (mis. setelah layar mati/hidup).
 * "Terbaca balik" hanya bukti bahwa driver menyimpan nilainya. Laju sebenarnya diukur di uji sentuh pada layar fitur ini.
 */
class BoostTouchEngine(private val sh: SystemShell, private val scriptText: () -> String) {

    data class Res(val ok: Boolean, val message: String, val applied: List<Applied> = emptyList())

    data class Found(val devices: List<BoostTouchLogic.TouchDevice>, val candidates: List<Candidate>, val inputDump: String)

    data class Status(val enabled: Boolean, val guardOn: Boolean, val nodes: List<Row>)
    data class Row(val node: Applied, val current: String)

    private val dir = BoostTouchLogic.DIR
    private val service = "/data/adb/service.d/senza_touch.sh"

    @Volatile
    var lastReport: String = ""
        private set

    private fun readInputDevices(): String =
        sh.readFile("/proc/bus/input/devices")?.takeIf { it.isNotBlank() }
            ?: sh.root("cat /proc/bus/input/devices 2>/dev/null", "baca perangkat input", 8_000, 2000).lines.joinToString("\n")

    fun discover(): Found {
        val dump = readInputDevices()
        val devs = BoostTouchLogic.parseTouchDevices(dump)
        val r = sh.root(BoostTouchLogic.probeCommand(BoostTouchLogic.sysfsDirs(devs)), "cari node sentuh", 25_000, 400)
        return Found(devs, BoostTouchLogic.parseProbe(r.lines), dump)
    }

    fun enabled(): Boolean = sh.rootVerified && sh.root("test -s $dir/nodes.list", "cek Boost Touch", 5_000, 1).ok

    fun status(): Status {
        if (!sh.rootVerified) return Status(false, false, emptyList())
        val list = sh.root("cat $dir/nodes.list 2>/dev/null", "baca daftar Boost Touch", 8_000, 100).lines.joinToString("\n")
        val nodes = BoostTouchLogic.parseList(list)
        if (nodes.isEmpty()) return Status(false, false, emptyList())
        val guard = sh.root("sh $dir/senza_touch.sh status 2>/dev/null", "cek penjaga Boost Touch", 5_000, 3).lines.any { it.trim() == "ON" }
        val rows = nodes.map { n ->
            val cur = sh.root("head -c 100 '${n.path}' 2>/dev/null | tr '\\n' ' '", "baca ${n.path.substringAfterLast('/')}", 4_000, 2)
                .lines.joinToString(" ").trim()
            Row(n, cur)
        }
        return Status(true, guard, rows)
    }

    /** Terapkan Boost Touch. Blocking: panggil dari thread IO. */
    fun enable(): Res {
        if (!sh.rootVerified) return Res(false, "Butuh akses root yang sudah diverifikasi.")
        val log = StringBuilder()
        val found = try { discover() } catch (e: Throwable) { return Res(false, "Gagal mencari node sentuh: ${e.message ?: e.javaClass.simpleName}") }
        log.appendLine("layar sentuh terdeteksi: " + found.devices.joinToString(" | ") { "${it.name} (${it.sysfs})" }.ifBlank { "tidak ada" })
        log.appendLine("node kandidat: ${found.candidates.size}")
        found.candidates.forEach { log.appendLine("  [${it.kind ?: "-"}] ${it.path} = ${it.raw.trim().take(60)}") }
        val chosen = BoostTouchLogic.select(found.candidates)
        if (chosen.isEmpty()) {
            lastReport = log.toString()
            return Res(false, "Tidak ada node kontrol sentuh yang dikenal di kernel ini. Salin laporan node dan kirim supaya nama node-nya bisa ditambahkan.")
        }
        val applied = ArrayList<Applied>()
        for (c in chosen) {
            val r = sh.root(BoostTouchLogic.tryCommand(c), "Boost Touch ${c.path.substringAfterLast('/')}", 10_000, 5)
            val a = BoostTouchLogic.parseTry(r.lines, c)
            log.appendLine("coba ${c.path} (awal ${c.orig}): " + (a?.let { "diterima ${it.value}" } ?: "ditolak"))
            if (a != null) applied += a
        }
        if (applied.isEmpty()) {
            lastReport = log.toString()
            return Res(false, "Semua node ditolak driver (kernel membatasi nilai). Tidak ada yang diubah.")
        }
        val inst = install(applied)
        log.appendLine("pasang boot: ${if (inst.ok) "ok" else "GAGAL " + inst.message}")
        lastReport = log.toString()
        if (!inst.ok) return Res(false, inst.message, applied)
        val best = BoostTouchLogic.bestRate(applied)
        val msg = when {
            best == null -> "Mode sentuh game aktif pada ${applied.size} node. Ukur hasilnya di uji sentuh."
            best >= BoostTouchLogic.TARGET_HZ -> "Driver menerima ${BoostTouchLogic.TARGET_HZ} Hz pada ${applied.size} node. Ukur hasilnya di uji sentuh."
            else -> "Driver hanya menerima sampai $best Hz (batas driver/panel); ${BoostTouchLogic.TARGET_HZ} Hz ditolak."
        }
        return Res(true, msg, applied)
    }

    private fun install(a: List<Applied>): Res {
        val cmd = buildString {
            append("mkdir -p $dir /data/adb/service.d\n")
            append("cat > $dir/nodes.list <<'SENZA_TOUCH_LIST'\n").append(BoostTouchLogic.listText(a)).append("\nSENZA_TOUCH_LIST\n")
            append("cat > $dir/senza_touch.sh <<'SENZA_TOUCH_SH'\n").append(scriptText().trimEnd()).append("\nSENZA_TOUCH_SH\n")
            append("cat > $dir/boot.sh <<'SENZA_TOUCH_BOOT'\n").append(BoostTouchLogic.bootLauncher()).append("\nSENZA_TOUCH_BOOT\n")
            append("chmod 755 $dir/senza_touch.sh $dir/boot.sh && cp $dir/boot.sh $service && chmod 755 $service && ")
            append("sh $dir/senza_touch.sh stop; sh $dir/senza_touch.sh apply; ( nohup sh $dir/senza_touch.sh loop >/dev/null 2>&1 </dev/null & )")
        }
        val r = sh.root(cmd, "pasang Boost Touch", 30_000, 10)
        return if (r.ok) Res(true, "") else Res(false, "Gagal memasang penjaga boot: " + r.stderr.ifBlank { r.lines.lastOrNull().orEmpty() }.trim().take(120))
    }

    /** Kembalikan nilai awal semua node, hentikan penjaga, hapus berkas. */
    fun disable(): Res {
        if (!sh.rootVerified) return Res(false, "Butuh akses root yang sudah diverifikasi.")
        val r = sh.root(
            "[ -f $dir/senza_touch.sh ] && { sh $dir/senza_touch.sh stop; sh $dir/senza_touch.sh restore; }; rm -rf $dir $service; true",
            "matikan Boost Touch", 15_000, 5
        )
        return if (r.ok) Res(true, "Boost Touch dimatikan; nilai awal dikembalikan.") else Res(false, "Gagal mematikan Boost Touch.")
    }

    /** Laporan untuk dibagikan saat debugging: input device, driver sentuh, node kandidat, hasil percobaan terakhir. */
    fun report(): String {
        if (!sh.rootVerified) return "Butuh akses root."
        val f = discover()
        val drivers = sh.root(
            "for d in /sys/bus/i2c/devices/*; do [ -f \"\$d/name\" ] && echo \"i2c \$(basename \$d): \$(cat \$d/name)\"; done 2>/dev/null | head -n 40; " +
                "ls /sys/bus/spi/devices 2>/dev/null | head -n 20",
            "baca driver bus", 8_000, 60
        ).lines
        return buildString {
            appendLine("== Boost Touch report ==")
            appendLine("layar sentuh: " + f.devices.joinToString(" | ") { "${it.name} ${it.sysfs}" }.ifBlank { "tidak terdeteksi" })
            appendLine("-- kandidat (${f.candidates.size}) --")
            f.candidates.forEach { appendLine("[${it.kind ?: "-"}] ${it.path} = ${it.raw.trim().take(80)}") }
            appendLine("-- driver bus --")
            drivers.forEach { appendLine(it) }
            if (lastReport.isNotBlank()) { appendLine("-- percobaan terakhir --"); append(lastReport) }
        }
    }
}
