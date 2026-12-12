package com.senzaproject.senzatools.advanced

import com.senzaproject.senzatools.advanced.BoostTouchLogic.Kind
import com.senzaproject.senzatools.platform.FakeShell
import com.senzaproject.senzatools.platform.root.BoostTouchEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** FakeShell yang menganggap perintah pemasangan (mkdir -p ...) berhasil, karena isinya dirakit mesin dan tidak bisa ditebak tes. */
private class InstallOkShell(val inner: FakeShell) : com.senzaproject.senzatools.platform.root.SystemShell {
    override val rootVerified get() = inner.rootVerified
    override fun readFile(path: String) = inner.readFile(path)
    override fun app(command: String, timeoutMs: Long) = inner.app(command, timeoutMs)
    override fun root(command: String, label: String, timeoutMs: Long, tail: Int, keep: (String) -> Boolean) =
        if (command.startsWith("mkdir -p")) { inner.calls += "root:$command"; com.senzaproject.senzatools.utils.StreamResult(0, emptyList(), 0, "", false, true) }
        else inner.root(command, label, timeoutMs, tail, keep)
}

class BoostTouchTest {
    private val devices = """
I: Bus=0018 Vendor=0000 Product=0000 Version=0000
N: Name="mtk-kpd"
S: Sysfs=/devices/platform/soc/10010000.kp/input/input1
H: Handlers=kbd event1
B: PROP=0

I: Bus=0018 Vendor=0416 Product=0001 Version=0000
N: Name="goodix_ts"
S: Sysfs=/devices/platform/soc/11007000.i2c/i2c-0/0-005d/input/input5
H: Handlers=event5
B: PROP=2

I: Bus=0000 Vendor=0000 Product=0000 Version=0000
N: Name="uinput-fpc"
S: Sysfs=/devices/virtual/input/input7
H: Handlers=event7
B: PROP=0
"""

    @Test
    fun parseDevices_hanyaLayarSentuh() {
        val d = BoostTouchLogic.parseTouchDevices(devices)
        assertEquals(1, d.size)
        assertEquals("goodix_ts", d[0].name)
        assertEquals(listOf("/sys/devices/platform/soc/11007000.i2c/i2c-0/0-005d", "/sys/devices/platform/soc/11007000.i2c/i2c-0/0-005d/input/input5"), BoostTouchLogic.sysfsDirs(d))
    }

    @Test
    fun classify_aturanKeamanan() {
        assertEquals(Kind.RATE, BoostTouchLogic.classify("/sys/x/report_rate", "120\n").kind)
        assertEquals(Kind.RATE, BoostTouchLogic.classify("/proc/touchpanel/touch_report_rate", "240").kind)
        assertEquals(Kind.MODE, BoostTouchLogic.classify("/proc/touchpanel/game_switch_enable", "0").kind)
        assertEquals(Kind.MODE, BoostTouchLogic.classify("/sys/x/high_report_rate", "0").kind)
        // nilai awal tidak masuk akal / ambigu / nama tidak dikenal / dikecualikan -> tidak disentuh
        assertNull(BoostTouchLogic.classify("/sys/x/report_rate", "3").kind)
        assertNull(BoostTouchLogic.classify("/sys/x/report_rate", "rate 120 of 240").kind)
        assertNull(BoostTouchLogic.classify("/sys/x/refresh_rate", "120").kind)
        assertNull(BoostTouchLogic.classify("/sys/x/pen_report_rate", "120").kind)
        assertNull(BoostTouchLogic.classify("/sys/x/lcd_scan_rate", "60").kind)
        assertNull(BoostTouchLogic.classify("/sys/x/../report_rate", "120").kind)
        assertNull(BoostTouchLogic.classify("/data/x/report_rate", "120").kind)
        assertNull(BoostTouchLogic.classify("/sys/x/report rate;rm", "120").kind)
    }

    @Test
    fun tryCommand_urutanDariTertinggi_danKembalikanAwal() {
        val c = BoostTouchLogic.classify("/sys/x/report_rate", "120")
        val cmd = BoostTouchLogic.tryCommand(c)
        assertTrue(cmd.contains("for v in 480 360 300 240 180 120;"))
        assertTrue(cmd.contains("echo 120 > \"\$p\""))
        val m = BoostTouchLogic.tryCommand(BoostTouchLogic.classify("/sys/x/game_mode", "0"))
        assertTrue(m.contains("for v in 1;"))
    }

    @Test
    fun parseTry_danList_bolakBalik() {
        val c = BoostTouchLogic.classify("/sys/x/report_rate", "120")
        assertNull(BoostTouchLogic.parseTry(listOf("FAIL|/sys/x/report_rate"), c))
        val a = BoostTouchLogic.parseTry(listOf("OK|/sys/x/report_rate|360"), c)!!
        assertEquals(360, a.value); assertEquals(120, a.orig)
        val back = BoostTouchLogic.parseList(BoostTouchLogic.listText(listOf(a)))
        assertEquals(listOf(a), back)
        assertTrue(BoostTouchLogic.parseList("/etc/passwd|1|2\n/sys/a/../b|1|2").isEmpty())
        assertEquals(360, BoostTouchLogic.bestRate(back))
    }

    @Test
    fun skripAsset_adaDanMemuatMode() {
        val s = File("src/main/assets/senza_touch.sh").readText()
        listOf("apply)", "restore)", "loop)", "boot)", "stop)", "status)").forEach { assertTrue(it, s.contains(it)) }
    }

    @Test
    fun engine_enable_menerapkanDanMemasangBoot() {
        val sh = FakeShell()
        val script = "#!/system/bin/sh\necho test"
        val e = BoostTouchEngine(InstallOkShell(sh)) { script }
        sh.files["/proc/bus/input/devices"] = devices
        val probe = BoostTouchLogic.probeCommand(BoostTouchLogic.sysfsDirs(BoostTouchLogic.parseTouchDevices(devices)))
        sh.rootCmds[probe] = { FakeShell.Out(listOf("/sys/devices/platform/soc/11007000.i2c/i2c-0/0-005d/report_rate\t120 ", "/sys/devices/platform/soc/11007000.i2c/i2c-0/0-005d/refresh_rate\t120 ")) }
        val rate = BoostTouchLogic.classify("/sys/devices/platform/soc/11007000.i2c/i2c-0/0-005d/report_rate", "120 ")
        sh.rootCmds[BoostTouchLogic.tryCommand(rate)] = { FakeShell.Out(listOf("OK|${rate.path}|480")) }
        val r = e.enable()
        assertTrue(r.message, r.ok)
        assertEquals(1, r.applied.size)
        assertEquals(480, r.applied[0].value)
        assertTrue(sh.calls.any { it.startsWith("root:mkdir -p ${BoostTouchLogic.DIR}") && it.contains("120|480") })
        // refresh_rate (layar) tidak pernah ditulis
        assertTrue(sh.calls.none { it.contains("refresh_rate") && it.contains("echo") })
    }

    @Test
    fun engine_semuaDitolak_tidakMemasangApaPun() {
        val sh = FakeShell()
        val e = BoostTouchEngine(sh) { "x" }
        sh.files["/proc/bus/input/devices"] = devices
        val probe = BoostTouchLogic.probeCommand(BoostTouchLogic.sysfsDirs(BoostTouchLogic.parseTouchDevices(devices)))
        val p = "/sys/devices/platform/soc/11007000.i2c/i2c-0/0-005d/report_rate"
        sh.rootCmds[probe] = { FakeShell.Out(listOf("$p\t120 ")) }
        sh.rootCmds[BoostTouchLogic.tryCommand(BoostTouchLogic.classify(p, "120 "))] = { FakeShell.Out(listOf("FAIL|$p")) }
        val r = e.enable()
        assertFalse(r.ok)
        assertTrue(sh.calls.none { it.contains("mkdir -p") })
    }

    @Test
    fun engine_tanpaRoot_ditolak() {
        val e = BoostTouchEngine(FakeShell(rootVerified = false)) { "x" }
        assertFalse(e.enable().ok)
        assertFalse(e.disable().ok)
    }
}
