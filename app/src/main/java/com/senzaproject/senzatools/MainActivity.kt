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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlin.math.abs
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
import com.senzaproject.senzatools.ui.components.FloatingNavBar
import com.senzaproject.senzatools.ui.components.recordInto
import com.senzaproject.senzatools.ui.theme.LocalNavInset
import com.senzaproject.senzatools.ui.theme.LocalStyleSpec
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import com.senzaproject.senzatools.ui.components.GlassBackground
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
            CompositionLocalProvider(LocalServices provides services) {
                SenzaTheme(services.uiPrefs.themeMode, services.uiPrefs.uiStyle) {
                    SenzaRoot(services)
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

    val pages = Dest.inNav
    val pagerState = rememberPagerState(initialPage = pages.indexOf(dest).coerceAtLeast(0), pageCount = { pages.size })

    BackHandler(enabled = dest != Dest.HOME) { current = Dest.HOME.name }

    // Geser kiri/kanan selesai -> samakan menu aktif.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (current != Dest.SETTINGS.name) current = pages[page].name
        }
    }
    // Klik menu / tombol di Home -> pager ikut pindah (geser halus bila bertetangga, langsung bila jauh).
    LaunchedEffect(current) {
        val idx = pages.indexOfFirst { it.name == current }
        if (idx >= 0 && idx != pagerState.currentPage) {
            if (abs(idx - pagerState.currentPage) == 1) pagerState.animateScrollToPage(idx) else pagerState.scrollToPage(idx)
        }
    }

    val glass = LocalStyleSpec.current.glass
    // Isi layar direkam ke layer ini supaya bar navigasi liquid glass bisa mem-blur & membiaskannya.
    val backdrop = rememberGraphicsLayer()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val showNav = dest != Dest.SETTINGS
    // Bar melayang (tinggi 64dp + jarak 10dp atas/bawah + area gestur sistem); konten diberi ruang sebesar itu.
    val navInset = if (glass && showNav) 84.dp + navBottom else 0.dp

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (glass) Modifier.recordInto(backdrop) else Modifier)) {
            GlassBackground {
                CompositionLocalProvider(LocalNavInset provides navInset) {
                    Column(Modifier.fillMaxSize()) {
                        // Settings adalah layar sub (dibuka dari Home), jadi bar navigasi disembunyikan di sana.
                        Box(Modifier.weight(1f).fillMaxWidth().then(if (dest == Dest.SETTINGS) Modifier.navigationBarsPadding() else Modifier)) {
                            if (dest == Dest.SETTINGS) {
                                SettingsScreen(s) { current = Dest.HOME.name }
                            } else {
                                HorizontalPager(
                                    state = pagerState,
                                    modifier = Modifier.fillMaxSize(),
                                    userScrollEnabled = s.uiPrefs.swipeNav,
                                    key = { pages[it].name }
                                ) { page ->
                                    when (pages[page]) {
                                        Dest.HOME -> HomeScreen(s) { current = it.name }
                                        Dest.DEVICE -> DeviceScreen(s)
                                        Dest.ANALYZER -> AnalyzerScreen(s, analyzerVm)
                                        Dest.TOOLS -> ToolsScreen(s)
                                        Dest.ADVANCED -> AdvancedScreen(s)
                                        Dest.TOOLKIT -> UtilitiesScreen(s)
                                        else -> Unit
                                    }
                                }
                            }
                        }
                        if (!glass && showNav) BottomNavBar(pages[pagerState.targetPage.coerceIn(0, pages.lastIndex)], { current = it.name })
                    }
                }
                // Menu daya: selalu tampil di kanan atas, di semua layar.
                PowerButton(s, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 8.dp, end = 16.dp))
            }
        }
        if (glass && showNav) {
            FloatingNavBar(
                pages[pagerState.targetPage.coerceIn(0, pages.lastIndex)],
                { current = it.name },
                Modifier.align(Alignment.BottomCenter),
                backdrop
            )
        }
    }
}
