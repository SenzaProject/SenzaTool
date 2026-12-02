package com.senzaproject.senzatools.license

import android.app.Application
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.senzaproject.senzatools.BuildConfig
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Logika murni lisensi (tanpa Android, bisa diuji di JVM).
 *
 * Kunci lisensi = "SP1-" + base64url(tanda tangan ECDSA P-256 / SHA-256 dari pesan "SENZATOOLS-PRO|<ID perangkat>").
 * Kunci privat hanya ada pada pengembang; aplikasi hanya memegang kunci publik (X.509, base64), jadi pengecekan offline.
 */
object LicenseCheck {
    const val PREFIX = "SP1-"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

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

    fun message(deviceId: String): ByteArray = "SENZATOOLS-PRO|${normalizeId(deviceId)}".toByteArray(Charsets.UTF_8)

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

    fun verify(publicKeyB64: String, deviceId: String, license: String): Boolean {
        return try {
            val key = license.filter { !it.isWhitespace() }
            if (!key.startsWith(PREFIX)) return false
            val sig = Base64.getUrlDecoder().decode(key.removePrefix(PREFIX))
            val s = Signature.getInstance("SHA256withECDSA")
            s.initVerify(parsePublic(publicKeyB64))
            s.update(message(deviceId))
            s.verify(sig)
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * Status lisensi aplikasi. Edisi Reguler tidak pernah terbuka; edisi Pro terbuka bila kunci tersimpan valid
 * untuk perangkat ini (dicek ulang tiap aplikasi dibuka).
 */
object License {
    val isProBuild: Boolean get() = BuildConfig.IS_PRO
    val keyConfigured: Boolean get() = LicenseCheck.publicKeyValid(BuildConfig.LICENSE_PUBLIC_KEY)

    var unlocked by mutableStateOf(false)
        private set

    private var prefs: SharedPreferences? = null
    private var deviceId: String = ""

    fun init(app: Application) {
        prefs = app.getSharedPreferences("senza_license", 0)
        val aid = try {
            Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Throwable) {
            null
        }
        deviceId = LicenseCheck.deviceIdFrom(aid?.takeIf { it.isNotBlank() } ?: "unknown")
        val saved = prefs?.getString("key", null)
        unlocked = isProBuild && saved != null && LicenseCheck.verify(BuildConfig.LICENSE_PUBLIC_KEY, deviceId, saved)
    }

    fun deviceIdPretty(): String = LicenseCheck.pretty(deviceId)

    /** Periksa [key]; bila valid untuk perangkat ini, simpan dan buka fitur Pro. */
    fun activate(key: String): Boolean {
        if (!isProBuild) return false
        val clean = key.filter { !it.isWhitespace() }
        if (!LicenseCheck.verify(BuildConfig.LICENSE_PUBLIC_KEY, deviceId, clean)) return false
        prefs?.edit()?.putString("key", clean)?.apply()
        unlocked = true
        return true
    }
}
