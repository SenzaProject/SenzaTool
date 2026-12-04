package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.analyzer.system.SelinuxAnalyzer
import com.senzaproject.senzatools.platform.root.FixSpecs
import com.senzaproject.senzatools.platform.root.SelinuxFixEngine
import com.senzaproject.senzatools.platform.root.FixRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelinuxFixTest {

    private fun avc(id: Int, s: String, t: String, c: String, perms: String, comm: String = "x") =
        "[ 12.3] type=1400 audit(1700000000.${"%03d".format(id)}:$id): avc:  denied  { $perms } for pid=${id + 100} comm=\"$comm\" " +
            "scontext=u:r:$s:s0 tcontext=u:object_r:$t:s0 tclass=$c permissive=0"

    @Test fun selectsOnlyHotspotRelatedDenials() {
        val log = listOf(
            avc(1, "hal_wifi_hostapd_default", "netd", "unix_stream_socket", "connectto", "hostapd"),
            avc(2, "netd", "wifi_data_file", "file", "write read"),
            avc(3, "untrusted_app", "wifi_data_file", "file", "read"),
            avc(4, "su", "wifi_data_file", "file", "read"),
            avc(5, "surfaceflinger", "gpu_device", "chr_file", "ioctl")
        ).joinToString("\n")
        val rules = FixRules.select(FixSpecs.HOTSPOT, SelinuxAnalyzer.parse(log))
        assertEquals(2, rules.size)
        assertTrue(rules.contains("allow hal_wifi_hostapd_default netd unix_stream_socket { connectto }"))
        assertTrue(rules.contains("allow netd wifi_data_file file { read write }"))
    }

    @Test fun rejectsUnsafeNamesBeforeTheyReachTheShell() {
        assertTrue(FixRules.valid("allow netd wifi_data_file file { read write }"))
        assertFalse(FixRules.valid("allow netd wifi_data_file file { read }; rm -rf /"))
        assertFalse(FixRules.valid("allow netd x\$(id) file { read }"))
        assertFalse(FixRules.valid("bogus"))
    }

    @Test fun mergeKeepsValidOldRulesWithoutDuplicates() {
        val old = listOf("allow a b file { read }", "garbage; reboot")
        val merged = FixRules.merge(old, listOf("allow a b file { read }", "allow c d file { write }"))
        assertEquals(listOf("allow a b file { read }", "allow c d file { write }"), merged)
    }

    @Test fun bootScriptReadsRulesFileAndIsRerunnable() {
        val s = SelinuxFixEngine.bootScript(FixSpecs.HOTSPOT)
        assertTrue(s.startsWith("#!/system/bin/sh"))
        assertTrue(s.contains("D=/data/adb/senza_hotspot"))
        assertTrue(s.contains("--live"))
        assertTrue(s.contains("sepolicy apply"))   // KernelSU Next / KowSU / FinaSU
    }

    @Test fun startNeedsRoot() {
        val r = SelinuxFixEngine(FakeShell(rootVerified = false), FixSpecs.HOTSPOT).start()
        assertFalse(r.ok)
    }

    @Test fun nfcSpecSelectsNfcDenialsOnly() {
        val log = listOf(
            avc(1, "hal_nfc_default", "nfc_data_file", "file", "read open"),
            avc(2, "system_server", "nfc_prop", "file", "read"),
            avc(3, "hal_wifi_hostapd_default", "netd", "unix_stream_socket", "connectto"),
            avc(4, "surfaceflinger", "gpu_device", "chr_file", "ioctl")
        ).joinToString("\n")
        val rules = FixRules.select(FixSpecs.NFC, SelinuxAnalyzer.parse(log))
        assertEquals(2, rules.size)
        assertFalse(rules.any { it.contains("hostapd") })
    }

    @Test fun nfcBootScriptRestartsNfcServiceAfterPatch() {
        val s = SelinuxFixEngine.bootScript(FixSpecs.NFC)
        assertTrue(s.contains("D=/data/adb/senza_nfc"))
        assertTrue(s.contains("ctl.restart"))
    }

    @Test fun strongModeAddsPermissiveDomainsAndWindowRules() {
        val den = SelinuxAnalyzer.parse(listOf(
            avc(1, "hal_wifi_hostapd_default", "netd", "unix_stream_socket", "connectto", "hostapd"),
            avc(2, "netd", "wifi_data_file", "file", "read"),
            avc(3, "surfaceflinger", "gpu_device", "chr_file", "ioctl"),
            avc(4, "untrusted_app", "gpu_device", "chr_file", "ioctl")
        ).joinToString("\n"))
        val perm = FixRules.permissiveDomains(FixSpecs.HOTSPOT, den)
        assertEquals(listOf("permissive hal_wifi_hostapd_default"), perm)   // netd tidak pernah dijadikan permissive
        val win = FixRules.selectWindow(den)
        assertTrue(win.any { it.contains("surfaceflinger") })
        assertFalse(win.any { it.contains("untrusted_app") })
        assertTrue(FixRules.valid("permissive hal_wifi_hostapd_default"))
        assertFalse(FixRules.valid("permissive x; reboot"))
    }
}
