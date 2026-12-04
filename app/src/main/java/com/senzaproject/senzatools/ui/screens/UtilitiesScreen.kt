package com.senzaproject.senzatools.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.platform.root.RootPower
import com.senzaproject.senzatools.platform.root.SafeAction
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.utils.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Salin teks ke clipboard (dipakai juga oleh ToolsScreen). */
fun copyText(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Alat bantu praktis untuk pengembang ROM, tanpa internet. Menu daya ada di tombol kanan atas (PowerButton). */
@Composable
fun UtilitiesScreen(s: ServiceLocator) {
    FeatureHub("Toolkit", "Alat sistem, dikelompokkan menurut fungsi", listOf(
        FeatureGroup("Performa & Game", listOf(
            Feature("Game", Icons.Rounded.SportsEsports) { GameFocusTab(s) },
            Feature("Kernel", Icons.Rounded.DeveloperBoard) { KernelTab(s) },
            Feature("Thermal", Icons.Rounded.Thermostat) { ThermalTab(s) },
            Feature("Fake Device", Icons.Rounded.Smartphone) { FakeDeviceTab(s) }
        )),
        FeatureGroup("Memori", listOf(
            Feature("RAM", Icons.Rounded.Memory) { RamTab(s) },
            Feature("zRAM", Icons.Rounded.Layers) { ZramTab(s) }
        )),
        FeatureGroup("Layar", listOf(
            Feature("DPI", Icons.Rounded.AspectRatio) { DpiTab(s) },
            Feature("Rotasi", Icons.Rounded.ScreenRotation) { RotationTab(s) },
            Feature("Brightness Fix", Icons.Rounded.BrightnessMedium) { BrightnessFixTab(s) }
        )),
        FeatureGroup("Baterai & Daya", listOf(
            Feature("Charger", Icons.Rounded.BatteryChargingFull) { ChargerTab(s) },
            Feature("Hibernation", Icons.Rounded.Bedtime) { HibernationTab(s) }
        )),
        FeatureGroup("Jaringan", listOf(
            Feature("DNS", Icons.Rounded.Dns) { DnsTab(s) },
            Feature("Sinyal", Icons.Rounded.SignalCellularAlt) { SignalTab(s) },
            Feature("Fix Hotspot", Icons.Rounded.WifiTethering) { HotspotFixTab(s) },
            Feature("Fix NFC", Icons.Rounded.Nfc) { NfcFixTab(s) }
        )),
        FeatureGroup("Sistem & Log", listOf(
            Feature("Logcat", Icons.Rounded.BugReport) { LogcatTab(s) },
            Feature("SELinux", Icons.Rounded.Security) { SelinuxControlTab(s) },
            Feature("Ekspor", Icons.Rounded.Share) { ExportTab(s) },
            Feature("Pintasan", Icons.Rounded.Bolt) { ShortcutsTab() }
        ))
    ))
}

// ----------------------------------------------------------------------------- Ekspor

private data class Report(val label: String, val file: String, val build: suspend (ServiceLocator, Boolean) -> String)

private val REPORTS = listOf(
    Report("Properti sistem (getprop)", "getprop.txt") { _, _ ->
        withContext(Dispatchers.IO) { Sys.refreshProps().entries.sortedBy { it.key }.joinToString("\n") { "[${it.key}]: [${it.value}]" } }
    },
    Report("Logcat", "logcat.txt") { s, r -> s.access.run(SafeAction.Logcat, r).output },
    Report("Log kernel (dmesg)", "dmesg.txt") { s, r -> s.access.run(SafeAction.Dmesg, r).output },
    Report("Mount point", "mounts.txt") { s, r -> s.access.run(SafeAction.Mounts, r).output },
    Report("Modul kernel", "kernel_modules.txt") { s, r -> s.access.run(SafeAction.KernelModules, r).output },
    Report("Partisi by-name", "partitions.txt") { s, r -> s.access.run(SafeAction.PartitionsByName, r).output }
)

@Composable
private fun ExportTab(s: ServiceLocator) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootOk = s.access.isRootVerified
    var idx by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                val text = preview ?: REPORTS[idx].build(s, rootOk)
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
                msg = "Tersimpan (${text.length} karakter)."
            } catch (e: Throwable) {
                msg = "Gagal menyimpan: ${e.message}"
            }
            busy = false
        }
    }

    GlassCard(strong = true) {
        Heading("Ekspor laporan")
        Body("Ambil data sistem untuk debugging ROM, lalu simpan ke file, bagikan, atau salin. ${if (rootOk) "Mode root: data penuh." else "Mode normal: sebagian data (logcat/dmesg) dibatasi Android."}", dim = true)
        ChipRow(REPORTS.map { it.label }, idx) { idx = it; preview = null; msg = null }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(if (busy) "Mengambil…" else "Ambil", {
                scope.launch {
                    busy = true; msg = null
                    preview = REPORTS[idx].build(s, rootOk).ifBlank { "(kosong / tidak dapat dibaca)" }
                    busy = false
                }
            }, Modifier.weight(1f), primary = true, enabled = !busy)
            GlassButton("Simpan", { save.launch(REPORTS[idx].file) }, Modifier.weight(1f), enabled = !busy && preview != null)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Bagikan", {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, preview.orEmpty().takeLast(200_000))
                }
                ctx.startActivity(Intent.createChooser(send, "Bagikan laporan").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, Modifier.weight(1f), enabled = preview != null)
            GlassButton("Salin", {
                copyText(ctx, REPORTS[idx].file, preview.orEmpty().takeLast(200_000)); msg = "Disalin ke clipboard."
            }, Modifier.weight(1f), enabled = preview != null)
        }
        msg?.let { Caption(it) }
        Caption("Laporan bisa memuat data sensitif (serial, IMEI parsial, nama aplikasi). Periksa sebelum dibagikan.")
    }
    preview?.let { t ->
        GlassCard {
            Caption("${t.lines().size} baris · ditampilkan 300 baris terakhir")
            SelectionContainer { Mono(t.lines().takeLast(300).joinToString("\n"), size = 10) }
        }
    }
}

// ----------------------------------------------------------------------------- Pintasan

private data class Shortcut(val label: String, val note: String, val action: String)

private val SHORTCUTS = listOf(
    Shortcut("Opsi pengembang", "Debugging, OEM unlock, animasi.", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
    Shortcut("Info perangkat", "Halaman tentang ponsel.", Settings.ACTION_DEVICE_INFO_SETTINGS),
    Shortcut("Pengaturan baterai", "Hemat daya & optimasi baterai.", Settings.ACTION_BATTERY_SAVER_SETTINGS),
    Shortcut("Semua aplikasi", "Kelola aplikasi terpasang.", Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS),
    Shortcut("Penyimpanan", "Pemakaian penyimpanan internal.", Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
    Shortcut("Pembaruan sistem", "Cek OTA / patch keamanan.", "android.settings.SYSTEM_UPDATE_SETTINGS")
)

@Composable
private fun ShortcutsTab() {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    GlassCard(strong = true) {
        Heading("Pintasan sistem")
        Body("Buka halaman pengaturan yang sering dipakai langsung dari satu tempat.", dim = true)
        msg?.let { Caption(it) }
    }
    SHORTCUTS.forEach { sc ->
        GlassCard(padding = 12.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Body(sc.label)
                    Caption(sc.note)
                }
                GlassButton("Buka", {
                    try {
                        ctx.startActivity(Intent(sc.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        msg = null
                    } catch (_: Throwable) {
                        msg = "${sc.label}: halaman ini tidak tersedia di perangkat."
                    }
                }, primary = true)
            }
        }
    }
}
