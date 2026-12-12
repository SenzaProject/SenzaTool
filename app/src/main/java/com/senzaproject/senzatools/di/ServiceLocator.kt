package com.senzaproject.senzatools.di

import android.app.Application
import androidx.compose.runtime.staticCompositionLocalOf
import com.senzaproject.senzatools.ai.SmartDiagnostics
import com.senzaproject.senzatools.data.DeviceRepository
import com.senzaproject.senzatools.data.OperationLog
import com.senzaproject.senzatools.data.SessionContext
import com.senzaproject.senzatools.data.UiPrefs
import com.senzaproject.senzatools.monitor.HistoryStore
import com.senzaproject.senzatools.monitor.PerformanceMonitor
import com.senzaproject.senzatools.platform.AccessManager

/**
 * Dependency container manual. Dipilih agar build tetap sederhana dan stabil tanpa kapt/ksp;
 * antarmuka kelas sudah dipisah sehingga dapat dipindah ke Hilt tanpa mengubah layer domain.
 */
class ServiceLocator(val app: Application) {
    val operationLog by lazy { OperationLog(app) }
    val device by lazy { DeviceRepository(app) }
    val access by lazy { AccessManager(app, operationLog) }
    val batteryHealth by lazy { com.senzaproject.senzatools.data.BatteryHealthReader(app, access) }
    val editor by lazy { com.senzaproject.senzatools.platform.root.RootEditor(app, access, operationLog) }
    val perf by lazy { com.senzaproject.senzatools.platform.root.PerfTuner(app, access) }
    val display by lazy { com.senzaproject.senzatools.platform.root.DisplayTuner(app, access) }
    val booster by lazy { com.senzaproject.senzatools.platform.root.Booster(app, access) }
    val dns by lazy { com.senzaproject.senzatools.platform.root.DnsTuner(app, access) }
    val logs by lazy { com.senzaproject.senzatools.platform.root.LogTools(access) }
    val selinux by lazy { com.senzaproject.senzatools.platform.root.SelinuxControl(access) }
    val hotspotFix by lazy { com.senzaproject.senzatools.platform.root.SelinuxFixEngine(com.senzaproject.senzatools.platform.root.AccessShell(access), com.senzaproject.senzatools.platform.root.FixSpecs.HOTSPOT) }
    val nfcFix by lazy { com.senzaproject.senzatools.platform.root.SelinuxFixEngine(com.senzaproject.senzatools.platform.root.AccessShell(access), com.senzaproject.senzatools.platform.root.FixSpecs.NFC) }
    val zram by lazy { com.senzaproject.senzatools.platform.root.ZramTuner(app, access) }
    val rotation by lazy { com.senzaproject.senzatools.platform.root.RotationTweak(app, access) }
    val daemon by lazy { com.senzaproject.senzatools.platform.root.ToolkitDaemon(app, operationLog) }
    val thermal by lazy { com.senzaproject.senzatools.platform.root.ThermalTuner(app, access, daemon) }
    val hibernation by lazy { com.senzaproject.senzatools.platform.root.HibernationEngine(app, operationLog) }
    val brightness by lazy { com.senzaproject.senzatools.platform.root.BrightnessFixEngine(app, operationLog) }
    val diagnostics by lazy { SmartDiagnostics(app, device) }
    val monitor by lazy { PerformanceMonitor(device, access) }
    val history by lazy { HistoryStore(app) }
    val fakeDevice by lazy { com.senzaproject.senzatools.platform.root.FakeDeviceEngine(app, access, editor) }
    val kernel by lazy { com.senzaproject.senzatools.kernel.KernelEngine(app, access, com.senzaproject.senzatools.kernel.KernelStore(app)) }
    val uiPrefs by lazy { UiPrefs(app) }
    val flashTool by lazy { com.senzaproject.senzatools.platform.flashtool.FlashToolEngine(app, operationLog) }
    val romFlash by lazy { com.senzaproject.senzatools.platform.romflash.RomFlashEngine(app, access) }
    val boostTouch by lazy {
        com.senzaproject.senzatools.platform.root.BoostTouchEngine(
            com.senzaproject.senzatools.platform.root.AccessShell(access)
        ) { app.assets.open("senza_touch.sh").bufferedReader().use { it.readText() } }
    }
    val dram by lazy { com.senzaproject.senzatools.advanced.DramTuner(app, access) }
    val idleRam by lazy { com.senzaproject.senzatools.advanced.IdleRam(app, access) }
    val unreal by lazy { com.senzaproject.senzatools.advanced.UnrealGfx(app, access) }
    val colorGrade by lazy { com.senzaproject.senzatools.advanced.ColorGrading(app, access) }
    val gameFocus by lazy { com.senzaproject.senzatools.advanced.GameFocus(booster, access) }
    val session = SessionContext()
}

val LocalServices = staticCompositionLocalOf<ServiceLocator> { error("ServiceLocator belum disediakan") }
