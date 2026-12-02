package com.senzaproject.senzatools.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.license.ActivateResult
import com.senzaproject.senzatools.license.License
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass

/** Layar pertama edisi Pro: tampilkan ID perangkat dan terima kunci lisensi dari SenzaProject. */
@Composable
fun ActivationScreen() {
    val ctx = LocalContext.current
    val g = LocalGlass.current
    var key by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val id = License.deviceIdPretty()

    GlassBackground {
        ScreenScaffold("Aktivasi Pro", "Masukkan kunci lisensi dari SenzaProject") {
            GlassCard(strong = true) {
                Heading("ID perangkat")
                Mono(id, size = 18)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("Salin ID", { copyText(ctx, "ID perangkat", id); msg = "ID disalin." }, Modifier.weight(1f))
                    GlassButton(
                        "Kirim lewat WhatsApp",
                        { openWhatsApp(ctx, "Halo SenzaProject, saya mau aktivasi Senza Tools Pro. ID perangkat: $id") },
                        Modifier.weight(1f), primary = true
                    )
                }
                Caption("Kirim ID ini ke SenzaProject. Kunci lisensi hanya berlaku untuk perangkat ini dan untuk masa langganan yang kamu beli (1, 6, atau 12 bulan).")
            }
            GlassCard {
                Heading("Kunci lisensi")
                GlassTextField(key, { key = it; msg = null }, "Tempel kunci di sini", singleLine = false, mono = true, minLines = 3)
                GlassButton("Aktifkan", {
                    msg = when (License.activate(key)) {
                        ActivateResult.OK -> "Lisensi valid. Pro aktif."
                        ActivateResult.EXPIRED -> "Kunci ini sudah kedaluwarsa. Minta kunci baru ke SenzaProject."
                        ActivateResult.NOT_NEWER -> "Kunci ini tidak memperpanjang masa aktif."
                        ActivateResult.INVALID -> "Kunci tidak valid untuk perangkat ini. Periksa apakah kunci tersalin utuh."
                    }
                }, Modifier.fillMaxWidth(), primary = true, enabled = key.isNotBlank())
                msg?.let { Body(it) }
                if (!License.keyConfigured) Caption("Build ini belum memiliki kunci publik yang valid (khusus pengembang: isi app/license_public_key.txt).", color = g.warn)
            }
        }
    }
}
