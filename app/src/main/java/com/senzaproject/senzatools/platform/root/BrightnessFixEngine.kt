package com.senzaproject.senzatools.platform.root

import android.content.Context
import android.content.res.Resources
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import com.senzaproject.senzatools.data.OperationLog
import com.senzaproject.senzatools.utils.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/** Kurva lux -> kecerahan (0..255). Murni matematika, tanpa Android, supaya bisa diuji. */
object BrightnessCurve {
    const val MAX_LUX = 20000f

    /** Di bawah ini dianggap gelap total (ruangan tanpa lampu): kecerahan jatuh ke minimum. */
    const val DARK_LUX = 3f

    /** Skala logaritmik (mata menilai cahaya secara logaritmik), dibentuk gamma: makin besar gamma makin redup di ruangan. */
    fun map(lux: Float, minB: Int, maxB: Int, gamma: Float): Int {
        val l = (lux - DARK_LUX).coerceAtLeast(0f)
        val x = (ln(1f + l) / ln(1f + (MAX_LUX - DARK_LUX))).coerceIn(0f, 1f)
        return (minB + (maxB - minB) * x.pow(gamma)).roundToInt().coerceIn(minB, maxB)
    }
}

/**
 * Brightness Fix: kecerahan adaptif buatan sendiri untuk ROM yang adaptive brightness bawaannya tidak jalan
 * padahal sensor cahaya normal (kurva bawaan ROM hilang atau salah). Membaca sensor cahaya, memetakan ke kecerahan lewat
 * [BrightnessCurve], menghaluskan perubahan, dan menulis Settings.System screen_brightness (butuh izin "Ubah pengaturan sistem",
 * yang bisa diberikan lewat root). Sensor hanya dibaca saat layar menyala. Bila pengguna menggeser slider, selisihnya diingat
 * sebagai penyesuaian, seperti adaptive brightness asli. Mode kecerahan bawaan sistem diset manual selama fitur aktif dan
 * dikembalikan saat dimatikan. Semua metode runtime dipanggil dari main thread ([ToolkitService]).
 */
class BrightnessFixEngine(private val ctx: Context, private val log: OperationLog) {

    data class Res(val ok: Boolean, val message: String)
    data class Diag(val sensorName: String?, val frameworkAuto: Boolean?, val autoMode: Boolean?, val canWrite: Boolean)

    companion object {
        val CURVES = listOf("Hemat" to 2.0f, "Normal" to 1.6f, "Terang" to 1.25f)
        val MINS = listOf(1, 5, 15, 30)
        val MAXS = listOf(180, 220, 255)
    }

    private val prefs = ctx.getSharedPreferences("senza_brightness", Context.MODE_PRIVATE)
    private val cr = ctx.contentResolver
    private val sm: SensorManager? = ctx.getSystemService(SensorManager::class.java)
    private val light: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val main = Handler(Looper.getMainLooper())

    var enabled: Boolean
        get() = prefs.getBoolean("on", false)
        private set(v) { prefs.edit().putBoolean("on", v).apply() }
    var curveIdx: Int
        get() = prefs.getInt("curve", 1).coerceIn(0, CURVES.lastIndex)
        set(v) { prefs.edit().putInt("curve", v.coerceIn(0, CURVES.lastIndex)).apply() }
    var minIdx: Int
        get() = prefs.getInt("min2", 0).coerceIn(0, MINS.lastIndex)
        set(v) { prefs.edit().putInt("min2", v.coerceIn(0, MINS.lastIndex)).apply() }
    var maxIdx: Int
        get() = prefs.getInt("max", 2).coerceIn(0, MAXS.lastIndex)
        set(v) { prefs.edit().putInt("max", v.coerceIn(0, MAXS.lastIndex)).apply() }

    private val minB get() = min(MINS[minIdx], MAXS[maxIdx] - 1)
    private val maxB get() = MAXS[maxIdx]

    // ------------------------------------------------------------------ Status & izin

    fun canWrite(): Boolean = Settings.System.canWrite(ctx)

    fun diag(): Diag {
        val fw = try {
            val id = Resources.getSystem().getIdentifier("config_automatic_brightness_available", "bool", "android")
            if (id != 0) Resources.getSystem().getBoolean(id) else null
        } catch (_: Throwable) {
            null
        }
        val mode = try {
            Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        } catch (_: Throwable) {
            null
        }
        return Diag(light?.name, fw, mode, canWrite())
    }

    /** Pembacaan lux langsung untuk UI (sensor aktif selama dikoleksi). */
    fun luxFlow(): Flow<Float> = callbackFlow {
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { trySend(e.values[0]) }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        if (light != null) sm?.registerListener(l, light, SensorManager.SENSOR_DELAY_NORMAL)
        awaitClose { sm?.unregisterListener(l) }
    }

    /** Beri izin "Ubah pengaturan sistem" lewat root (appops WRITE_SETTINGS). */
    suspend fun grantWithRoot(): Boolean = withContext(Dispatchers.IO) {
        val r = Sys.execute(listOf("su", "-c", "cmd appops set ${ctx.packageName} WRITE_SETTINGS allow"), 15_000)
        log.add("ROOT", "brightness fix: beri izin WRITE_SETTINGS", if (r.ok) "ok" else "exit=${r.exitCode}")
        canWrite()
    }

    suspend fun enable(): Res = withContext(Dispatchers.IO) {
        if (light == null) return@withContext Res(false, "Perangkat ini tidak punya sensor cahaya yang terbaca aplikasi.")
        if (!canWrite()) grantWithRoot()
        if (!canWrite()) return@withContext Res(false, "Izin \"Ubah pengaturan sistem\" belum diberikan. Tekan Beri izin, aktifkan untuk Senza Tools, lalu ulangi.")
        enabled = true
        Res(true, "Brightness Fix aktif. Kecerahan kini mengikuti sensor cahaya.")
    }

    fun disable() {
        enabled = false
        main.post { stop() }
    }

    // ------------------------------------------------------------------ Mesin (main thread)

    private var running = false
    private var screenOn = true
    private var listening = false
    private var fresh = true
    private var settling = false
    private var tickPending = false
    private var targetLux = 50f
    private var smoothLux = 50f
    private var offset = 0
    private var lastWritten = -1

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            targetLux = e.values[0].coerceAtLeast(0f)
            if (fresh) { smoothLux = targetLux; fresh = false }
            schedule(0)
        }
        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
    }

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            if (!running) return
            val auto = try { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) } catch (_: Throwable) { 0 }
            if (auto != 0) {
                // Kecerahan adaptif bawaan dinyalakan lagi: fitur ini yang memegang kendali, kembalikan ke manual.
                try { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) } catch (_: Throwable) {}
                return
            }
            val v = readBrightness() ?: return
            if (v == lastWritten) return
            // Pengguna menggeser slider: ingat selisihnya terhadap kurva sebagai penyesuaian.
            offset = (v - BrightnessCurve.map(smoothLux, minB, maxB, CURVES[curveIdx].second)).coerceIn(-100, 100)
            lastWritten = v
        }
    }

    private val tickRun = Runnable { tickPending = false; tick() }

    private fun schedule(delayMs: Long) {
        if (tickPending) return
        tickPending = true
        main.postDelayed(tickRun, delayMs)
    }

    private fun readBrightness(): Int? = try {
        Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS)
    } catch (_: Throwable) {
        null
    }

    private fun writeBrightness(v: Int): Boolean = try {
        lastWritten = v
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v.coerceIn(1, 255))
        true
    } catch (_: Throwable) {
        false
    }

    private fun tick() {
        if (!running || !screenOn) return
        smoothLux += (targetLux - smoothLux) * 0.18f
        if (abs(targetLux - smoothLux) < 0.5f) smoothLux = targetLux
        val want = (BrightnessCurve.map(smoothLux, minB, maxB, CURVES[curveIdx].second) + offset).coerceIn(minB, maxB)
        val cur = if (lastWritten >= 0) lastWritten else (readBrightness() ?: want)
        val diff = want - cur
        if (abs(diff) >= max(2, cur / 20)) settling = true
        if (settling) {
            val step = max(1, abs(diff) / 6)
            val next = cur + diff.sign * min(step, abs(diff))
            if (!writeBrightness(next)) {
                log.add("NORMAL", "brightness fix: gagal menulis kecerahan (izin dicabut?)", "gagal")
                stop()
                return
            }
            if (next == want) settling = false
        }
        if (settling || smoothLux != targetLux) schedule(70)
    }

    private fun listen() {
        if (listening || light == null) return
        fresh = true
        listening = sm?.registerListener(listener, light, SensorManager.SENSOR_DELAY_NORMAL, main) == true
    }

    private fun unlisten() {
        if (listening) sm?.unregisterListener(listener)
        listening = false
        main.removeCallbacks(tickRun)
        tickPending = false
    }

    fun start() {
        if (running) return
        if (light == null || !canWrite()) {
            log.add("NORMAL", "brightness fix: tidak bisa mulai (sensor atau izin tidak ada)", "gagal")
            return
        }
        try {
            if (!prefs.contains("prev_mode")) {
                prefs.edit().putInt("prev_mode", Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)).apply()
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
            cr.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, observer)
            cr.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false, observer)
        } catch (t: Throwable) {
            log.add("NORMAL", "brightness fix: gagal mulai", t.message ?: "error")
            return
        }
        running = true
        offset = 0
        settling = false
        lastWritten = readBrightness() ?: -1
        screenOn = ctx.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (screenOn) listen()
    }

    /** Hentikan dan kembalikan mode kecerahan bawaan. Aman dipanggil berulang. */
    fun stop() {
        if (running) {
            running = false
            unlisten()
            try { cr.unregisterContentObserver(observer) } catch (_: Throwable) {}
        }
        if (prefs.contains("prev_mode")) {
            val prev = prefs.getInt("prev_mode", 0)
            prefs.edit().remove("prev_mode").apply()
            try { if (canWrite()) Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, prev) } catch (_: Throwable) {}
        }
    }

    fun onScreenOn() {
        screenOn = true
        if (running) listen()
    }

    fun onScreenOff() {
        screenOn = false
        unlisten()
    }
}
