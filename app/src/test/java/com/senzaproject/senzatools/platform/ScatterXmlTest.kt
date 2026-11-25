package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.platform.flashtool.ScatterFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScatterXmlTest {

    @Test
    fun parsesChildElementStyle() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <scatter>
              <general><platform>MT6789</platform><project>x6882</project><storage>EMMC</storage><config_version>V1.1.2</config_version></general>
              <partitions>
                <partition>
                  <partition_index>SYS1</partition_index><partition_name>boot</partition_name>
                  <file_name>boot.img</file_name><is_download>true</is_download>
                  <linear_start_addr>0x4000000</linear_start_addr><partition_size>0x2000000</partition_size><region>EMMC_USER</region>
                </partition>
                <partition>
                  <partition_name>userdata</partition_name><file_name>userdata.img</file_name><is_download>false</is_download>
                  <partition_size>0x100000000</partition_size>
                </partition>
              </partitions>
            </scatter>
        """.trimIndent()
        val r = ScatterFile.parse(xml) as ScatterFile.Result.Ok
        assertEquals("MT6789", r.scatter.platform)
        assertEquals("EMMC", r.scatter.storage)
        assertEquals(2, r.scatter.partitions.size)
        val boot = r.scatter.partitions.first { it.name == "boot" }
        assertEquals(0x2000000L, boot.size)
        assertEquals(0x4000000L, boot.linearStart)
        assertTrue(boot.flashable)
        assertEquals(listOf("boot"), r.scatter.partitions.filter { it.flashable }.map { it.name })
        assertEquals(0x100000000L, r.scatter.partitions.first { it.name == "userdata" }.size)
    }

    @Test
    fun parsesAttributeStyle() {
        val xml = """<flash platform="MT6789"><part name="vbmeta" file="vbmeta.img" size="0x80000" start="0x1000"/></flash>"""
        val r = ScatterFile.parse(xml) as ScatterFile.Result.Ok
        assertEquals("MT6789", r.scatter.platform)
        val p = r.scatter.partitions.single()
        assertEquals("vbmeta", p.name)
        assertEquals("vbmeta.img", p.fileName)
        assertEquals(0x80000L, p.size)
    }

    @Test
    fun rejectsBrokenOrEmptyXml() {
        assertTrue(ScatterFile.parse("<a><b></a>") is ScatterFile.Result.Error)
        assertTrue(ScatterFile.parse("<scatter><x>1</x></scatter>") is ScatterFile.Result.Error)
    }
}
