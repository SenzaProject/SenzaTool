package com.senzaproject.senzatools.advanced

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedLogicTest {

    private fun ticks(startMs: Long, count: Int, stepMs: Long) = (0 until count).map { startMs + it * stepMs }

    @Test
    fun samplingRate_250Hz_terbaca250() {
        val m = TouchRateMeter()
        m.startStroke()
        m.addSamples(ticks(1000, 126, 4)) // 4 ms = 250 Hz
        assertEquals(250f, m.currentHz(), 1f)
        assertEquals(250f, m.peakHz, 1f)
        assertEquals(250f, m.averageHz(), 1f)
    }

    @Test
    fun samplingRate_dibatchPerFrame_tetapAkurat() {
        // 120 Hz, dikirim 2 sampel per event (batch)
        val m = TouchRateMeter()
        m.startStroke()
        val all = ticks(0, 121, 8) // 125 Hz nominal (8 ms)
        all.chunked(2).forEach { m.addSamples(it) }
        assertEquals(125f, m.currentHz(), 2f)
    }

    @Test
    fun jedaAntarGoresan_tidakMenurunkanRataRata() {
        val m = TouchRateMeter()
        m.startStroke(); m.addSamples(ticks(0, 51, 10)); m.endStroke()   // 100 Hz
        m.startStroke(); m.addSamples(ticks(60_000, 51, 10)); m.endStroke() // jeda 1 menit
        assertEquals(100f, m.averageHz(), 1f)
    }

    @Test
    fun sedikitSampel_tidakMenjadiPuncak() {
        val m = TouchRateMeter()
        m.startStroke(); m.addSamples(listOf(0L, 3L))
        assertEquals(0f, m.peakHz, 0f)
    }

    @Test
    fun tierDanReset() {
        assertEquals("kelas 120 Hz", TouchRateMeter.tier(120f))
        assertEquals("kelas 240–250 Hz", TouchRateMeter.tier(249f))
        assertEquals("kelas 360 Hz", TouchRateMeter.tier(360f))
        assertEquals("kelas 480 Hz", TouchRateMeter.tier(470f))
        val m = TouchRateMeter(); m.startStroke(); m.addSamples(ticks(0, 20, 4)); m.reset()
        assertEquals(0f, m.currentHz(), 0f); assertEquals(0L, m.totalSamples)
    }

    @Test
    fun meminfo_dihitungBenar() {
        val t = "MemTotal:        5800000 kB\nMemFree:          300000 kB\nMemAvailable:    1400000 kB\nBuffers: 10 kB\nCached: 900000 kB\nSwapTotal: 2000000 kB\nSwapFree: 1500000 kB\n"
        val mi = MemInfo.parse(t)!!
        assertEquals(4_400_000L, mi.usedKb)
        assertEquals(900_000L, mi.cachedKb)
        assertNull(MemInfo.parse("kosong"))
    }

    @Test
    fun ps_digabungPerPaketDanUrut() {
        val out = "RSS NAME\n300000 com.a.game\n120000 com.a.game:push\n500000 com.b.app\n[kthread]\n10 \n90000 com.c\n"
        val top = PsParse.topByRss(out, 2)
        assertEquals("com.b.app", top[0].name)
        assertEquals("com.a.game", top[1].name)
        assertEquals(420000L, top[1].rssKb)
        assertEquals(setOf("com.a.game", "com.c"), PsParse.runningPackages("NAME\ncom.a.game:push\ncom.c\nlain\n", setOf("com.a.game", "com.c", "com.z")))
    }

    private val sample = "D|mtk-dvfsrc-devfreq|4266000000|1866000000|4266000000|1866000000 3733000000 4266000000|userspace|userspace performance\nD|bad name|1|1|1|1|x|y\nnoise\n"

    @Test
    fun devfreq_parse() {
        val n = DevfreqParse.parse(sample)
        assertEquals(1, n.size)
        assertEquals(listOf(1866000000L, 3733000000L, 4266000000L), n[0].freqs)
        assertEquals("4266 MHz", DevfreqParse.label(4266000000L))
        assertEquals("800 MHz", DevfreqParse.label(800_000_000L))
        assertEquals("1866 MHz", DevfreqParse.label(1_866_000L)) // kHz
    }

    @Test
    fun devfreq_skripUrutanBenarDanValidasi() {
        val n = DevfreqParse.parse(sample)[0]
        val s = DevfreqParse.applyScript(n, 3733000000L, 4266000000L)
        assertTrue(s.startsWith("echo 4266000000 > /sys/class/devfreq/mtk-dvfsrc-devfreq/max_freq"))
        assertTrue(s.contains("echo 3733000000 > /sys/class/devfreq/mtk-dvfsrc-devfreq/min_freq"))
        var failed = false
        try { DevfreqParse.applyScript(n, 5L, 4266000000L) } catch (_: IllegalArgumentException) { failed = true }
        assertTrue(failed)
        failed = false
        try { DevfreqParse.applyScript(n, 4266000000L, 1866000000L) } catch (_: IllegalArgumentException) { failed = true }
        assertTrue(failed)
        assertTrue(DevfreqParse.verify(n.copy(min = 1L, max = 2L), 1L, 2L))
        assertFalse(DevfreqParse.verify(null, 1L, 2L))
    }

    @Test
    fun ini_menambahDanMengganti_tanpaMerusakIsiLain() {
        val orig = "[/Script/Engine.Engine]\r\nFoo=1\r\n[SystemSettings]\r\nsg.ShadowQuality=3\r\nr.Other=9\r\n[Lain]\r\nA=B\r\n"
        val set = listOf("sg.ShadowQuality" to "0", "r.MaxAnisotropy" to "2")
        val out = IniMerge.apply(orig, "SystemSettings", set)
        assertTrue(out.contains("sg.ShadowQuality=0"))
        assertFalse(out.contains("sg.ShadowQuality=3"))
        assertTrue(out.contains("r.Other=9"))
        assertTrue(out.contains("[Lain]\r\nA=B"))
        assertTrue(out.contains("Foo=1"))
        assertTrue(IniMerge.contains(out, "SystemSettings", set))
        assertEquals(out, IniMerge.apply(out, "SystemSettings", set)) // idempoten
    }

    @Test
    fun ini_fileKosongDanTolakInputBerbahaya() {
        val out = IniMerge.apply("", "SystemSettings", listOf("t.MaxFPS" to "60"))
        assertEquals("[SystemSettings]\nt.MaxFPS=60\n", out)
        var failed = false
        try { IniMerge.apply("", "SystemSettings", listOf("a;rm -rf" to "1")) } catch (_: IllegalArgumentException) { failed = true }
        assertTrue(failed)
        assertTrue(UePreset.values().all { p -> IniMerge.contains(IniMerge.apply("", "SystemSettings", p.settings), "SystemSettings", p.settings) })
    }

    @Test
    fun warna_netralAdalahIdentitas() {
        val m = ColorGrade.matrix(ColorParams())
        val id = floatArrayOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f)
        for (i in 0..15) assertEquals(id[i], m[i], 1e-5f)
    }

    @Test
    fun warna_saturasiNolMenjadiAbuAbu_barisSamaDenganLuma() {
        val m = ColorGrade.matrix(ColorParams(saturation = 0f))
        for (row in 0..2) { assertEquals(0.2126f, m[row], 1e-4f); assertEquals(0.7152f, m[4 + row], 1e-4f); assertEquals(0.0722f, m[8 + row], 1e-4f) }
    }

    @Test
    fun warna_kontrasMenggeserKeTengah_danBatasDijepit() {
        val m = ColorGrade.matrix(ColorParams(contrast = 1.2f))
        assertEquals(1.2f, m[0], 1e-5f); assertEquals(-0.1f, m[12], 1e-5f)
        // di luar batas dijepit supaya layar tidak bisa jadi hitam total
        val x = ColorGrade.clamp(ColorParams(saturation = 9f, contrast = 0f, red = 0f, green = 0f, blue = 0f))
        assertEquals(2f, x.saturation, 0f); assertEquals(0.7f, x.contrast, 0f); assertEquals(0.7f, x.red, 0f)
    }

    @Test
    fun warna_perintahPakaiTitikDesimal_dan16Float() {
        val c = ColorGrade.applyCommand(ColorParams(saturation = 1.35f))
        assertTrue(c.startsWith("service call SurfaceFlinger 1015 i32 1 f "))
        assertFalse(c.contains(","))
        assertEquals(16, Regex(" f ").findAll(" $c").count())
        assertEquals("service call SurfaceFlinger 1015 i32 0", ColorGrade.RESET_COMMAND)
    }

    @Test
    fun serviceCall_hasil() {
        assertEquals(true, ColorGrade.serviceOk("Result: Parcel(00000000 '....')"))
        assertEquals(true, ColorGrade.serviceOk("Result: Parcel(\n  0x00000000: 00000000 00000000 '........')"))
        assertEquals(false, ColorGrade.serviceOk("Result: Parcel(ffffffb6 '....')"))
        assertEquals(false, ColorGrade.serviceOk("Service SurfaceFlinger does not exist"))
        assertNull(ColorGrade.serviceOk("???"))
    }
}
