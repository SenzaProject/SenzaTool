package com.senzaproject.senzatools.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.license.ActivateResult
import com.senzaproject.senzatools.license.License
import com.senzaproject.senzatools.license.LicenseCheck
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass

/** Status langganan Pro, tempat memasukkan kunci perpanjangan, dan tombol perpanjang lewat WhatsApp. */
@Composable
fun LicenseCard() {
    val ctx = LocalContext.current
    val g = LocalGlass.current
    var key by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val id = License.deviceIdPretty()
    val day = License.expiryDay
    val left = if (day != null) License.daysLeft() else null

    GlassCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Heading("Lisensi Pro")
            StatusPill(if (License.unlocked) "Aktif" else "Berakhir", if (License.unlocked) g.good else g.bad)
        }
        if (day != null && left != null) {
            KeyValue("Berlaku sampai", LicenseCheck.formatDay(day))
            KeyValue("Sisa", if (left > 0) "$left hari" else "Habis")
            if (left in 1..7) Caption("Masa aktif hampir habis. Perpanjang lewat WhatsApp sebelum berakhir.", color = g.warn)
            if (left <= 0) Caption("Langganan berakhir. Aplikasi berjalan seperti edisi Reguler sampai kamu memasukkan kunci baru.", color = g.warn)
        }
        KeyValue("ID perangkat", id)
        GlassTextField(key, { key = it; msg = null }, "Kunci perpanjangan", singleLine = false, mono = true, minLines = 2)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Aktifkan kunci", {
                msg = when (License.activate(key)) {
                    ActivateResult.OK -> { key = ""; "Lisensi diperbarui. Pro aktif sampai ${LicenseCheck.formatDay(License.expiryDay ?: 0L)}." }
                    ActivateResult.EXPIRED -> "Kunci ini sudah kedaluwarsa."
                    ActivateResult.NOT_NEWER -> "Kunci ini tidak memperpanjang masa aktif yang sekarang."
                    ActivateResult.INVALID -> "Kunci tidak valid untuk perangkat ini. Periksa apakah tersalin utuh."
                }
            }, Modifier.weight(1f), primary = true, enabled = key.isNotBlank())
            GlassButton("Perpanjang (WhatsApp)", {
                openWhatsApp(ctx, "Halo SenzaProject, saya mau perpanjang Senza Tools Pro. ID perangkat: $id")
            }, Modifier.weight(1f))
        }
        msg?.let { Body(it) }
    }
}
