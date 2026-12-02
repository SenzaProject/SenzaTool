package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.license.LicenseCheck
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.LocalDate
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseCheckTest {
    private val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pub = Base64.getEncoder().encodeToString(kp.public.encoded)
    private val day = LocalDate.of(2027, 1, 2).toEpochDay()

    private fun issue(deviceId: String, ymd: String = "20270102"): String {
        val s = Signature.getInstance("SHA256withECDSA")
        s.initSign(kp.private)
        s.update(LicenseCheck.message(deviceId, ymd))
        return LicenseCheck.PREFIX + ymd + "-" + Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign())
    }

    @Test fun deviceIdFormat() {
        val id = LicenseCheck.deviceIdFrom("abc123")
        assertEquals(16, id.length)
        assertEquals(id, LicenseCheck.deviceIdFrom("abc123"))
        assertTrue(id != LicenseCheck.deviceIdFrom("abc124"))
        assertEquals(id, LicenseCheck.normalizeId(LicenseCheck.pretty(id)))
    }

    @Test fun validKeyReturnsExpiry() {
        val id = LicenseCheck.deviceIdFrom("device-1")
        val key = issue(id)
        assertEquals(day, LicenseCheck.verify(pub, id, key))
        assertEquals(day, LicenseCheck.verify(pub, LicenseCheck.pretty(id), key.chunked(20).joinToString("\n")))
    }

    @Test fun keyBoundToDevice() {
        val key = issue(LicenseCheck.deviceIdFrom("device-1"))
        assertNull(LicenseCheck.verify(pub, LicenseCheck.deviceIdFrom("device-2"), key))
    }

    @Test fun expiryCannotBeEdited() {
        val id = LicenseCheck.deviceIdFrom("device-1")
        val key = issue(id, "20270102")
        assertNull(LicenseCheck.verify(pub, id, key.replace("SP2-20270102-", "SP2-20990101-")))
    }

    @Test fun expiryWindow() {
        val endOfDay = (day + 1) * 86_400_000L
        assertTrue(LicenseCheck.isActive(day, endOfDay - 1))
        assertFalse(LicenseCheck.isActive(day, endOfDay))
        assertEquals(1L, LicenseCheck.daysLeft(day, day * 86_400_000L + 5_000))
        assertEquals(0L, LicenseCheck.daysLeft(day, endOfDay))
    }

    @Test fun garbageRejected() {
        val id = LicenseCheck.deviceIdFrom("device-1")
        assertNull(LicenseCheck.verify(pub, id, ""))
        assertNull(LicenseCheck.verify(pub, id, "SP2-AAAA"))
        assertNull(LicenseCheck.verify(pub, id, "SP1-" + issue(id).removePrefix("SP2-")))
        assertNull(LicenseCheck.verify("GANTI_DENGAN_KUNCI_PUBLIK", id, issue(id)))
        assertFalse(LicenseCheck.publicKeyValid("GANTI_DENGAN_KUNCI_PUBLIK"))
        assertTrue(LicenseCheck.publicKeyValid(pub))
    }
}
