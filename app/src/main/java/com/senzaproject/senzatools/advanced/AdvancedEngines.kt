package com.senzaproject.senzatools.advanced

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.senzaproject.senzatools.platform.AccessManager
import com.senzaproject.senzatools.platform.root.Booster
import com.senzaproject.senzatools.utils.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

/**
 * Mesin menu Advanced. Semua perintah root disusun dari nilai yang divalidasi (bukan teks bebas), dicatat di log,
 * dan hasilnya dibaca ulang/diperiksa: kegagalan dilaporkan apa adanya, bukan dianggap berhasil.
 */
data class AdvRes(val ok: Boolean, val message: String)

private const val NEED_ROOT = "Butuh akses root yang sudah diverifikasi."

// ============================================================================ DRAM

class DramTuner(ctx: Context, private val access: AccessManager) {
    private val prefs = ctx.getSharedPreferences("senza_dram", Context.MODE_PRIVATE)

    companion object {
        private const val DIR = "/data/adb/senza_dram"
        private const val SCAN = "for d in /sys/class/devfreq/*; do [ -d \"\$d\" ] || continue; n=\$(basename \"\$d\"); " +
            "case \"\$n\" in *dvfsrc*|*ddr*|*dram*|*dmc*|*memlat*|*llcc*|*emi*|*cpubw*) ;; *) continue;; esac; " +
            "echo \"D|\$n|\$(cat \$d/cur_freq 2>/dev/null)|\$(cat \$d/min_freq 2>/dev/null)|\$(cat \$d/max_freq 2>/dev/null)|" +
            "\$(cat \$d/available_frequencies 2>/dev/null)|\$(cat \$d/governor 2>/dev/null)|\$(cat \$d/available_governors 2>/dev/null)\"; done"
    }

    var bootOn: Boolean
        get() = prefs.getBoolean("boot_on", false)
        private set(v) { prefs.edit().putBoolean("boot_on", v).apply() }

    /** Dibaca tanpa log (dipanggil berkala). Root bila sudah diverifikasi, selain itu coba sebagai aplikasi biasa. */
    suspend fun scan(): List<DevfreqNode> = withContext(Dispatchers.IO) {
        val args = if (access.isRootVerified) listOf("su", "-c", SCAN) else listOf("sh", "-c", SCAN)
        DevfreqParse.parse(Sys.execute(args, 6_000).output)
    }

    /** Properti yang namanya mengandung ddr/dram: hanya yang benar-benar ada di perangkat. */
    fun dramProps(): List<Pair<String, String>> =
        Sys.props().filter { (k, v) -> v.isNotBlank() && (k.contains("ddr", true) || k.contains("dram", true)) }.toList().sortedBy { it.first }.take(8)

    fun origOf(name: String): Pair<Long, Long>? = prefs.getString("orig_$name", null)?.split('|')?.let {
        val a = it.getOrNull(0)?.toLongOrNull(); val b = it.getOrNull(1)?.toLongOrNull()
        if (a != null && b != null) a to b else null
    }

    private suspend fun writeBoot() {
        val lines = prefs.all.filterKeys { it.startsWith("lock_") }.mapNotNull { (k, v) ->
            val name = k.removePrefix("lock_")
            val p = (v as? String)?.split('|') ?: return@mapNotNull null
            val mn = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val mx = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            if (!DevfreqParse.NAME.matches(name)) null
            else "d=/sys/class/devfreq/$name; echo $mx > \$d/max_freq; echo $mn > \$d/min_freq; echo $mx > \$d/max_freq"
        }
        if (!bootOn || lines.isEmpty()) {
            access.runRootEdit("rm -rf $DIR", "hapus skrip boot DRAM")
            return
        }
        val body = "sleep 5\n" + lines.joinToString("\n")
        access.runRootEdit(
            "mkdir -p $DIR && cat > $DIR/boot.sh <<'SENZA_DRAM_EOF'\n#!/system/bin/sh\n$body\nSENZA_DRAM_EOF\nchmod 700 $DIR/boot.sh",
            "simpan skrip boot DRAM"
        )
    }

    suspend fun apply(name: String, min: Long, max: Long, boot: Boolean): AdvRes = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext AdvRes(false, NEED_ROOT)
        val before = scan().firstOrNull { it.name == name } ?: return@withContext AdvRes(false, "Node $name tidak ditemukan.")
        val script = try { DevfreqParse.applyScript(before, min, max) } catch (e: IllegalArgumentException) {
            return@withContext AdvRes(false, e.message ?: "Nilai tidak valid.")
        }
        if (!prefs.contains("orig_$name") && before.min != null && before.max != null) {
            prefs.edit().putString("orig_$name", "${before.min}|${before.max}").apply()
        }
        access.runRootEdit(script, "DRAM $name ${DevfreqParse.label(min)}..${DevfreqParse.label(max)}")
        val after = scan().firstOrNull { it.name == name }
        if (!DevfreqParse.verify(after, min, max)) {
            return@withContext AdvRes(false, "Kernel tidak menerima batas ini. Terbaca: min ${after?.min?.let { DevfreqParse.label(it) } ?: "?"}, " +
                "maks ${after?.max?.let { DevfreqParse.label(it) } ?: "?"}. Driver DVFS vendor bisa mengunci node ini.")
        }
        prefs.edit().putString("lock_$name", "$min|$max").apply()
        bootOn = boot
        writeBoot()
        AdvRes(true, "Terkunci: ${DevfreqParse.label(min)} – ${DevfreqParse.label(max)}" + if (boot) ". Diterapkan otomatis tiap boot." else ". Kembali ke bawaan setelah restart.")
    }

    suspend fun restore(name: String): AdvRes = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext AdvRes(false, NEED_ROOT)
        val o = origOf(name) ?: return@withContext AdvRes(false, "Nilai bawaan belum tercatat. Restart HP untuk kembali ke bawaan.")
        access.runRootEdit(DevfreqParse.restoreScript(name, o.first, o.second), "DRAM $name kembali ke bawaan")
        prefs.edit().remove("lock_$name").apply()
        writeBoot()
        val after = scan().firstOrNull { it.name == name }
        if (DevfreqParse.verify(after, o.first, o.second)) AdvRes(true, "Dikembalikan: ${DevfreqParse.label(o.first)} – ${DevfreqParse.label(o.second)}.")
        else AdvRes(false, "Perintah selesai tapi nilai belum sesuai. Restart HP untuk kembali ke bawaan.")
    }
}

// ============================================================================ RAM idle

class IdleRam(ctx: Context, private val access: AccessManager) {
    private val prefs = ctx.getSharedPreferences("senza_idleram", Context.MODE_PRIVATE)

    var baselineKb: Long
        get() = prefs.getLong("idle_used_kb", 0L)
        private set(v) { prefs.edit().putLong("idle_used_kb", v).putLong("idle_at", System.currentTimeMillis()).apply() }
    val baselineAt: Long get() = prefs.getLong("idle_at", 0L)

    fun readMem(): MemInfo? = Sys.readText("/proc/meminfo")?.let { MemInfo.parse(it) }

    /** Butuh root (tanpa root `ps` hanya melihat proses sendiri). Tanpa log karena dipanggil berkala. */
    suspend fun topProcs(n: Int): List<ProcMem>? = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext null
        val r = Sys.execute(listOf("su", "-c", "ps -A -o RSS,NAME"), 6_000)
        if (!r.ok) null else PsParse.topByRss(r.output, n)
    }

    /** Bersihkan RAM (root) lalu ukur. [record] = simpan hasilnya sebagai RAM idle. */
    suspend fun trim(record: Boolean): AdvRes {
        val before = withContext(Dispatchers.IO) { readMem() } ?: return AdvRes(false, "Data RAM tidak terbaca.")
        if (access.isRootVerified) {
            access.runRootEdit(
                "am kill-all 2>/dev/null; sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null; echo 1 > /proc/sys/vm/compact_memory 2>/dev/null; true",
                "RAM idle: bersihkan", 60_000
            )
            delay(3000)
        } else if (!record) return AdvRes(false, NEED_ROOT)
        val after = withContext(Dispatchers.IO) { readMem() } ?: return AdvRes(false, "Data RAM tidak terbaca.")
        if (record) baselineKb = after.usedKb
        val d = (after.availKb - before.availKb) / 1024
        return AdvRes(true, "RAM kosong ${before.availKb / 1024} MB -> ${after.availKb / 1024} MB (${if (d >= 0) "+" else ""}$d MB)." +
            (if (record) " RAM idle tercatat: ${after.usedKb / 1024} MB terpakai." else "") +
            (if (!access.isRootVerified) " Tanpa root tidak ada yang dibersihkan; nilai ini hanya pengukuran." else ""))
    }
}

// ============================================================================ Grafis Unreal Engine

class UnrealGfx(private val ctx: Context, private val access: AccessManager) {
    data class Game(val pkg: String, val label: String)

    companion object {
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        private val SAFE_PATH = Regex("^/[A-Za-z0-9_./-]+$")
        private const val SECTION = "SystemSettings"
    }

    private fun isUnreal(ai: ApplicationInfo): Boolean {
        val paths = listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList().orEmpty())
        for (p in paths) {
            try {
                ZipFile(p).use { z ->
                    val e = z.entries()
                    while (e.hasMoreElements()) {
                        val n = e.nextElement().name
                        if (n.endsWith("/libUE4.so") || n.endsWith("/libUnreal.so") || n.endsWith("/libUE5.so")) return true
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return false
    }

    /** Aplikasi berikon peluncur yang APK-nya memuat pustaka Unreal Engine (diperiksa dari isi APK, bukan dari nama). */
    suspend fun listGames(): List<Game> = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(q, 0).mapNotNull { ri ->
            val ai = ri.activityInfo.applicationInfo
            if (ai.packageName == ctx.packageName || !isUnreal(ai)) null else Game(ai.packageName, ri.loadLabel(pm).toString())
        }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    private suspend fun configDir(pkg: String): String? {
        val r = access.runRootEdit(
            "find /storage/emulated/0/Android/data/$pkg -maxdepth 8 -type d -path '*/Saved/Config/Android' 2>/dev/null | head -n 1",
            "cari folder konfigurasi Unreal"
        )
        return r.output.lines().map { it.trim() }.firstOrNull { SAFE_PATH.matches(it) }
    }

    suspend fun apply(pkg: String, preset: UePreset, fps: Int?, lock: Boolean): AdvRes = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext AdvRes(false, NEED_ROOT)
        if (!PKG.matches(pkg)) return@withContext AdvRes(false, "Pilih game dulu.")
        if (fps != null && fps !in 20..240) return@withContext AdvRes(false, "FPS tidak valid.")
        val dir = configDir(pkg) ?: return@withContext AdvRes(false, "Folder konfigurasi belum ada. Jalankan game sekali sampai masuk menu, lalu coba lagi.")
        val file = "$dir/Engine.ini"
        val exists = access.runRootEdit("[ -f '$file' ] && echo Y || echo N", "cek Engine.ini").output.trim().endsWith("Y")
        val orig = if (exists) access.runRootEdit("cat '$file' 2>/dev/null", "baca Engine.ini").output else ""
        val settings = preset.settings + (if (fps != null) listOf("t.MaxFPS" to fps.toString()) else emptyList())
        val text = try { IniMerge.apply(orig, SECTION, settings) } catch (e: IllegalArgumentException) {
            return@withContext AdvRes(false, e.message ?: "Nilai tidak valid.")
        }
        val backup = if (exists) "[ -f '$file.senza_bak' ] || cp -p '$file' '$file.senza_bak'" else "touch '$file.senza_none'"
        val tmp = File(ctx.cacheDir, "senza_ue.tmp")
        tmp.writeText(text)
        val cmd = "$backup; chmod 644 '$file' 2>/dev/null; cat '${tmp.absolutePath}' > '$file'" +
            (if (!exists) "; chown \$(stat -c %u:%g '$dir') '$file'" else "") +
            (if (lock) "; chmod 444 '$file'" else "")
        val r = access.runRootEdit(cmd, "terapkan grafis Unreal $pkg ${preset.label}")
        tmp.delete()
        val back = access.runRootEdit("cat '$file' 2>/dev/null", "verifikasi Engine.ini").output
        if (!r.ok || !IniMerge.contains(back, SECTION, settings)) return@withContext AdvRes(false, "Gagal menulis Engine.ini (isi terbaca tidak sesuai).")
        var note = ""
        if (lock) {
            val mode = access.runRootEdit("stat -c %a '$file'", "cek izin Engine.ini").output.trim()
            note = if (mode == "444") " File dikunci (read-only)." else " Penyimpanan ini tidak mendukung kunci file (izin $mode); game bisa menimpa file."
        }
        AdvRes(true, "${preset.label} diterapkan ke Engine.ini${fps?.let { ", batas $it FPS" } ?: ""}. Tutup game sepenuhnya lalu buka lagi. " +
            "Game yang tidak membaca Engine.ini mengabaikannya.$note")
    }

    suspend fun restore(pkg: String): AdvRes = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext AdvRes(false, NEED_ROOT)
        if (!PKG.matches(pkg)) return@withContext AdvRes(false, "Pilih game dulu.")
        val dir = configDir(pkg) ?: return@withContext AdvRes(false, "Folder konfigurasi tidak ditemukan.")
        val f = "$dir/Engine.ini"
        val hasBak = access.runRootEdit("[ -f '$f.senza_bak' ] && echo Y || echo N", "cek cadangan").output.trim().endsWith("Y")
        val hasNone = access.runRootEdit("[ -f '$f.senza_none' ] && echo Y || echo N", "cek penanda").output.trim().endsWith("Y")
        when {
            hasBak -> {
                val r = access.runRootEdit("chmod 644 '$f' 2>/dev/null; cat '$f.senza_bak' > '$f' && rm -f '$f.senza_bak'", "pulihkan Engine.ini")
                if (r.ok) AdvRes(true, "Engine.ini asli dipulihkan.") else AdvRes(false, "Gagal memulihkan: ${r.output.trim().take(100)}")
            }
            hasNone -> {
                val r = access.runRootEdit("chmod 644 '$f' 2>/dev/null; rm -f '$f' '$f.senza_none'", "hapus Engine.ini buatan Senza")
                if (r.ok) AdvRes(true, "Engine.ini buatan Senza dihapus (game kembali ke bawaan).") else AdvRes(false, "Gagal: ${r.output.trim().take(100)}")
            }
            else -> AdvRes(false, "Tidak ada cadangan Senza untuk game ini; tidak ada yang diubah.")
        }
    }
}

// ============================================================================ Color grading

class ColorGrading(ctx: Context, private val access: AccessManager) {
    private val prefs = ctx.getSharedPreferences("senza_color", Context.MODE_PRIVATE)

    companion object { private const val DIR = "/data/adb/senza_color" }

    var bootOn: Boolean
        get() = prefs.getBoolean("boot_on", false)
        private set(v) { prefs.edit().putBoolean("boot_on", v).apply() }

    fun saved(): ColorParams = ColorParams(
        prefs.getFloat("sat", 1f), prefs.getFloat("con", 1f), prefs.getFloat("r", 1f), prefs.getFloat("g", 1f), prefs.getFloat("b", 1f)
    )

    private fun save(p: ColorParams) {
        prefs.edit().putFloat("sat", p.saturation).putFloat("con", p.contrast).putFloat("r", p.red).putFloat("g", p.green).putFloat("b", p.blue).apply()
    }

    suspend fun apply(raw: ColorParams, boot: Boolean): AdvRes = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext AdvRes(false, NEED_ROOT)
        val p = ColorGrade.clamp(raw)
        val r = access.runRootEdit(ColorGrade.applyCommand(p), "color grading")
        val ok = ColorGrade.serviceOk(r.output)
        if (!r.ok || ok != true) {
            return@withContext AdvRes(false, "SurfaceFlinger tidak menerima matriks warna" +
                (if (ok == null) " (balasan tidak dikenali)" else "") +
                ". Android versi baru dapat membatasi perintah ini. Balasan: ${r.output.trim().replace('\n', ' ').take(100)}")
        }
        save(p)
        bootOn = boot
        if (boot && !p.isNeutral()) {
            access.runRootEdit(
                "mkdir -p $DIR && cat > $DIR/boot.sh <<'SENZA_COLOR_EOF'\n#!/system/bin/sh\nsleep 8\n${ColorGrade.applyCommand(p)}\nSENZA_COLOR_EOF\nchmod 700 $DIR/boot.sh",
                "simpan skrip boot color grading"
            )
        } else access.runRootEdit("rm -rf $DIR", "hapus skrip boot color grading")
        AdvRes(true, "Matriks warna diterima SurfaceFlinger." + if (boot && !p.isNeutral()) " Diterapkan otomatis tiap boot." else " Kembali normal setelah restart.")
    }

    suspend fun reset(): AdvRes = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext AdvRes(false, NEED_ROOT)
        val r = access.runRootEdit(ColorGrade.RESET_COMMAND, "reset color grading")
        access.runRootEdit("rm -rf $DIR", "hapus skrip boot color grading")
        bootOn = false
        save(ColorParams())
        if (ColorGrade.serviceOk(r.output) == true) AdvRes(true, "Warna dikembalikan ke normal.")
        else AdvRes(false, "Reset dikirim tetapi balasan tidak dikenali: ${r.output.trim().replace('\n', ' ').take(100)}")
    }
}

// ============================================================================ Game Fokus

class GameFocus(private val booster: Booster, private val access: AccessManager) {
    val on: Boolean get() = booster.gameModeOn
    val pkg: String get() = booster.gamePkg

    private fun keepOf(s: String) = s.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** Aplikasi pihak ketiga yang prosesnya sedang berjalan; tanpa root, semua aplikasi pihak ketiga. */
    suspend fun candidates(): List<Booster.AppItem> = withContext(Dispatchers.IO) {
        val apps = booster.listApps().filter { !it.system }
        if (!access.isRootVerified) return@withContext apps
        val ps = Sys.execute(listOf("su", "-c", "ps -A -o NAME"), 6_000)
        if (!ps.ok) return@withContext apps
        val run = PsParse.runningPackages(ps.output, apps.map { it.pkg }.toSet())
        apps.filter { it.pkg in run }
    }

    suspend fun enable(pkg: String, hard: Boolean): AdvRes {
        val before = booster.readMem()
        val r = booster.enterGameMode(pkg, keepOf(booster.keepList), hard)
        if (!r.ok) return AdvRes(false, r.message)
        access.runRootEdit("sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null; echo 1 > /proc/sys/vm/compact_memory 2>/dev/null; true", "game fokus: kosongkan cache", 30_000)
        delay(1500)
        val after = booster.readMem()
        val ram = if (before != null && after != null) " RAM kosong ${before.availMb} -> ${after.availMb} MB." else ""
        return AdvRes(true, r.message + ram)
    }

    suspend fun disable(): AdvRes = booster.exitGameMode().let { AdvRes(it.ok, it.message) }
}
