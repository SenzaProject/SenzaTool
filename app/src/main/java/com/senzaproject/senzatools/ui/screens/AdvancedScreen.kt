package com.senzaproject.senzatools.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.advanced.ColorGrade
import com.senzaproject.senzatools.advanced.ColorParams
import com.senzaproject.senzatools.advanced.DevfreqNode
import com.senzaproject.senzatools.advanced.DevfreqParse
import com.senzaproject.senzatools.advanced.MemInfo
import com.senzaproject.senzatools.advanced.ProcMem
import com.senzaproject.senzatools.advanced.TouchRateMeter
import com.senzaproject.senzatools.advanced.UePreset
import com.senzaproject.senzatools.advanced.UnrealGfx
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.Booster
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Menu Advanced (setelah Tools): sampling rate sentuh, RAM idle, DRAM, grafis Unreal Engine, color grading, game fokus. */
@Composable
fun AdvancedScreen(s: ServiceLocator) {
    FeatureHub("Advanced", "Fitur lanjutan, dikelompokkan menurut fungsi", listOf(
        FeatureGroup("Sentuhan", listOf(
            Feature("Boost Touch", Icons.Rounded.Speed) { BoostTouchTab(s) },
            Feature("Sampling Rate", Icons.Rounded.TouchApp) { SamplingTab() }
        )),
        FeatureGroup("Memori", listOf(
            Feature("Idle RAM", Icons.Rounded.CleaningServices) { IdleRamTab(s) },
            Feature("DRAM", Icons.Rounded.Memory) { DramTab(s) }
        )),
        FeatureGroup("Grafis & Warna", listOf(
            Feature("Grafis UE", Icons.Rounded.ViewInAr) { UnrealTab(s) },
            Feature("Color Grading", Icons.Rounded.Palette) { ColorTab(s) }
        )),
        FeatureGroup("Game", listOf(
            Feature("Game Fokus", Icons.Rounded.CenterFocusStrong) { FocusTab(s) }
        ))
    ))
}

@Composable
private fun advRootOk(s: ServiceLocator): Boolean {
    val st by s.access.state.collectAsState()
    return st.let { s.access.isRootVerified }
}

@Composable
private fun AdvNeedRoot(ok: Boolean) {
    if (!ok) Caption("Butuh akses root. Izinkan di root manager, lalu tekan Minta izin root di Tools → Akses.", color = LocalGlass.current.warn)
}

private fun mb(kb: Long) = "${kb / 1024} MB"

// ============================================================================ Sampling rate

private data class RateSnap(val cur: Float = 0f, val peak: Float = 0f, val avg: Float = 0f, val n: Long = 0L)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SamplingTab() {
    val g = LocalGlass.current
    val meter = remember { TouchRateMeter() }
    var snap by remember { mutableStateOf(RateSnap()) }
    val trail = remember { mutableStateListOf<Offset>() }
    val max = TouchRateMeter.MAX_SCALE_HZ

    GlassCard(strong = true) {
        Heading("Test Sampling Rate")
        Caption("Sentuh dan geser jari di kotak di bawah. Skala sampai $max Hz.")
        Heading("${snap.cur.roundToInt()} Hz")
        BarMeter(snap.cur * 100f / max, progress = true)
        KeyValue("Puncak", "${snap.peak.roundToInt()} Hz")
        KeyValue("Rata-rata", "${snap.avg.roundToInt()} Hz")
        KeyValue("Kelas", TouchRateMeter.tier(maxOf(snap.peak, snap.avg)))
        KeyValue("Jumlah sampel", snap.n.toString())
    }

    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(280.dp)
            .clip(shape)
            .background(g.glassFill)
            .border(1.dp, g.borderHi, shape)
            .pointerInput(meter) {
                awaitPointerEventScope {
                    var active: PointerId? = null
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == active } ?: ev.changes.first()
                        if (c.pressed) {
                            if (active != c.id) { active = c.id; meter.startStroke(); trail.clear() }
                            val ts = ArrayList<Long>(c.historical.size + 1)
                            c.historical.forEach { ts.add(it.uptimeMillis); trail.add(it.position) }
                            ts.add(c.uptimeMillis); trail.add(c.position)
                            meter.addSamples(ts)
                            while (trail.size > 300) trail.removeAt(0)
                        } else if (active == c.id) {
                            meter.endStroke(); active = null
                        }
                        snap = RateSnap(meter.currentHz(), meter.peakHz, meter.averageHz(), meter.totalSamples)
                        c.consume()
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (i in 1 until trail.size) drawLine(g.accent, trail[i - 1], trail[i], strokeWidth = 6f, cap = StrokeCap.Round)
        }
        if (trail.isEmpty()) Caption("Area uji sentuhan", Modifier.align(androidx.compose.ui.Alignment.Center))
    }
    GlassButton("Reset hasil", { meter.reset(); snap = RateSnap(); trail.clear() }, Modifier.fillMaxWidth())
    Caption("Yang diukur adalah laju sampel sentuh yang sampai ke aplikasi (sampel historis ikut dihitung). Hasil bisa lebih rendah dari batas panel bila ROM menurunkan laju saat layar tidak sedang digeser cepat. Geser terus selama 1–2 detik untuk hasil stabil.")
}

// ============================================================================ Idle RAM

@Composable
private fun IdleRamTab(s: ServiceLocator) {
    val r = s.idleRam
    val g = LocalGlass.current
    val scope = rememberCoroutineScope()
    val rootOk = advRootOk(s)
    var mem by remember { mutableStateOf<MemInfo?>(null) }
    var procs by remember { mutableStateOf<List<ProcMem>?>(null) }
    var baseline by remember { mutableStateOf(r.baselineKb) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Boolean?>(null) } // true = catat sebagai idle, false = bersihkan saja

    LaunchedEffect(Unit) { while (true) { mem = withContext(Dispatchers.IO) { r.readMem() }; delay(2000) } }
    LaunchedEffect(rootOk) { while (rootOk) { procs = r.topProcs(10); delay(6000) } }

    val m = mem
    GlassCard(strong = true) {
        Heading("Idle RAM")
        if (m == null) Spinner("Membaca RAM…") else {
            KeyValue("Total", mb(m.totalKb))
            KeyValue("Terpakai", "${mb(m.usedKb)} (${m.usedPercent.roundToInt()}%)")
            KeyValue("Tersedia", mb(m.availKb))
            KeyValue("Cache", mb(m.cachedKb + m.buffersKb))
            KeyValue("Swap terpakai", "${mb(m.swapTotalKb - m.swapFreeKb)} / ${mb(m.swapTotalKb)}")
            BarMeter(m.usedPercent)
        }
    }

    GlassCard {
        Heading("RAM saat idle")
        if (baseline > 0 && m != null) {
            KeyValue("Terpakai saat idle", mb(baseline))
            val diff = (m.usedKb - baseline) / 1024
            KeyValue("Sekarang vs idle", "${if (diff >= 0) "+" else ""}$diff MB")
        } else Caption("Belum ada pengukuran idle.")
        AdvNeedRoot(rootOk)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busy) "Mengukur…" else "Ukur RAM idle", { confirm = true }, Modifier.weight(1f), primary = true, enabled = !busy && rootOk)
            GlassButton("Bersihkan", { confirm = false }, Modifier.weight(1f), enabled = !busy && rootOk)
        }
        msg?.let { Body(it) }
    }

    GlassCard {
        Heading("Pemakai RAM terbesar")
        val p = procs
        when {
            !rootOk -> Caption("Butuh root untuk melihat proses aplikasi lain.", color = g.warn)
            p == null -> Spinner("Membaca proses…")
            p.isEmpty() -> Body("Daftar proses tidak terbaca.", dim = true)
            else -> p.forEach { KeyValue(it.name, mb(it.rssKb)) }
        }
    }

    confirm?.let { record ->
        ConfirmDialog(
            if (record) "Ukur RAM idle?" else "Bersihkan RAM?",
            "Proses latar yang di-cache dihentikan dan cache dikosongkan. Aplikasi yang dihentikan akan memuat ulang saat dibuka." +
                if (record) "\n\nSetelah itu RAM terpakai dicatat sebagai RAM idle. Tutup semua aplikasi dulu untuk hasil yang akurat." else "",
            confirmText = if (record) "Ukur" else "Bersihkan",
            onConfirm = {
                confirm = null
                scope.launch {
                    busy = true; msg = null
                    msg = r.trim(record).message
                    baseline = r.baselineKb
                    busy = false
                }
            },
            onDismiss = { confirm = null }
        )
    }
}

// ============================================================================ DRAM

@Composable
private fun DramTab(s: ServiceLocator) {
    val d = s.dram
    val g = LocalGlass.current
    val scope = rememberCoroutineScope()
    val rootOk = advRootOk(s)
    var nodes by remember { mutableStateOf<List<DevfreqNode>?>(null) }
    var sel by remember { mutableStateOf(0) }
    var boot by remember { mutableStateOf(d.bootOn) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }

    LaunchedEffect(rootOk) { while (true) { nodes = d.scan(); delay(4000) } }

    val list = nodes
    val node = list?.getOrNull(sel.coerceIn(0, (list.size - 1).coerceAtLeast(0)))
    var minPick by remember(node?.name) { mutableStateOf(-1) }
    var maxPick by remember(node?.name) { mutableStateOf(-1) }
    val freqs = node?.freqs.orEmpty()
    val minIdx = if (minPick >= 0) minPick else (node?.min?.let { freqs.indexOf(it) } ?: 0).coerceAtLeast(0)
    val maxIdx = if (maxPick >= 0) maxPick else (node?.max?.let { freqs.indexOf(it) } ?: -1).let { if (it < 0) freqs.lastIndex else it }

    GlassCard(strong = true) {
        Heading("DRAM")
        val ram = remember { s.booster.readMem() }
        ram?.let { KeyValue("RAM terlihat sistem", "${it.totalMb} MB") }
        d.dramProps().forEach { KeyValue(it.first, it.second) }
        when {
            list == null -> Spinner("Membaca node DRAM…")
            list.isEmpty() -> Body("Node frekuensi DRAM (devfreq) tidak ditemukan atau tidak terbaca di kernel ini.", dim = true)
            else -> {
                if (list.size > 1) ChipRow(list.map { it.name }, sel.coerceIn(0, list.size - 1)) { sel = it }
                node?.let { n ->
                    KeyValue("Node", n.name)
                    KeyValue("Frekuensi sekarang", n.cur?.let { DevfreqParse.label(it) } ?: "Tidak terbaca")
                    KeyValue("Batas minimum", n.min?.let { DevfreqParse.label(it) } ?: "Tidak terbaca")
                    KeyValue("Batas maksimum", n.max?.let { DevfreqParse.label(it) } ?: "Tidak terbaca")
                    KeyValue("Governor", n.governor ?: "Tidak terbaca")
                }
            }
        }
    }

    if (node != null && freqs.size > 1) {
        GlassCard {
            Heading("Atur frekuensi")
            AdvNeedRoot(rootOk)
            Caption("Minimum")
            ChipRow(freqs.map { DevfreqParse.label(it) }, minIdx) { minPick = it }
            Caption("Maksimum")
            ChipRow(freqs.map { DevfreqParse.label(it) }, maxIdx) { maxPick = it }
            Chip(if (boot) "Terapkan saat boot: AKTIF" else "Terapkan saat boot: NONAKTIF", boot) { boot = !boot }
            val bad = minIdx > maxIdx
            if (bad) Caption("Minimum tidak boleh lebih tinggi dari maksimum.", color = g.warn)
            GlassButton(if (busy) "Menerapkan…" else "Terapkan", { confirm = true }, Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy && !bad)
            GlassButton("Kembalikan ke bawaan", {
                scope.launch { busy = true; msg = d.restore(node.name).message; nodes = d.scan(); busy = false }
            }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
            msg?.let { Body(it) }
            Caption("Hasil dibaca ulang dari kernel. Bila driver DVFS vendor menolak atau menimpa nilai, hal itu dilaporkan apa adanya.")
        }
    }

    if (confirm && node != null) ConfirmDialog(
        "Terapkan batas DRAM?",
        "${node.name}: ${DevfreqParse.label(freqs[minIdx])} – ${DevfreqParse.label(freqs[maxIdx])}." +
            "\n\nMinimum tinggi memboros baterai dan menambah panas; maksimum rendah membuat HP lebih lambat." +
            (if (boot) "\n\nAkan diterapkan otomatis tiap boot." else "\n\nHanya berlaku sampai restart."),
        confirmText = "Terapkan",
        onConfirm = {
            confirm = false
            scope.launch { busy = true; msg = null; msg = d.apply(node.name, freqs[minIdx], freqs[maxIdx], boot).message; nodes = d.scan(); busy = false }
        },
        onDismiss = { confirm = false }
    )
}

// ============================================================================ Grafis Unreal Engine

private val FPS_CHOICES = listOf("Bawaan" to null, "60" to 60, "90" to 90, "120" to 120)

@Composable
private fun UnrealTab(s: ServiceLocator) {
    val u = s.unreal
    val g = LocalGlass.current
    val scope = rememberCoroutineScope()
    val rootOk = advRootOk(s)
    val games by produceState<List<UnrealGfx.Game>?>(null) { value = u.listGames() }
    var pkg by remember { mutableStateOf("") }
    var preset by remember { mutableStateOf(1) }
    var fps by remember { mutableStateOf(0) }
    var lock by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val presets = UePreset.values()

    GlassCard(strong = true) {
        Heading("Grafis Unreal Engine")
        Caption("Game Unreal Engine terdeteksi dari isi APK-nya.")
        AdvNeedRoot(rootOk)
        val gl = games
        when {
            gl == null -> Spinner("Memeriksa aplikasi…")
            gl.isEmpty() -> Body("Tidak ada game Unreal Engine terpasang yang terdeteksi.", dim = true)
            else -> gl.forEach { a ->
                GlassCard(strong = a.pkg == pkg, padding = 10.dp, onClick = { pkg = a.pkg }) {
                    Body(a.label)
                    Caption(a.pkg)
                }
            }
        }
    }

    if (pkg.isNotBlank()) GlassCard {
        Heading("Preset")
        ChipRow(presets.map { it.label }, preset) { preset = it }
        Caption("Batas FPS")
        ChipRow(FPS_CHOICES.map { it.first }, fps) { fps = it }
        Chip(if (lock) "Kunci file (read-only): AKTIF" else "Kunci file (read-only): NONAKTIF", lock) { lock = !lock }
        GlassButton(if (busy) "Menerapkan…" else "Terapkan", { confirm = true }, Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy)
        GlassButton("Pulihkan config asli", {
            scope.launch { busy = true; msg = u.restore(pkg).message; busy = false }
        }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        msg?.let { Body(it) }
        Caption("Config asli dicadangkan sekali sebelum diubah. Sebagian game online menganggap perubahan config sebagai pelanggaran; risiko ditanggung sendiri.", color = g.warn)
    }

    if (confirm) ConfirmDialog(
        "Terapkan ${presets[preset].label}?",
        "Engine.ini milik $pkg diubah (bagian [SystemSettings]). Tutup game sepenuhnya lalu buka lagi agar berlaku.",
        confirmText = "Terapkan",
        onConfirm = {
            confirm = false
            scope.launch { busy = true; msg = null; msg = u.apply(pkg, presets[preset], FPS_CHOICES[fps].second, lock).message; busy = false }
        },
        onDismiss = { confirm = false }
    )
}

// ============================================================================ Color grading

@Composable
private fun ParamSlider(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
    val g = LocalGlass.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Caption(label)
        Caption("${(value * 100).roundToInt()}%")
    }
    Slider(
        value, onChange, valueRange = min..max,
        colors = SliderDefaults.colors(thumbColor = g.accent, activeTrackColor = g.accent, inactiveTrackColor = g.glassFillStrong)
    )
}

@Composable
private fun ColorTab(s: ServiceLocator) {
    val c = s.colorGrade
    val scope = rememberCoroutineScope()
    val rootOk = advRootOk(s)
    var p by remember { mutableStateOf(c.saved()) }
    var preset by remember { mutableStateOf(-1) }
    var boot by remember { mutableStateOf(c.bootOn) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }

    GlassCard(strong = true) {
        Heading("Color Grading")
        AdvNeedRoot(rootOk)
        ChipRow(ColorGrade.PRESETS.map { it.first }, preset) { preset = it; p = ColorGrade.PRESETS[it].second }
        ParamSlider("Saturasi", p.saturation, ColorGrade.SAT_MIN, ColorGrade.SAT_MAX) { p = p.copy(saturation = it); preset = -1 }
        ParamSlider("Kontras", p.contrast, ColorGrade.CON_MIN, ColorGrade.CON_MAX) { p = p.copy(contrast = it); preset = -1 }
        ParamSlider("Merah", p.red, ColorGrade.GAIN_MIN, ColorGrade.GAIN_MAX) { p = p.copy(red = it); preset = -1 }
        ParamSlider("Hijau", p.green, ColorGrade.GAIN_MIN, ColorGrade.GAIN_MAX) { p = p.copy(green = it); preset = -1 }
        ParamSlider("Biru", p.blue, ColorGrade.GAIN_MIN, ColorGrade.GAIN_MAX) { p = p.copy(blue = it); preset = -1 }
        Chip(if (boot) "Terapkan saat boot: AKTIF" else "Terapkan saat boot: NONAKTIF", boot) { boot = !boot }
        GlassButton(if (busy) "Menerapkan…" else "Terapkan", {
            scope.launch {
                busy = true; msg = null
                val r = c.apply(p, boot)
                msg = r.message
                if (r.ok && !p.isNeutral()) {
                    pending = true; left = 15
                    while (left > 0 && pending) { delay(1000); left-- }
                    if (pending) { msg = c.reset().message + " (tidak dikonfirmasi)"; p = ColorParams(); preset = 0 }
                    pending = false
                }
                busy = false
            }
        }, Modifier.fillMaxWidth(), primary = true, enabled = rootOk && !busy)
        if (pending) {
            StatusPill("Kembali normal otomatis dalam $left detik", LocalGlass.current.warn)
            GlassButton("Pertahankan warna ini", { pending = false }, Modifier.fillMaxWidth(), primary = true)
        }
        GlassButton("Reset ke normal", {
            scope.launch { busy = true; pending = false; msg = c.reset().message; p = ColorParams(); preset = 0; boot = false; busy = false }
        }, Modifier.fillMaxWidth(), enabled = rootOk && !busy)
        msg?.let { Body(it) }
    }
}

// ============================================================================ Game Fokus

@Composable
private fun FocusTab(s: ServiceLocator) {
    val f = s.gameFocus
    val g = LocalGlass.current
    val scope = rememberCoroutineScope()
    val rootOk = advRootOk(s)
    var apps by remember { mutableStateOf<List<Booster.AppItem>?>(null) }
    var pkg by remember { mutableStateOf(f.pkg) }
    var hard by remember { mutableStateOf(false) }
    var on by remember { mutableStateOf(f.on) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(rootOk) { apps = f.candidates() }

    GlassCard(strong = true) {
        Heading("Game Fokus")
        Caption("Focus on 1 Application/Game")
        if (on) StatusPill("AKTIF — ${pkg.ifBlank { "-" }}", g.good)
        if (!rootOk) Caption("Butuh akses root.", color = g.warn)
    }

    GlassCard {
        val a = apps
        if (a == null) Spinner("Memuat aplikasi…") else {
            a.take(12).forEach { app ->
                GlassCard(strong = app.pkg == pkg, padding = 10.dp, onClick = { pkg = app.pkg }) {
                    Body(app.label)
                    Caption(app.pkg)
                }
            }
            if (a.isEmpty()) Body("Tidak ada aplikasi yang sedang berjalan.", dim = true)
        }
        GlassButton("Segarkan daftar", { scope.launch { apps = null; apps = f.candidates() } }, Modifier.fillMaxWidth())
    }

    GlassCard {
        ChipRow(listOf("Bekukan", "Hentikan + blokir latar"), if (hard) 1 else 0) { hard = it == 1 }
        val ctx = LocalContext.current
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busy) "Memproses…" else "Aktifkan", {
                scope.launch {
                    busy = true; msg = null
                    val r = f.enable(pkg, hard)
                    msg = r.message
                    on = f.on
                    if (r.ok) ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
                        ctx.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    busy = false
                }
            }, Modifier.weight(1f), primary = true, enabled = rootOk && !busy && pkg.isNotBlank())
            GlassButton("Matikan", {
                scope.launch { busy = true; msg = f.disable().message; on = f.on; busy = false }
            }, Modifier.weight(1f), enabled = rootOk && !busy)
        }
        msg?.let { Body(it) }
    }
}
