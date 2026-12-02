package com.senzaproject.senzatools.license

import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.ToolkitService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saat langganan Pro habis: matikan fitur Pro yang berjalan sendiri (layanan latar dan skrip saat boot) supaya
 * aplikasi benar-benar kembali seperti Reguler. Dijalankan sekali; bila root belum tersedia, dicoba lagi nanti.
 */
object ProRevoker {
    suspend fun revoke(s: ServiceLocator) = withContext(Dispatchers.IO) {
        val p = s.app.getSharedPreferences("senza_license", 0)
        if (p.getBoolean("revoked", false)) return@withContext
        try { s.hibernation.disable() } catch (_: Throwable) {}
        try { s.brightness.disable() } catch (_: Throwable) {}
        try { ToolkitService.refresh(s.app, s) } catch (_: Throwable) {}
        if (!s.access.isRootVerified) return@withContext
        try { s.thermal.restore() } catch (_: Throwable) {}
        try { s.kernel.disableBoot() } catch (_: Throwable) {}
        try { s.zram.removeBoot() } catch (_: Throwable) {}
        try {
            s.access.runRootEdit("rm -f /data/adb/senza_toolkit/rotation.sh /data/adb/senza_color/boot.sh", "cabut skrip boot Pro")
        } catch (_: Throwable) {}
        p.edit().putBoolean("revoked", true).apply()
    }
}
