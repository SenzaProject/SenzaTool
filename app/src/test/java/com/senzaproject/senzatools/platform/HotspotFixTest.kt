package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.analyzer.system.SelinuxAnalyzer
import com.senzaproject.senzatools.platform.root.HotspotFixEngine
import com.senzaproject.senzatools.platform.root.HotspotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotFixTest {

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
        val rules = HotspotRules.select(SelinuxAnalyzer.parse(log))
        assertEquals(2, rules.size)
        assertTrue(rules.contains("allow hal_wifi_hostapd_default netd unix_stream_socket { connectto }"))
        assertTrue(rules.contains("allow netd wifi_data_file file { read write }"))
    }

    @Test fun rejectsUnsafeNamesBeforeTheyReachTheShell() {
        assertTrue(HotspotRules.valid("allow netd wifi_data_file file { read write }"))
        assertFalse(HotspotRules.valid("allow netd wifi_data_file file { read }; rm -rf /"))
        assertFalse(HotspotRules.valid("allow netd x\$(id) file { read }"))
        assertFalse(HotspotRules.valid("bogus"))
    }

    @Test fun mergeKeepsValidOldRulesWithoutDuplicates() {
        val old = listOf("allow a b file { read }", "garbage; reboot")
        val merged = HotspotRules.merge(old, listOf("allow a b file { read }", "allow c d file { write }"))
        assertEquals(listOf("allow a b file { read }", "allow c d file { write }"), merged)
    }

    @Test fun bootScriptReadsRulesFileAndIsRerunnable() {
        val s = HotspotFixEngine.bootScript()
        assertTrue(s.startsWith("#!/system/bin/sh"))
        assertTrue(s.contains("D=/data/adb/senza_hotspot"))
        assertTrue(s.contains("--live"))
    }

    @Test fun startNeedsRoot() {
        val r = HotspotFixEngine(FakeShell(rootVerified = false)).start()
        assertFalse(r.ok)
    }
}
