package com.senzaproject.senzatools.license

import android.app.Application
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.senzaproject.senzatools.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

/**
 * Logika murni lisensi (tanpa Android, bisa diuji di JVM).
 *
 * Kunci lisensi = "SP2-" + "YYYYMMDD" (hari terakhir berlaku, UTC) + "-" + base64url(tanda tangan ECDSA P-256 / SHA-256
 * dari pesan "SENZATOOLS-PRO|<ID perangkat>|YYYYMMDD"). Kunci privat hanya ada pada pengembang; aplikasi hanya memegang
 * kunci publik (X.509, base64), jadi pengecekan offline dan tanggal kedaluwarsa tidak bisa diubah tanpa merusak tanda tangan.
 */
object LicenseCheck {
    const val PREFIX = "SP2-"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val DAY_MS = 86_400_000L

    /** ID perangkat 16 karakter (80 bit dari SHA-256 ANDROID_ID), tanpa tanda hubung. */
    fun deviceIdFrom(androidId: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest("SENZA-DEVICE|$androidId".toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        var acc = 0
        var bits = 0
        for (i in 0 until 10) {
            acc = (acc shl 8) or (h[i].toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(acc shr (bits - 5)) and 31])
                bits -= 5
            }
            acc = acc and ((1 shl bits) - 1)
        }
        return sb.toString()
    }

    fun pretty(id: String): String = id.chunked(4).joinToString("-")

    fun normalizeId(id: String): String = id.filter { it.isLetterOrDigit() }.uppercase()

    fun message(deviceId: String, expiryYmd: String): ByteArray =
        "SENZATOOLS-PRO|${normalizeId(deviceId)}|$expiryYmd".toByteArray(Charsets.UTF_8)

    private fun parsePublic(publicKeyB64: String) = KeyFactory.getInstance("EC")
        .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64.filter { !it.isWhitespace() })))

    fun publicKeyValid(publicKeyB64: String): Boolean {
        if (publicKeyB64.length < 60) return false
        return try {
            parsePublic(publicKeyB64)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Hari kedaluwarsa (epoch day, UTC) bila tanda tangan sah untuk [deviceId]; selain itu null. */
    fun verify(publicKeyB64: String, deviceId: String, license: String): Long? {
        return try {
            val key = license.filter { !it.isWhitespace() }
            if (!key.startsWith(PREFIX)) return null
            val body = key.removePrefix(PREFIX)
            if (body.length < 10 || body[8] != '-') return null
            val ymd = body.substring(0, 8)
            val day = LocalDate.parse(ymd, DateTimeFormatter.BASIC_ISO_DATE).toEpochDay()
            val sig = Base64.getUrlDecoder().decode(body.substring(9))
            val s = Signature.getInstance("SHA256withECDSA")
            s.initVerify(parsePublic(publicKeyB64))
            s.update(message(deviceId, ymd))
            if (s.verify(sig)) day else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Masih berlaku sampai akhir hari kedaluwarsa (UTC). */
    fun isActive(expiryDay: Long, nowMillis: Long): Boolean = nowMillis < (expiryDay + 1) * DAY_MS

    /** Sisa hari (hari kedaluwarsa dihitung penuh); 0 atau negatif bila sudah habis. */
    fun daysLeft(expiryDay: Long, nowMillis: Long): Long = expiryDay + 1 - nowMillis / DAY_MS

    fun formatDay(day: Long): String =
        LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("id")))
}

enum class ActivateResult { OK, INVALID, EXPIRED, NOT_NEWER }

/**
 * Status lisensi aplikasi. Edisi Reguler tidak pernah terbuka. Edisi Pro terbuka selama kunci tersimpan sah untuk
 * perangkat ini dan belum lewat tanggal berlakunya; setelah itu aplikasi otomatis berperilaku seperti Reguler.
 *
 * Jam: waktu efektif = yang terbesar antara jam perangkat dan waktu terjauh yang pernah terlihat, jadi memundurkan
 * jam tidak memperpanjang lisensi. Bila ada internet, jam server dibaca (header Date HTTPS) sebagai acuan yang sah.
 */
object License {
    val isProBuild: Boolean get() = BuildConfig.IS_PRO
    val keyConfigured: Boolean get() = LicenseCheck.publicKeyValid(BuildConfig.LICENSE_PUBLIC_KEY)

    /** Fitur Pro terbuka sekarang. */
    var unlocked by mutableStateOf(false)
        private set

    /** Hari kedaluwarsa kunci tersimpan yang sah; null bila belum pernah diaktifkan. */
    var expiryDay by mutableStateOf<Long?>(null)
        private set

    /** Pernah aktif tapi masa berlakunya sudah habis. */
    var expired by mutableStateOf(false)
        private set

    private var prefs: SharedPreferences? = null
    private var deviceId: String = ""
    private var lastNetTry = -1L

    fun init(app: Application) {
        prefs = app.getSharedPreferences("senza_license", 0)
        val aid = try {
            Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Throwable) {
            null
        }
        deviceId = LicenseCheck.deviceIdFrom(aid?.takeIf { it.isNotBlank() } ?: "unknown")
        val saved = prefs?.getString("key", null)
        expiryDay = if (isProBuild && saved != null) LicenseCheck.verify(BuildConfig.LICENSE_PUBLIC_KEY, deviceId, saved) else null
        refresh()
    }

    fun deviceIdPretty(): String = LicenseCheck.pretty(deviceId)

    /** Waktu efektif (ms): tidak pernah mundur dari waktu terjauh yang pernah dilihat. */
    fun now(): Long = maxOf(System.currentTimeMillis(), prefs?.getLong("seen", 0L) ?: 0L)

    fun daysLeft(): Long? = expiryDay?.let { LicenseCheck.daysLeft(it, now()) }

    /** Hitung ulang status dari jam saat ini. Murah; dipanggil berkala. */
    fun refresh() {
        val p = prefs ?: return
        val now = now()
        if (now - p.getLong("seen", 0L) > 60_000L) p.edit().putLong("seen", now).apply()
        val d = expiryDay
        val active = isProBuild && d != null && LicenseCheck.isActive(d, now)
        unlocked = active
        expired = isProBuild && d != null && !active
    }

    /** Periksa [key]; bila sah untuk perangkat ini dan memperpanjang masa aktif, simpan dan buka fitur Pro. */
    fun activate(key: String): ActivateResult {
        if (!isProBuild) return ActivateResult.INVALID
        val clean = key.filter { !it.isWhitespace() }
        val day = LicenseCheck.verify(BuildConfig.LICENSE_PUBLIC_KEY, deviceId, clean) ?: return ActivateResult.INVALID
        if (!LicenseCheck.isActive(day, now())) return ActivateResult.EXPIRED
        val cur = expiryDay
        if (cur != null && day <= cur && !expired) return ActivateResult.NOT_NEWER
        prefs?.edit()?.putString("key", clean)?.remove("revoked")?.apply()
        expiryDay = day
        refresh()
        return ActivateResult.OK
    }

    /** Baca jam server lewat HTTPS (hanya edisi Pro, paling sering tiap 30 menit). Hasilnya jadi acuan waktu yang sah. */
    fun syncNetworkTime() {
        if (!isProBuild) return
        val t = SystemClock.elapsedRealtime()
        if (lastNetTry >= 0 && t - lastNetTry < 30 * 60_000L) return
        lastNetTry = t
        Thread {
            try {
                val c = URL("https://www.google.com").openConnection() as HttpURLConnection
                c.requestMethod = "HEAD"
                c.connectTimeout = 6000
                c.readTimeout = 6000
                c.instanceFollowRedirects = false
                val d = c.getHeaderFieldDate("Date", 0L)
                c.disconnect()
                if (d > 1_700_000_000_000L) {
                    prefs?.edit()?.putLong("seen", d)?.apply()
                    refresh()
                }
            } catch (_: Throwable) {
            }
        }.start()
    }
}
