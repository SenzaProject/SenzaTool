package com.senzaproject.senzatools.advanced

import java.util.Locale

/*
 * Logika murni menu Advanced (tanpa Android) supaya bisa diuji di JVM biasa.
 * Isi: pengukur sampling rate sentuhan, parser meminfo/ps/devfreq, penggabung INI Unreal Engine,
 * matriks warna (Color Grading), dan parser hasil `service call`.
 */

// ============================================================================ Sampling rate sentuhan

/**
 * Menghitung sampling rate sentuhan dari cap waktu (ms) tiap sampel, termasuk sampel historis yang
 * dikelompokkan Android dalam satu MotionEvent. Satu goresan = satu sentuhan sampai jari diangkat;
 * jeda antar goresan tidak dihitung.
 */
class TouchRateMeter(private val windowMs: Long = 500L, private val minSamplesForPeak: Int = 8) {
    private val win = ArrayList<Long>()
    private var intervals = 0L
    private var activeMs = 0L
    private var strokeFirst = -1L
    private var strokeLast = -1L

    var peakHz = 0f; private set
    var totalSamples = 0L; private set

    fun startStroke() {
        endStroke()
        win.clear()
    }

    fun endStroke() {
        if (strokeFirst >= 0 && strokeLast > strokeFirst) activeMs += strokeLast - strokeFirst
        strokeFirst = -1L; strokeLast = -1L
    }

    /** [timesMs] menaik (lama ke baru). Cap waktu yang mundur atau sama persis dengan sebelumnya tetap dihitung sebagai sampel. */
    fun addSamples(timesMs: List<Long>) {
        for (t in timesMs) {
            if (strokeFirst < 0) { strokeFirst = t; strokeLast = t } else {
                intervals++
                if (t > strokeLast) {
                    // akumulasi waktu aktif dilakukan di endStroke(); di sini cukup perbarui ujung
                    strokeLast = t
                }
            }
            win.add(t)
            totalSamples++
        }
        if (win.isEmpty()) return
        val newest = win.last()
        var drop = 0
        while (drop < win.size && win[drop] < newest - windowMs) drop++
        if (drop > 0) win.subList(0, drop).clear()
        if (win.size >= minSamplesForPeak) peakHz = maxOf(peakHz, currentHz())
    }

    fun currentHz(): Float {
        if (win.size < 2) return 0f
        val span = win.last() - win.first()
        if (span <= 0) return 0f
        return (win.size - 1) * 1000f / span
    }

    /** Rata-rata semua goresan (termasuk goresan yang sedang berjalan). */
    fun averageHz(): Float {
        val live = if (strokeFirst >= 0 && strokeLast > strokeFirst) strokeLast - strokeFirst else 0L
        val ms = activeMs + live
        return if (ms <= 0 || intervals <= 0) 0f else intervals * 1000f / ms
    }

    fun reset() {
        win.clear(); intervals = 0; activeMs = 0; strokeFirst = -1; strokeLast = -1; peakHz = 0f; totalSamples = 0
    }

    companion object {
        const val MAX_SCALE_HZ = 500

        /** Kelas sampling rate terdekat untuk tampilan. */
        fun tier(hz: Float): String = when {
            hz <= 0f -> "-"
            hz < 75f -> "kelas 60 Hz"
            hz < 105f -> "kelas 90 Hz"
            hz < 150f -> "kelas 120 Hz"
            hz < 210f -> "kelas 180 Hz"
            hz < 300f -> "kelas 240–250 Hz"
            hz < 420f -> "kelas 360 Hz"
            else -> "kelas 480 Hz"
        }
    }
}

// ============================================================================ RAM idle

data class MemInfo(
    val totalKb: Long, val freeKb: Long, val availKb: Long, val buffersKb: Long, val cachedKb: Long,
    val slabKb: Long, val shmemKb: Long, val swapTotalKb: Long, val swapFreeKb: Long
) {
    val usedKb: Long get() = (totalKb - availKb).coerceAtLeast(0L)
    val usedPercent: Float get() = if (totalKb <= 0) 0f else usedKb * 100f / totalKb

    companion object {
        fun parse(text: String): MemInfo? {
            fun kb(k: String) = Regex("^$k:\\s+(\\d+)", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.toLongOrNull()
            val total = kb("MemTotal") ?: return null
            val free = kb("MemFree") ?: 0L
            val avail = kb("MemAvailable") ?: free
            return MemInfo(total, free, avail, kb("Buffers") ?: 0L, kb("Cached") ?: 0L, kb("Slab") ?: 0L,
                kb("Shmem") ?: 0L, kb("SwapTotal") ?: 0L, kb("SwapFree") ?: 0L)
        }
    }
}

data class ProcMem(val name: String, val rssKb: Long)

object PsParse {
    /** Keluaran `ps -A -o RSS,NAME`: gabungkan proses satu paket (nama:sufiks), urut RSS terbesar. */
    fun topByRss(out: String, n: Int): List<ProcMem> {
        val sum = LinkedHashMap<String, Long>()
        for (line in out.lines()) {
            val p = line.trim().split(Regex("\\s+"), 2)
            if (p.size < 2) continue
            val rss = p[0].toLongOrNull() ?: continue
            val base = p[1].trim().substringBefore(':')
            if (base.isEmpty() || base.startsWith("[")) continue
            sum[base] = (sum[base] ?: 0L) + rss
        }
        return sum.entries.sortedByDescending { it.value }.take(n).map { ProcMem(it.key, it.value) }
    }

    /** Nama paket (tanpa sufiks proses) dari `ps -A -o NAME` yang ada di [candidates]. */
    fun runningPackages(out: String, candidates: Set<String>): Set<String> =
        out.lines().map { it.trim().substringBefore(':') }.filter { it in candidates }.toSet()
}

// ============================================================================ DRAM (devfreq)

data class DevfreqNode(
    val name: String, val cur: Long?, val min: Long?, val max: Long?,
    val freqs: List<Long>, val governor: String?, val governors: List<String>
)

object DevfreqParse {
    val NAME = Regex("^[A-Za-z0-9_.@:-]{1,64}$")

    /** Baris `D|nama|cur|min|max|available_frequencies|governor|available_governors`. */
    fun parse(out: String): List<DevfreqNode> = out.lines().mapNotNull { l ->
        if (!l.startsWith("D|")) return@mapNotNull null
        val p = l.split('|')
        if (p.size < 8 || !NAME.matches(p[1])) return@mapNotNull null
        DevfreqNode(
            p[1], p[2].trim().toLongOrNull(), p[3].trim().toLongOrNull(), p[4].trim().toLongOrNull(),
            p[5].trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }.distinct().sorted(),
            p[6].trim().ifEmpty { null }, p[7].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        )
    }

    /** devfreq standar memakai Hz; sebagian driver memakai kHz. Heuristik berdasarkan besar nilai. */
    fun toMhz(v: Long): Double = when {
        v >= 100_000_000L -> v / 1_000_000.0
        v >= 100_000L -> v / 1_000.0
        else -> v.toDouble()
    }

    fun label(v: Long): String = String.format(Locale.US, "%.0f MHz", toMhz(v))

    /** Skrip terapkan batas [min]..[max]; maks ditulis dulu bila naik, min dulu bila turun, supaya min <= max selalu terjaga. */
    fun applyScript(node: DevfreqNode, min: Long, max: Long): String {
        require(NAME.matches(node.name)) { "Nama node tidak valid" }
        require(min <= max) { "Minimum tidak boleh lebih besar dari maksimum" }
        require(min in node.freqs && max in node.freqs) { "Frekuensi tidak ada di daftar yang didukung" }
        val d = "/sys/class/devfreq/${node.name}"
        return "echo $max > $d/max_freq; echo $min > $d/min_freq; echo $max > $d/max_freq"
    }

    fun restoreScript(name: String, min: Long, max: Long): String {
        require(NAME.matches(name))
        val d = "/sys/class/devfreq/$name"
        return "echo $min > $d/min_freq; echo $max > $d/max_freq; echo $min > $d/min_freq"
    }

    /** Bandingkan nilai terbaca ulang dengan yang diminta. */
    fun verify(after: DevfreqNode?, min: Long, max: Long): Boolean = after != null && after.min == min && after.max == max
}

// ============================================================================ Unreal Engine ini

object IniMerge {
    private val KEY = Regex("^[A-Za-z0-9_.]{1,64}$")
    private val VAL = Regex("^[A-Za-z0-9_.,-]{1,32}$")

    /** Sisipkan/ubah [settings] di [section]; sisa isi file tidak diubah. Tidak ada duplikat kunci di bagian itu. */
    fun apply(original: String, section: String, settings: List<Pair<String, String>>): String {
        require(settings.all { KEY.matches(it.first) && VAL.matches(it.second) }) { "Kunci/nilai INI tidak valid" }
        val nl = if (original.contains("\r\n")) "\r\n" else "\n"
        val lines = original.split(Regex("\r?\n")).toMutableList()
        if (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1)
        val header = "[$section]"
        var start = lines.indexOfFirst { it.trim().equals(header, ignoreCase = true) }
        if (start < 0) {
            if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
            lines.add(header)
            start = lines.size - 1
        }
        var end = start + 1
        while (end < lines.size && !lines[end].trim().startsWith("[")) end++
        val body = lines.subList(start + 1, end).toMutableList()
        for ((k, v) in settings) {
            val idx = body.indexOfFirst { it.substringBefore('=').trim().equals(k, ignoreCase = true) && it.contains('=') && !it.trim().startsWith(";") }
            val row = "$k=$v"
            if (idx >= 0) {
                body[idx] = row
                // buang duplikat lain dari kunci yang sama
                var j = body.size - 1
                while (j > idx) { if (body[j].substringBefore('=').trim().equals(k, true) && body[j].contains('=')) body.removeAt(j); j-- }
            } else body.add(row)
        }
        val out = ArrayList<String>(lines.subList(0, start + 1))
        out.addAll(body)
        out.addAll(lines.subList(end, lines.size))
        return out.joinToString(nl) + nl
    }

    /** True bila setiap pasangan ada di [section] pada [text]. */
    fun contains(text: String, section: String, settings: List<Pair<String, String>>): Boolean {
        val lines = text.split(Regex("\r?\n"))
        val s = lines.indexOfFirst { it.trim().equals("[$section]", true) }
        if (s < 0) return false
        var e = s + 1
        while (e < lines.size && !lines[e].trim().startsWith("[")) e++
        val body = lines.subList(s + 1, e)
        return settings.all { (k, v) -> body.any { it.trim().equals("$k=$v", true) } }
    }
}

enum class UePreset(val label: String, val settings: List<Pair<String, String>>) {
    SMOOTH("Hemat (FPS tinggi)", sg(0, 1) + listOf("r.ScreenPercentage" to "80", "r.MaxAnisotropy" to "2", "r.Shadow.MaxResolution" to "512")),
    BALANCED("Seimbang", sg(2, 2) + listOf("r.ScreenPercentage" to "100", "r.MaxAnisotropy" to "4", "r.Shadow.MaxResolution" to "1024")),
    HD("HD", sg(3, 3) + listOf("r.ScreenPercentage" to "100", "r.MaxAnisotropy" to "8", "r.Shadow.MaxResolution" to "2048")),
    ULTRA("Ultra", sg(3, 3) + listOf("r.ScreenPercentage" to "100", "r.MaxAnisotropy" to "16", "r.Shadow.MaxResolution" to "4096"));
}

private fun sg(q: Int, tex: Int): List<Pair<String, String>> = listOf(
    "sg.ViewDistanceQuality", "sg.AntiAliasingQuality", "sg.ShadowQuality", "sg.PostProcessQuality",
    "sg.EffectsQuality", "sg.FoliageQuality"
).map { it to q.toString() } + ("sg.TextureQuality" to tex.toString())

// ============================================================================ Color grading

data class ColorParams(
    val saturation: Float = 1f, val contrast: Float = 1f,
    val red: Float = 1f, val green: Float = 1f, val blue: Float = 1f
) {
    fun isNeutral(): Boolean = this == ColorParams()
}

object ColorGrade {
    const val SAT_MIN = 0f; const val SAT_MAX = 2f
    const val CON_MIN = 0.7f; const val CON_MAX = 1.3f
    const val GAIN_MIN = 0.7f; const val GAIN_MAX = 1.3f

    val PRESETS: List<Pair<String, ColorParams>> = listOf(
        "Normal" to ColorParams(),
        "Vivid" to ColorParams(saturation = 1.35f, contrast = 1.05f),
        "Gaming" to ColorParams(saturation = 1.2f, contrast = 1.08f),
        "Cinema" to ColorParams(saturation = 0.95f, contrast = 1.12f, red = 1f, green = 0.98f, blue = 0.95f),
        "Hangat" to ColorParams(red = 1f, green = 0.93f, blue = 0.82f),
        "Dingin" to ColorParams(red = 0.9f, green = 0.97f, blue = 1f),
        "Hitam-putih" to ColorParams(saturation = 0f)
    )

    fun clamp(p: ColorParams) = ColorParams(
        p.saturation.coerceIn(SAT_MIN, SAT_MAX), p.contrast.coerceIn(CON_MIN, CON_MAX),
        p.red.coerceIn(GAIN_MIN, GAIN_MAX), p.green.coerceIn(GAIN_MIN, GAIN_MAX), p.blue.coerceIn(GAIN_MIN, GAIN_MAX)
    )

    /** Matriks 4x4 urutan kolom (16 float), keluaran = M * (r,g,b,1). Keluaran = kontras * gain * saturasi, digeser ke sekitar 0.5. */
    fun matrix(raw: ColorParams): FloatArray {
        val p = clamp(raw)
        val lr = 0.2126f; val lg = 0.7152f; val lb = 0.0722f
        val s = p.saturation
        val sat = arrayOf(
            floatArrayOf(lr * (1 - s) + s, lg * (1 - s), lb * (1 - s)),
            floatArrayOf(lr * (1 - s), lg * (1 - s) + s, lb * (1 - s)),
            floatArrayOf(lr * (1 - s), lg * (1 - s), lb * (1 - s) + s)
        )
        val gain = floatArrayOf(p.red, p.green, p.blue)
        val m = FloatArray(16)
        for (col in 0..2) for (row in 0..2) m[col * 4 + row] = p.contrast * gain[row] * sat[row][col]
        val t = 0.5f * (1f - p.contrast)
        m[12] = t; m[13] = t; m[14] = t; m[15] = 1f
        return m
    }

    /** Perintah `service call SurfaceFlinger 1015`. Angka SELALU bertitik desimal (Locale.US), bukan koma. */
    fun applyCommand(p: ColorParams): String {
        val m = matrix(p)
        return "service call SurfaceFlinger 1015 i32 1 " + m.joinToString(" ") { "f " + String.format(Locale.US, "%.4f", it) }
    }

    const val RESET_COMMAND = "service call SurfaceFlinger 1015 i32 0"

    /** True bila kata pertama balasan parcel = 0 (sukses); null bila keluaran tidak dikenali. */
    fun serviceOk(out: String): Boolean? {
        if (out.contains("does not exist", true) || out.contains("not found", true)) return false
        val m = Regex("Parcel\\(\\s*(?:0x[0-9a-fA-F]+:\\s*)?([0-9a-fA-F]{8})").find(out) ?: return null
        return m.groupValues[1].toLong(16) == 0L
    }
}
