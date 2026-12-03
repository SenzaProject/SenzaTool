package com.senzaproject.senzatools.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.BuildConfig
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.ui.components.*
import com.senzaproject.senzatools.utils.Saf
import com.senzaproject.senzatools.utils.formatBytes
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.senzaproject.senzatools.i18n.Lang

@Composable
fun SettingsScreen(s: ServiceLocator, onBack: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheSize by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        cacheSize = withContext(Dispatchers.IO) { File(ctx.cacheDir, "analysis").walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }

    var showLang by remember { mutableStateOf(false) }
    var wpMsg by remember { mutableStateOf<String?>(null) }
    val pickWallpaper = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            wpMsg = if (s.uiPrefs.setWallpaper(uri)) "Wallpaper diterapkan." else "Gambar tidak bisa dibaca. Coba gambar lain."
        }
    }

    ScreenScaffold(
        "Settings", "Tampilan, privasi, dan pembaruan",
        action = {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.Close, "Tutup", tint = com.senzaproject.senzatools.ui.theme.LocalGlass.current.textDim)
            }
        }
    ) {
        GlassCard {
            Heading("Tampilan")
            Caption("Bahasa")
            GlassButton(Lang.displayName(), { showLang = true }, Modifier.fillMaxWidth())
            Caption("Tema")
            ChipRow(listOf("Ikuti sistem", "Terang", "Gelap"), s.uiPrefs.themeMode) { s.uiPrefs.setThemeMode(it) }
            if (s.uiPrefs.uiStyle == com.senzaproject.senzatools.ui.theme.UiStyle.CYBER.ordinal) Caption("Gaya Cyber selalu memakai tema gelap.")
        }

        GlassCard {
            Heading("Custom UI")
            Caption("Gaya tampilan")
            ChipRow(com.senzaproject.senzatools.ui.theme.UiStyle.values().map { it.label }, s.uiPrefs.uiStyle) { s.uiPrefs.setUiStyle(it) }
            Caption(com.senzaproject.senzatools.ui.theme.UiStyle.from(s.uiPrefs.uiStyle).desc)
        }
        if (showLang) LanguageDialog { showLang = false }

        GlassCard {
            Heading("Latar belakang")
            Caption("Pilih gambar dari galeri sebagai wallpaper aplikasi. Kartu dibuat sedikit transparan supaya gambarnya terlihat.")
            GlassButton("Pilih dari galeri", {
                pickWallpaper.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }, Modifier.fillMaxWidth(), primary = true)
            if (s.uiPrefs.hasWallpaper) {
                val g = com.senzaproject.senzatools.ui.theme.LocalGlass.current
                Caption("Kegelapan lapisan (supaya teks mudah dibaca): ${s.uiPrefs.wallpaperDim}%")
                Slider(
                    s.uiPrefs.wallpaperDim.toFloat(), { s.uiPrefs.setWallpaperDim(it.toInt()) }, valueRange = 0f..80f,
                    colors = SliderDefaults.colors(thumbColor = g.accent, activeTrackColor = g.accent, inactiveTrackColor = g.glassFillStrong)
                )
                GlassButton("Hapus wallpaper", { s.uiPrefs.clearWallpaper(); wpMsg = "Wallpaper dihapus." }, Modifier.fillMaxWidth())
            }
            wpMsg?.let { Body(it) }
        }

        GlassCard {
            Heading("Navigasi")
            Chip(if (s.uiPrefs.swipeNav) "Geser kiri/kanan antar menu: AKTIF" else "Geser kiri/kanan antar menu: NONAKTIF", s.uiPrefs.swipeNav) {
                s.uiPrefs.setSwipeNav(!s.uiPrefs.swipeNav)
            }
            Caption("Geser layar ke kiri atau kanan untuk pindah Home, Device, Analyzer, Tools, Advanced, dan Toolkit. Geseran di atas baris pilihan yang bisa digulir menyamping tetap menggulir baris itu.")
        }

        GlassCard {
            Heading("Privasi & data")
            Caption("Semua analisis berjalan di perangkat. Tidak ada telemetri, iklan, atau akun. Jaringan keluar hanya untuk tes jaringan yang kamu jalankan.")
            KeyValue("Cache analisis", cacheSize.formatBytes())
            GlassButton("Bersihkan cache", {
                Saf.clearCache(ctx)
                cacheSize = 0L
            })
        }

        GlassCard {
            Heading("Tentang")
            KeyValue("Versi", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            KeyValue("Build CI", if (BuildConfig.BUILD_NUMBER > 0) "#${BuildConfig.BUILD_NUMBER}" else "Build lokal")
            KeyValue("Pengembang", "SenzaProject")
            KeyValue("Perangkat", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
        }
    }
}
