package com.senzaproject.senzatools

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.senzaproject.senzatools.ui.components.PowerButton
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.activity.compose.BackHandler
import com.senzaproject.senzatools.di.LocalServices
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.navigation.Dest
import com.senzaproject.senzatools.ui.AnalyzerViewModel
import com.senzaproject.senzatools.ui.VmFactory
import com.senzaproject.senzatools.ui.components.BottomNavBar
import com.senzaproject.senzatools.ui.components.GlassBackground
import androidx.compose.runtime.LaunchedEffect
import com.senzaproject.senzatools.license.License
import com.senzaproject.senzatools.license.ProRevoker
import kotlinx.coroutines.delay
import com.senzaproject.senzatools.ui.screens.ActivationScreen
import com.senzaproject.senzatools.ui.screens.AdvancedScreen
import com.senzaproject.senzatools.ui.screens.AnalyzerScreen
import com.senzaproject.senzatools.ui.screens.DeviceScreen
import com.senzaproject.senzatools.ui.screens.HomeScreen
import com.senzaproject.senzatools.ui.screens.SettingsScreen
import com.senzaproject.senzatools.ui.screens.ToolsScreen
import com.senzaproject.senzatools.ui.screens.UtilitiesScreen
import com.senzaproject.senzatools.ui.theme.SenzaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val services = (application as SenzaApp).services
        // Root diminta sekali saat apk dibuka; kalau sudah diizinkan di root manager, langsung aktif tanpa dialog.
        services.access.autoRequestRootOnce()
        // Bila "Terapkan saat boot" kernel aktif: tandai boot ini stabil setelah root terverifikasi dan uptime cukup.
        services.kernel.confirmStableLater()
        setContent {
            // Pantau masa lisensi: hitung ulang tiap menit, baca jam server bila online, cabut fitur Pro saat habis.
            LaunchedEffect(Unit) {
                while (true) {
                    License.refresh()
                    License.syncNetworkTime()
                    if (License.isProBuild && License.expired) ProRevoker.revoke(services)
                    delay(60_000L)
                }
            }
            CompositionLocalProvider(LocalServices provides services) {
                SenzaTheme(services.uiPrefs.themeMode) {
                    if (License.isProBuild && License.expiryDay == null) ActivationScreen() else SenzaRoot(services)
                }
            }
        }
    }
}

@Composable
private fun SenzaRoot(s: ServiceLocator) {
    var current by rememberSaveable { mutableStateOf(Dest.HOME.name) }
    val dest = Dest.values().firstOrNull { it.name == current } ?: Dest.HOME
    val factory = VmFactory(s)
    val analyzerVm: AnalyzerViewModel = viewModel(factory = factory)

    BackHandler(enabled = dest != Dest.HOME) { current = Dest.HOME.name }

    GlassBackground {
        Column(Modifier.fillMaxSize()) {
            // Settings adalah layar sub (dibuka dari Home), jadi bar navigasi disembunyikan di sana.
            Box(Modifier.weight(1f).fillMaxWidth().then(if (dest == Dest.SETTINGS) Modifier.navigationBarsPadding() else Modifier)) {
                when (dest) {
                    Dest.HOME -> HomeScreen(s) { current = it.name }
                    Dest.DEVICE -> DeviceScreen(s)
                    Dest.ANALYZER -> AnalyzerScreen(s, analyzerVm)
                    Dest.TOOLS -> ToolsScreen(s)
                    Dest.ADVANCED -> AdvancedScreen(s)
                    Dest.TOOLKIT -> UtilitiesScreen(s)
                    Dest.SETTINGS -> SettingsScreen(s) { current = Dest.HOME.name }
                }
            }
            if (dest != Dest.SETTINGS) BottomNavBar(dest, { current = it.name })
        }
        // Menu daya: selalu tampil di kanan atas, di semua layar.
        PowerButton(s, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 8.dp, end = 16.dp))
    }
}
