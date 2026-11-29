package com.senzaproject.senzatools.platform.root

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.senzaproject.senzatools.platform.AccessManager
import com.senzaproject.senzatools.utils.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Disable Thermal Throttling (lewat root), dengan penjaga suhu.
 *
 * Yang dilakukan (semua dicatat dulu supaya bisa dikembalikan persis): menghentikan layanan thermal yang sedang berjalan
 * (thermal-engine, thermald, mi_thermald, HAL thermal), mematikan mode zona thermal CPU/GPU/SoC, mematikan msm_thermal bila ada,
 * dan menimpa status thermal framework ke "none". Zona baterai, charger, USB, PMIC, modem, memori, dan sensor kulit tidak disentuh.
 *
 * Penjaga (assets/senza_thermal.sh mode guard) mengembalikan semuanya sendiri bila suhu baterai atau SoC melewati batas.
 * Ini bukan pengganti proteksi perangkat keras: pemakaian tanpa throttling tetap menaikkan suhu dan memperpendek umur baterai.
 */
class ThermalTuner(private val ctx: Context, private val access: AccessManager, private val daemon: ToolkitDaemon) {

    data class Status(
        val on: Boolean,
        val guard: Boolean,
        val trippedAt: Long?,
        val services: Int,
        val zones: Int,
        val knobs: Int,
        val batC: Double?,
        val socC: Int?
    )

    data class Res(val ok: Boolean, val message: String)

    companion object {
        const val DIR = "/data/adb/senza_thermal"
        private const val SCRIPT = "$DIR/thermal.sh"
        val BAT_LIMITS = listOf(44, 46, 48)
        val SOC_LIMITS = listOf(85, 90, 95)
    }

    private val prefs = ctx.getSharedPreferences("senza_thermal", Context.MODE_PRIVATE)

    var batLimit: Int
        get() = prefs.getInt("bat", 46)
        private set(v) { prefs.edit().putInt("bat", v).apply() }
    var socLimit: Int
        get() = prefs.getInt("soc", 90)
        private set(v) { prefs.edit().putInt("soc", v).apply() }
    var bootOn: Boolean
        get() = prefs.getBoolean("boot_on", false)
        private set(v) { prefs.edit().putBoolean("boot_on", v).apply() }

    /** Dibaca watchdog ([ToolkitDaemon]): true selama thermal sengaja dimatikan dan perlu dijaga. */
    private var active: Boolean
        get() = prefs.getBoolean("active", false)
        set(v) { prefs.edit().putBoolean("active", v).apply() }

    private fun batteryTempC(): Double? {
        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return st?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.let { it / 10.0 }
    }

    private fun buildScript(): String {
        val tpl = ctx.assets.open("senza_thermal.sh").bufferedReader().use { it.readText() }
        return tpl.replace("#BATLIM#", (batLimit * 10).toString()).replace("#SOCLIM#", socLimit.toString())
    }

    /** Dibaca langsung lewat su tanpa dicatat di log (aman dipanggil berkala). */
    suspend fun read(): Status = withContext(Dispatchers.IO) {
        val m = HashMap<String, String>()
        if (access.isRootVerified) {
            val r = Sys.execute(listOf("su", "-c", "[ -f '$SCRIPT' ] && sh '$SCRIPT' status"), 8_000)
            r.output.lines().forEach { l ->
                val i = l.indexOf('=')
                if (i > 0) m[l.substring(0, i).trim()] = l.substring(i + 1).trim()
            }
        }
        if (access.isRootVerified && m["STATE"] != "ON" && active) active = false
        Status(
            on = m["STATE"] == "ON",
            guard = m["GUARD"] == "ON",
            trippedAt = m["TRIPPED"]?.toLongOrNull(),
            services = m["SVC"]?.toIntOrNull() ?: 0,
            zones = m["ZONE"]?.toIntOrNull() ?: 0,
            knobs = m["KNOB"]?.toIntOrNull() ?: 0,
            batC = batteryTempC(),
            socC = m["SOC"]?.toIntOrNull()?.takeIf { it > 0 }
        )
    }

    suspend fun disable(bat: Int, soc: Int, boot: Boolean): Res = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext Res(false, "Butuh akses root yang sudah diverifikasi.")
        if (bat !in 40..55 || soc !in 70..105) return@withContext Res(false, "Batas suhu tidak valid.")
        batLimit = bat; socLimit = soc
        val tmp = File(ctx.cacheDir, "senza_thermal.sh.tmp")
        tmp.writeText(buildScript())
        val r = access.runRootEdit(
            "mkdir -p '$DIR' && cat '${tmp.absolutePath}' > '$SCRIPT' && chmod 700 '$SCRIPT' && sh '$SCRIPT' disable",
            "nonaktifkan thermal throttling", 30_000
        )
        tmp.delete()
        if (!r.ok) {
            return@withContext if (r.output.contains("PANAS")) Res(false, "Suhu perangkat sudah di atas batas penjaga. Dinginkan dulu, lalu coba lagi.")
            else Res(false, "Gagal: ${r.output.trim().take(120)}")
        }
        access.runRootEdit("sh '$SCRIPT' guardd", "jalankan penjaga suhu")
        active = true
        daemon.sync()
        if (boot) writeBoot() else removeBoot()
        bootOn = boot
        val st = read()
        val n = st.services + st.zones + st.knobs
        when {
            !st.on -> Res(false, "Perintah selesai tapi status belum aktif.")
            n == 0 -> Res(true, "Aktif, tapi tidak ada layanan atau zona thermal yang bisa dimatikan di perangkat ini. Hanya status thermal framework yang diabaikan, jadi efeknya kecil.")
            else -> Res(true, "Thermal throttling dimatikan: ${st.services} layanan, ${st.zones} zona, ${st.knobs} node. Penjaga aktif (baterai ${bat}°C / SoC ${soc}°C).")
        }
    }

    suspend fun restore(): Res = withContext(Dispatchers.IO) {
        if (!access.isRootVerified) return@withContext Res(false, "Butuh akses root yang sudah diverifikasi.")
        access.runRootEdit("[ -f '$SCRIPT' ] && sh '$SCRIPT' restore; true", "kembalikan thermal ke bawaan", 30_000)
        removeBoot()
        bootOn = false
        active = false
        daemon.sync()
        val st = read()
        if (!st.on) Res(true, "Thermal dikembalikan ke bawaan.") else Res(false, "Pemulihan belum selesai. Restart HP untuk memastikan thermal kembali normal.")
    }

    private suspend fun writeBoot() {
        val cmd = "cat > $DIR/boot.sh <<'SENZA_THERMAL_EOF'\n#!/system/bin/sh\n" +
            "( sleep 25; sh '$SCRIPT' disable; sh '$SCRIPT' guardd ) >/dev/null 2>&1 </dev/null &\n" +
            "SENZA_THERMAL_EOF\nchmod 700 $DIR/boot.sh"
        access.runRootEdit(cmd, "simpan skrip boot thermal")
    }

    private suspend fun removeBoot() {
        access.runRootEdit("rm -f $DIR/boot.sh", "hapus skrip boot thermal")
    }
}
