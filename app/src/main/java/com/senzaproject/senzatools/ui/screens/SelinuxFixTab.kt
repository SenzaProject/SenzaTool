package com.senzaproject.senzatools.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.SelinuxFixEngine
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HotspotFixTab(s: ServiceLocator) = SelinuxFixTab(s, s.hotspotFix, "Fix Hotspot", "Fix Hotspot", "Nyalakan hotspot sekarang…")

@Composable
fun NfcFixTab(s: ServiceLocator) = SelinuxFixTab(s, s.nfcFix, "Fix NFC", "Fix NFC di Rom Enforcing", "Nyalakan NFC sekarang…")

/** Layar bersama untuk perbaikan SELinux per fitur: satu tombol, hitung mundur, lalu aturan dipasang. */
@Composable
fun SelinuxFixTab(s: ServiceLocator, e: SelinuxFixEngine, title: String, desc: String, prompt: String) {
    val g = LocalGlass.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootOk = s.access.isRootVerified

    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Int?>(null) }
    var left by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    var msgOk by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf<Boolean?>(null) }   // null = tutup; true = mode kuat
    var confirmRemove by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("") }

    LaunchedEffect(rootOk) {
        if (rootOk) saved = withContext(Dispatchers.IO) { e.savedRules().size }
    }

    GlassCard(strong = true) {
        Heading(title)
        Caption(desc)
        if (!rootOk) Caption("Butuh akses root. Izinkan di root manager, lalu tekan Minta izin root di Tools → Akses.", color = g.warn)
        saved?.let { if (it > 0) StatusPill("$it aturan terpasang", g.good) }
        if (left > 0) Body("$prompt ${left}s", color = g.warn)
        GlassButton(if (busy) "Memproses…" else title, { confirm = false }, Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy)
        if ((saved ?: 0) > 0) {
            GlassButton("$title (kuat)", { confirm = true }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        }
        if ((saved ?: 0) > 0) {
            GlassButton("Hapus $title", { confirmRemove = true }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        }
        msg?.let { Body(it, color = if (msgOk) g.good else g.bad) }
    }

    if (report.isNotBlank()) {
        GlassCard {
            Caption("Laporan")
            Mono(report.trim(), size = 10)
            GlassButton("Salin laporan", { copyText(ctx, "laporan ${e.spec.id}", report) }, Modifier.fillMaxWidth())
        }
    }

    confirm?.let { strong ->
        ConfirmDialog(
            if (strong) "$title (kuat)" else title,
            "SELinux dibuat Permissive selama ${SelinuxFixEngine.WINDOW_S} detik, lalu kembali Enforcing otomatis. Gunakan fiturnya saat hitung mundur berjalan." +
                if (strong) " Mode kuat juga menjadikan layanan terkait permissive dan memakai semua denial selama jendela; keamanan sedikit turun." else "",
            confirmText = "Mulai",
            onConfirm = {
                confirm = null
                scope.launch {
                    busy = true; msg = null
                    val st = withContext(Dispatchers.IO) { e.start() }
                    if (!st.ok) {
                        msg = st.message; msgOk = false; busy = false; report = e.report
                        return@launch
                    }
                    var finished = false
                    try {
                        for (i in SelinuxFixEngine.WINDOW_S downTo 1) { left = i; delay(1000) }
                        left = 0
                        val r = withContext(Dispatchers.IO) { e.finish(st.wasEnforcing, strong) }
                        finished = true
                        msg = r.message; msgOk = r.ok
                        saved = withContext(Dispatchers.IO) { e.savedRules().size }
                        report = e.report
                    } finally {
                        left = 0
                        if (!finished) withContext(NonCancellable + Dispatchers.IO) { e.restore(st.wasEnforcing) }
                        busy = false
                    }
                }
            },
            onDismiss = { confirm = null }
        )
    }

    if (confirmRemove) {
        ConfirmDialog(
            "Hapus $title?",
            "Aturan tersimpan dan skrip boot dihapus. Fitur bisa kembali mati di SELinux Enforcing setelah restart.",
            confirmText = "Hapus",
            danger = true,
            onConfirm = {
                confirmRemove = false
                scope.launch {
                    busy = true
                    val r = withContext(Dispatchers.IO) { e.remove() }
                    msg = r.message; msgOk = r.ok
                    saved = withContext(Dispatchers.IO) { e.savedRules().size }
                    busy = false
                }
            },
            onDismiss = { confirmRemove = false }
        )
    }
}
