package com.senzaproject.senzatools.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.LocalContext
import com.senzaproject.senzatools.BuildConfig

/** Buka chat WhatsApp SenzaProject dengan teks awal. */
fun openWhatsApp(ctx: Context, text: String) {
    try {
        val uri = Uri.parse("https://wa.me/${BuildConfig.WHATSAPP_NUMBER}?text=${Uri.encode(text)}")
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Throwable) {
    }
}

/** Pengganti isi fitur yang dikunci di edisi Reguler. */
@Composable
fun ProLockedCard(feature: String) {
    val ctx = LocalContext.current
    GlassCard(strong = true) {
        Heading("Fitur Pro")
        Body("$feature hanya tersedia di Senza Tools Pro. Pesan lewat WhatsApp untuk mendapatkan APK Pro dan kunci lisensinya.", dim = true)
        GlassButton(
            "Pesan Pro lewat WhatsApp",
            { openWhatsApp(ctx, "Halo SenzaProject, saya mau beli Senza Tools Pro (fitur: $feature).") },
            Modifier.fillMaxWidth(), primary = true
        )
    }
}
