package com.senzaproject.senzatools.platform

import com.senzaproject.senzatools.license.LicenseCheck
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseCheckTest {
    private val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pub = Base64.getEncoder().encodeToString(kp.public.encoded)

    private fun issue(deviceId: String): String {
        val s = Signature.getInstance("SHA256withECDSA")
        s.initSign(kp.private)
        s.update(LicenseCheck.message(deviceId))
        return LicenseCheck.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign())
    }

    @Test fun deviceIdFormat() {
        val id = LicenseCheck.deviceIdFrom("abc123")
        assertEquals(16, id.length)
        assertEquals(id, LicenseCheck.deviceIdFrom("abc123"))
        assertTrue(id != LicenseCheck.deviceIdFrom("abc124"))
        assertEquals(id, LicenseCheck.normalizeId(LicenseCheck.pretty(id)))
    }

    @Test fun validKeyAccepted() {
        val id = LicenseCheck.deviceIdFrom("device-1")
        val key = issue(id)
        assertTrue(LicenseCheck.verify(pub, id, key))
        assertTrue(LicenseCheck.verify(pub, LicenseCheck.pretty(id), key.chunked(20).joinToString("\n")))
    }

    @Test fun keyBoundToDevice() {
        val key = issue(LicenseCheck.deviceIdFrom("device-1"))
        assertFalse(LicenseCheck.verify(pub, LicenseCheck.deviceIdFrom("device-2"), key))
    }

    @Test fun garbageRejected() {
        val id = LicenseCheck.deviceIdFrom("device-1")
        assertFalse(LicenseCheck.verify(pub, id, ""))
        assertFalse(LicenseCheck.verify(pub, id, "SP1-AAAA"))
        assertFalse(LicenseCheck.verify("GANTI_DENGAN_KUNCI_PUBLIK", id, issue(id)))
        assertFalse(LicenseCheck.publicKeyValid("GANTI_DENGAN_KUNCI_PUBLIK"))
        assertTrue(LicenseCheck.publicKeyValid(pub))
    }
}
