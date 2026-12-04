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
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.HotspotFixEngine
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HotspotFixTab(s: ServiceLocator) {
    val e = s.hotspotFix
    val g = LocalGlass.current
    val scope = rememberCoroutineScope()
    val rootOk = s.access.isRootVerified

    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Int?>(null) }
    var left by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    var msgOk by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    LaunchedEffect(rootOk) {
        if (rootOk) saved = withContext(Dispatchers.IO) { e.savedRules().size }
    }

    GlassCard(strong = true) {
        Heading("Fix Hotspot")
        if (!rootOk) Caption("Butuh akses root. Izinkan di root manager, lalu tekan Minta izin root di Tools → Akses.", color = g.warn)
        saved?.let { if (it > 0) StatusPill("$it aturan terpasang", g.good) }
        if (left > 0) Body("Nyalakan hotspot sekarang… ${left}s", color = g.warn)
        GlassButton(if (busy) "Memproses…" else "Fix Hotspot", { confirm = true }, Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy)
        if ((saved ?: 0) > 0) {
            GlassButton("Hapus Fix Hotspot", { confirmRemove = true }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        }
        msg?.let { Body(it, color = if (msgOk) g.good else g.bad) }
    }

    if (confirm) {
        ConfirmDialog(
            "Fix Hotspot",
            "SELinux dibuat Permissive selama ${HotspotFixEngine.WINDOW_S} detik. Nyalakan hotspot saat hitung mundur berjalan, lalu SELinux kembali Enforcing otomatis.",
            confirmText = "Mulai",
            onConfirm = {
                confirm = false
                scope.launch {
                    busy = true; msg = null
                    val st = withContext(Dispatchers.IO) { e.start() }
                    if (!st.ok) {
                        msg = st.message; msgOk = false; busy = false
                        return@launch
                    }
                    var finished = false
                    try {
                        for (i in HotspotFixEngine.WINDOW_S downTo 1) { left = i; delay(1000) }
                        left = 0
                        val r = withContext(Dispatchers.IO) { e.finish(st.wasEnforcing) }
                        finished = true
                        msg = r.message; msgOk = r.ok
                        saved = withContext(Dispatchers.IO) { e.savedRules().size }
                    } finally {
                        left = 0
                        if (!finished) withContext(NonCancellable + Dispatchers.IO) { e.restore(st.wasEnforcing) }
                        busy = false
                    }
                }
            },
            onDismiss = { confirm = false }
        )
    }

    if (confirmRemove) {
        ConfirmDialog(
            "Hapus Fix Hotspot?",
            "Aturan tersimpan dan skrip boot dihapus. Hotspot bisa kembali mati di SELinux Enforcing setelah restart.",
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
