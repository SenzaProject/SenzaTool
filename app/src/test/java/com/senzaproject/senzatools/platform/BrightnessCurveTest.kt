package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.platform.root.BrightnessCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightnessCurveTest {

    @Test
    fun gelapGapKeMinimum_terangSekaliKeMaksimum() {
        assertEquals(15, BrightnessCurve.map(0f, 15, 255, 1.6f))
        assertEquals(255, BrightnessCurve.map(BrightnessCurve.MAX_LUX, 15, 255, 1.6f))
        assertEquals(255, BrightnessCurve.map(500_000f, 15, 255, 1.6f))
    }

    @Test
    fun ruanganGelapTotalMentokDiMinimum() {
        assertEquals(1, BrightnessCurve.map(0f, 1, 255, 1.6f))
        assertEquals(1, BrightnessCurve.map(BrightnessCurve.DARK_LUX, 1, 255, 1.6f))
    }

    @Test
    fun naikTerusSeiringCahaya() {
        var prev = -1
        for (lux in listOf(0f, 1f, 5f, 20f, 100f, 400f, 1000f, 5000f, 20000f)) {
            val v = BrightnessCurve.map(lux, 10, 255, 1.6f)
            assertTrue("lux $lux harus >= sebelumnya", v >= prev)
            prev = v
        }
    }

    @Test
    fun gammaBesarLebihRedupDiRuangan() {
        val hemat = BrightnessCurve.map(150f, 10, 255, 2.0f)
        val terang = BrightnessCurve.map(150f, 10, 255, 1.25f)
        assertTrue(hemat < terang)
    }

    @Test
    fun luxNegatifDiperlakukanNol() {
        assertEquals(BrightnessCurve.map(0f, 10, 255, 1.6f), BrightnessCurve.map(-5f, 10, 255, 1.6f))
    }
}
