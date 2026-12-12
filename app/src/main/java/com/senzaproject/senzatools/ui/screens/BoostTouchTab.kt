package com.senzaproject.senzatools.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.advanced.BoostTouchLogic
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.BoostTouchEngine
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Boost Touch: paksa sampling rate sentuh hingga 480 Hz (sebesar yang diterima driver), lalu ukur hasilnya. */
@Composable
fun BoostTouchTab(s: ServiceLocator) {
    val g = LocalGlass.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val e = s.boostTouch
    val rootOk = s.access.isRootVerified
    val hot50 = remember {
        listOf(Build.MODEL, Build.DEVICE, Build.PRODUCT).joinToString(" ").contains(Regex("X6882|HOT ?50", RegexOption.IGNORE_CASE))
    }

    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<BoostTouchEngine.Status?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var msgOk by remember { mutableStateOf(true) }
    var confirmOff by remember { mutableStateOf(false) }

    fun refresh() { scope.launch { status = withContext(Dispatchers.IO) { e.status() } } }
    LaunchedEffect(rootOk) { if (rootOk) status = withContext(Dispatchers.IO) { e.status() } }

    GlassCard(strong = true) {
        Heading("Boost Touch")
        Caption("Increases screen touch sensitivity up to 480Hz.")
        if (hot50) StatusPill("Infinix HOT 50 terdeteksi", g.good)
        if (!rootOk) Caption("Butuh akses root. Izinkan di root manager, lalu tekan Minta izin root di Tools → Akses.", color = g.warn)
        val st = status
        if (st?.enabled == true) {
            StatusPill(if (st.guardOn) "Aktif (penjaga berjalan)" else "Terpasang (penjaga belum jalan)", if (st.guardOn) g.good else g.warn)
        }
        GlassButton(
            if (busy) "Memproses…" else if (st?.enabled == true) "Terapkan ulang" else "Aktifkan Boost Touch",
            {
                scope.launch {
                    busy = true; msg = null
                    val r = withContext(Dispatchers.IO) { e.enable() }
                    msg = r.message; msgOk = r.ok
                    status = withContext(Dispatchers.IO) { e.status() }
                    busy = false
                }
            },
            Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy
        )
        if (st?.enabled == true) GlassButton("Matikan dan kembalikan", { confirmOff = true }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        msg?.let { Body(it, color = if (msgOk) g.good else g.warn) }
    }

    val rows = status?.nodes.orEmpty()
    if (rows.isNotEmpty()) GlassCard {
        Heading("Node yang diatur")
        rows.forEach { r ->
            KeyValue(r.node.path.substringAfterLast('/'), "awal ${r.node.orig} → ${r.node.value} (kini ${r.current.ifBlank { "?" }})")
        }
        Caption("Nilai \"kini\" dibaca langsung dari driver. Ini bukti driver menyimpan nilainya, bukan laju yang sebenarnya; ukur di bawah.")
    }

    GlassCard {
        Heading("Laporan node")
        Caption("Bila tidak ada node yang cocok, salin laporan ini dan kirim ke pengembang supaya nama node driver sentuh perangkatmu ditambahkan.")
        var busyR by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busyR) "Mengambil…" else "Salin laporan", {
                scope.launch {
                    busyR = true
                    val t = withContext(Dispatchers.IO) { e.report() }
                    copyText(ctx, "boost_touch_report", t.takeLast(100_000))
                    msg = "Laporan disalin (${t.length} karakter)."; msgOk = true
                    busyR = false
                }
            }, Modifier.weight(1f), enabled = rootOk && !busyR && !busy)
        }
    }

    SamplingTab()

    if (confirmOff) ConfirmDialog(
        "Matikan Boost Touch?", "Nilai awal semua node dikembalikan dan penjaga dihentikan.", "Matikan",
        onConfirm = {
            confirmOff = false
            scope.launch {
                busy = true
                val r = withContext(Dispatchers.IO) { e.disable() }
                msg = r.message; msgOk = r.ok
                status = withContext(Dispatchers.IO) { e.status() }
                busy = false
            }
        },
        onDismiss = { confirmOff = false }
    )
}
