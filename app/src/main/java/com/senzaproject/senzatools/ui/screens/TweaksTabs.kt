package com.senzaproject.senzatools.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.Booster
import com.senzaproject.senzatools.platform.root.BrightnessFixEngine
import com.senzaproject.senzatools.platform.root.HibernationEngine
import com.senzaproject.senzatools.platform.root.ThermalTuner
import com.senzaproject.senzatools.platform.root.ToolkitService
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Tab Toolkit: Rotasi (Disable Tap Rotation), Thermal, Hibernation, Brightness Fix.

@Composable
private fun rootNow(s: ServiceLocator): Boolean {
    val st by s.access.state.collectAsState()
    return st.let { s.access.isRootVerified }
}

@Composable
private fun NeedRootNote(ok: Boolean) {
    if (!ok) Caption("Fitur ini butuh akses root. Izinkan di root manager, lalu tekan Minta izin root di Tools → Akses.", color = LocalGlass.current.warn)
}

// ============================================================================== Disable Tap Rotation

@Composable
fun RotationTab(s: ServiceLocator) {
    val r = s.rotation
    val scope = rememberCoroutineScope()
    val g = LocalGlass.current
    val rootOk = rootNow(s)
    var disabled by remember { mutableStateOf(r.isDisabled()) }
    var boot by remember { mutableStateOf(if (r.isDisabled()) r.bootOn else true) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    GlassCard(strong = true) {
        Heading("Disable Tap Rotation")
        Body("Mematikan tombol kecil \"ketuk untuk memutar layar\" yang muncul di bilah navigasi saat putar-otomatis mati dan HP dimiringkan. Putar-otomatis sendiri tidak diubah.", dim = true)
        NeedRootNote(rootOk)
        StatusPill(if (disabled) "Tombol rotasi DIMATIKAN" else "Tombol rotasi aktif (bawaan)", if (disabled) g.good else g.textDim)
    }
    GlassCard {
        Chip(if (boot) "Pasang ulang saat boot: AKTIF" else "Pasang ulang saat boot: NONAKTIF", boot) { boot = !boot }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busy) "Menerapkan…" else "Nonaktifkan", {
                scope.launch {
                    busy = true; msg = null
                    msg = r.setDisabled(true, boot).message
                    disabled = r.isDisabled(); busy = false
                }
            }, Modifier.weight(1f), primary = true, enabled = rootOk && !busy)
            GlassButton("Kembalikan bawaan", {
                scope.launch {
                    busy = true; msg = null
                    msg = r.setDisabled(false, false).message
                    disabled = r.isDisabled(); busy = false
                }
            }, Modifier.weight(1f), enabled = rootOk && !busy)
        }
        msg?.let { Body(it) }
        Caption("Memakai pengaturan Settings.Secure show_rotation_suggestions. Beberapa ROM mengembalikan nilainya sendiri; aktifkan Pasang ulang saat boot agar tetap mati.")
    }
}

// ============================================================================== Disable Thermal Throttling

@Composable
fun ThermalTab(s: ServiceLocator) {
    val t = s.thermal
    val scope = rememberCoroutineScope()
    val g = LocalGlass.current
    val rootOk = rootNow(s)
    var st by remember { mutableStateOf<ThermalTuner.Status?>(null) }
    var batIdx by remember { mutableStateOf(ThermalTuner.BAT_LIMITS.indexOf(t.batLimit).coerceAtLeast(0)) }
    var socIdx by remember { mutableStateOf(ThermalTuner.SOC_LIMITS.indexOf(t.socLimit).coerceAtLeast(0)) }
    var boot by remember { mutableStateOf(t.bootOn) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }

    LaunchedEffect(rootOk) { while (true) { st = t.read(); delay(6000) } }

    val cur = st
    GlassCard(strong = true) {
        Heading("Disable Thermal Throttling")
        NeedRootNote(rootOk)
        if (cur == null) Spinner("Membaca status…")
        else {
            StatusPill(if (cur.on) "Throttling DIMATIKAN" else "Thermal normal (bawaan)", if (cur.on) g.warn else g.good)
            KeyValue("Penjaga suhu", if (cur.guard) "Aktif" else "Mati")
            KeyValue("Suhu baterai", cur.batC?.let { "%.1f °C".format(it) } ?: "tidak terbaca")
            KeyValue("Suhu SoC tertinggi", cur.socC?.let { "$it °C" } ?: if (cur.on) "tidak terbaca" else "terbaca setelah diaktifkan")
            if (cur.on) KeyValue("Dimatikan", "${cur.services} layanan, ${cur.zones} zona, ${cur.knobs} node")
            cur.trippedAt?.let {
                val whenText = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(it * 1000))
                Caption("Penjaga mengembalikan thermal otomatis pada $whenText karena suhu melewati batas.", color = g.warn)
            }
        }
    }

    GlassCard {
        Heading("Batas penjaga")
        Caption("Thermal dikembalikan otomatis bila suhu baterai melewati batas ini")
        ChipRow(ThermalTuner.BAT_LIMITS.map { "$it °C" }, batIdx) { batIdx = it }
        Caption("atau suhu SoC (CPU/GPU) melewati batas ini")
        ChipRow(ThermalTuner.SOC_LIMITS.map { "$it °C" }, socIdx) { socIdx = it }
        Chip(if (boot) "Terapkan saat boot: AKTIF" else "Terapkan saat boot: NONAKTIF", boot) { boot = !boot }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busy) "Memproses…" else "Matikan throttling", { confirm = true }, Modifier.weight(1f), danger = true, enabled = rootOk && !busy)
            GlassButton("Kembalikan", {
                scope.launch { busy = true; msg = null; msg = t.restore().message; st = t.read(); boot = t.bootOn; busy = false }
            }, Modifier.weight(1f), primary = true, enabled = rootOk && !busy)
        }
        msg?.let { Body(it) }
        Caption("Peringatan: tanpa throttling, SoC dan baterai bisa jauh lebih panas. Suhu tinggi terus-menerus memperpendek umur baterai dan bisa merusak perangkat. Zona baterai, charger, USB, PMIC, modem, dan sensor kulit sengaja tidak disentuh, dan proteksi perangkat keras tetap bekerja. Bila HP bermasalah saat boot, hapus folder /data/adb/senza_thermal lewat recovery atau ADB.")
    }

    if (confirm) ConfirmDialog(
        "Matikan thermal throttling?",
        "Performa tidak akan diturunkan saat panas, tapi perangkat bisa menjadi sangat panas.\n\n" +
            "Penjaga mengembalikan thermal otomatis bila baterai mencapai ${ThermalTuner.BAT_LIMITS[batIdx]} °C atau SoC ${ThermalTuner.SOC_LIMITS[socIdx]} °C. " +
            "Itu pengaman tambahan, bukan jaminan.\n\n" + (if (boot) "Akan diterapkan ulang tiap boot." else "Kembali normal setelah restart."),
        confirmText = "Matikan",
        danger = true,
        onConfirm = {
            confirm = false
            scope.launch {
                busy = true; msg = null
                msg = t.disable(ThermalTuner.BAT_LIMITS[batIdx], ThermalTuner.SOC_LIMITS[socIdx], boot).message
                st = t.read(); busy = false
            }
        },
        onDismiss = { confirm = false }
    )
}

// ============================================================================== Hibernation

@Composable
fun HibernationTab(s: ServiceLocator) {
    val h = s.hibernation
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = LocalGlass.current
    val rootOk = rootNow(s)

    var apps by remember { mutableStateOf<List<Booster.AppItem>>(emptyList()) }
    var filter by remember { mutableStateOf("") }
    var white by remember { mutableStateOf(h.whitelist) }
    var on by remember { mutableStateOf(h.enabled) }
    var delayIdx by remember { mutableStateOf(HibernationEngine.DELAYS.indexOf(h.delaySec).coerceAtLeast(0)) }
    var aggr by remember { mutableStateOf(h.aggressive) }
    var doze by remember { mutableStateOf(h.forceDoze) }
    var dirty by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { s.booster.listApps() } }

    GlassCard(strong = true) {
        Heading("Hibernation")
        NeedRootNote(rootOk)
        if (on) StatusPill("AKTIF — ${white.size} aplikasi di Whitelist", g.good)
        Caption("Masukkan ke Whitelist: jam alarm, aplikasi pesan (WhatsApp, Telegram), VPN, pemutar musik, dan aplikasi lain yang notifikasinya tetap kamu butuhkan.", color = g.warn)
    }

    GlassCard {
        Heading("1. Whitelist")
        GlassTextField(filter, { filter = it }, "Cari aplikasi (nama atau paket)")
        val q = filter.trim()
        val shown = apps.filter { !it.system || (aggr && !HibernationEngine.isCore(it.pkg)) }
            .filter { q.isEmpty() || it.label.contains(q, true) || it.pkg.contains(q, true) }
            .sortedByDescending { it.pkg in white }
            .take(if (q.isEmpty()) 12 else 20)
        if (apps.isEmpty()) Spinner("Memuat daftar aplikasi…")
        shown.forEach { a ->
            val inW = a.pkg in white
            GlassCard(strong = inW, padding = 10.dp, onClick = {
                white = if (inW) white - a.pkg else white + a.pkg
                h.whitelist = white
                if (h.enabled) dirty = true
            }) {
                Body((if (inW) "✓ " else "") + a.label)
                Caption(a.pkg)
            }
        }
        Caption("Ketuk aplikasi untuk menambah atau mengeluarkan dari Whitelist. Whitelist: ${white.size} aplikasi.")
    }

    GlassCard {
        Heading("2. Cakupan dan Doze")
        ChipRow(listOf("Standar", "Agresif"), if (aggr) 1 else 0) {
            aggr = it == 1
            h.aggressive = aggr
            if (h.enabled) dirty = true
        }
        Caption(
            if (aggr) "Agresif: aplikasi pihak ketiga, aplikasi sistem yang sudah diperbarui (Chrome, YouTube, Google), dan aplikasi bawaan berikon (browser/toko vendor, dll). Layanan inti sistem, telepon, jam/alarm, keyboard, dan launcher tidak pernah disentuh."
            else "Standar: hanya aplikasi pihak ketiga dan aplikasi sistem yang sudah diperbarui."
        )
        ChipRow(listOf("Doze paksa: Aktif", "Doze paksa: Mati"), if (doze) 0 else 1) {
            doze = it == 0
            h.forceDoze = doze
        }
        Caption("Doze paksa memasukkan HP ke mode tidur dalam begitu layar mati, jadi sistem dan aplikasi lain berhenti berjalan di latar belakang. Aplikasi di Whitelist dikecualikan. Selama layar mati, sapuan diulang tiap ${HibernationEngine.RESWEEP_MIN} menit untuk menghentikan aplikasi yang dihidupkan lagi.")
    }

    GlassCard {
        Heading("3. Jeda setelah layar mati")
        ChipRow(HibernationEngine.DELAYS.map { if (it == 0) "Langsung" else if (it < 60) "$it detik" else "${it / 60} menit" }, delayIdx) {
            delayIdx = it
            h.delaySec = HibernationEngine.DELAYS[it]
        }
        Caption("Jeda mencegah aplikasi dihentikan bila layar hanya mati sebentar.")
    }

    GlassCard {
        Heading("4. Aktifkan")
        if (!on) {
            GlassButton(if (busy) "Menerapkan… (bisa puluhan detik)" else "Aktifkan Hibernation", { confirm = true },
                Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy)
        } else {
            if (dirty) GlassButton(if (busy) "Menerapkan…" else "Terapkan perubahan", {
                scope.launch {
                    busy = true; msg = null
                    msg = h.sync().message
                    dirty = false; busy = false
                }
            }, Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy)
            GlassButton(if (busy) "Memproses…" else "Matikan & pulihkan aplikasi", {
                scope.launch {
                    busy = true; msg = null
                    msg = h.disable().message
                    on = h.enabled
                    ToolkitService.refresh(ctx, s)
                    busy = false
                }
            }, Modifier.fillMaxWidth(), danger = true, enabled = rootOk && !busy)
        }
        GlassButton("Uji: hentikan aplikasi sekarang", {
            scope.launch { busy = true; msg = h.sweepNow().message; busy = false }
        }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        msg?.let { Body(it) }
        Caption("Layanan kecil berjalan di latar belakang untuk memantau layar mati (ada notifikasi senyap dari Senza Tools; di Android 13+ izinkan notifikasi bila ingin melihatnya). Launcher, keyboard, aplikasi telepon dan SMS bawaan, serta Senza Tools tidak pernah dihentikan. Matikan Hibernation untuk memulihkan notifikasi.")
    }

    if (confirm) ConfirmDialog(
        "Aktifkan Hibernation?",
        "Aplikasi di luar Whitelist (pihak ketiga, dan bila mode Agresif: aplikasi bawaan berikon serta aplikasi sistem yang diperbarui) akan dilarang jalan di latar belakang dan dihentikan tiap layar mati; HP juga dipaksa masuk Doze. " +
            "Notifikasi dari aplikasi itu tidak akan muncul sampai kamu membukanya lagi.\n\n" +
            "Pastikan jam alarm, pesan, dan VPN sudah ada di Whitelist (${white.size} aplikasi sekarang).",
        confirmText = "Aktifkan",
        onConfirm = {
            confirm = false
            scope.launch {
                busy = true; msg = null
                val r = h.enable()
                msg = r.message
                on = h.enabled
                dirty = false
                ToolkitService.refresh(ctx, s)
                busy = false
            }
        },
        onDismiss = { confirm = false }
    )
}

// ============================================================================== Brightness Fix

@Composable
fun BrightnessFixTab(s: ServiceLocator) {
    val b = s.brightness
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = LocalGlass.current
    val rootOk = rootNow(s)
    var diag by remember { mutableStateOf(b.diag()) }
    var lux by remember { mutableStateOf<Float?>(null) }
    var on by remember { mutableStateOf(b.enabled) }
    var curve by remember { mutableStateOf(b.curveIdx) }
    var minI by remember { mutableStateOf(b.minIdx) }
    var maxI by remember { mutableStateOf(b.maxIdx) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { while (true) { diag = b.diag(); delay(2000) } }
    LaunchedEffect(Unit) { b.luxFlow().collect { lux = it } }

    GlassCard(strong = true) {
        Heading("Brightness Fix")
        if (on) StatusPill("AKTIF", g.good)
        KeyValue("Sensor cahaya", diag.sensorName ?: "tidak ditemukan")
        KeyValue("Cahaya sekarang", lux?.let { "%.0f lux".format(it) } ?: "—")
        KeyValue("Adaptif bawaan ROM", when (diag.frameworkAuto) { true -> "tersedia di konfigurasi"; false -> "TIDAK tersedia di konfigurasi ROM"; null -> "tidak diketahui" })
        KeyValue("Mode kecerahan sistem", when (diag.autoMode) { true -> "Otomatis"; false -> "Manual"; null -> "tidak terbaca" })
        KeyValue("Izin ubah pengaturan sistem", if (diag.canWrite) "Diberikan" else "Belum")
        if (diag.sensorName == null) Caption("Tanpa sensor cahaya yang terbaca aplikasi, fitur ini tidak bisa jalan.", color = g.warn)
    }

    GlassCard {
        Heading("Pengaturan")
        Caption("Kurva (seberapa terang di ruangan)")
        ChipRow(BrightnessFixEngine.CURVES.map { it.first }, curve) { curve = it; b.curveIdx = it }
        Caption("Kecerahan minimum (0–255)")
        ChipRow(BrightnessFixEngine.MINS.map { it.toString() }, minI) { minI = it; b.minIdx = it }
        Caption("Kecerahan maksimum (0–255)")
        ChipRow(BrightnessFixEngine.MAXS.map { it.toString() }, maxI) { maxI = it; b.maxIdx = it }
        if (!diag.canWrite) {
            GlassButton("Beri izin ubah pengaturan sistem", {
                scope.launch {
                    busy = true; msg = null
                    val ok = if (rootOk) b.grantWithRoot() else false
                    diag = b.diag()
                    if (!ok && !diag.canWrite) {
                        try {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            msg = "Aktifkan izin untuk Senza Tools, lalu kembali ke sini."
                        } catch (_: Throwable) {
                            msg = "Halaman izin tidak bisa dibuka. Beri izin lewat Pengaturan → Aplikasi → Senza Tools."
                        }
                    }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), enabled = !busy)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busy) "Memproses…" else "Aktifkan", {
                scope.launch {
                    busy = true; msg = null
                    val r = b.enable()
                    msg = r.message
                    on = b.enabled
                    ToolkitService.refresh(ctx, s)
                    diag = b.diag()
                    busy = false
                }
            }, Modifier.weight(1f), primary = true, enabled = !busy && !on)
            GlassButton("Matikan", {
                b.disable()
                on = false
                ToolkitService.refresh(ctx, s)
                msg = "Brightness Fix dimatikan. Mode kecerahan sistem dikembalikan."
            }, Modifier.weight(1f), enabled = !busy && on)
        }
        msg?.let { Body(it) }
        Caption("Selama aktif, tombol Kecerahan adaptif bawaan ROM tidak dipakai (fitur ini yang mengatur). Menggeser slider kecerahan tetap bisa: selisihnya diingat sebagai penyesuaian. Sensor hanya dibaca saat layar menyala, jadi hemat baterai. Layanan kecil berjalan di latar belakang (notifikasi senyap dari Senza Tools).")
    }
}
