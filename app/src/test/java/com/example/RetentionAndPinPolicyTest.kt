package com.example

import com.example.data.RetentionPolicy
import com.example.security.ApkSignaturePins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two policies that decide what is kept on the phone and which build it trusts. */
class RetentionAndPinPolicyTest {

    private val day = RetentionPolicy.DAY_MS

    @Test
    fun `the retention cutoff moves with the configured window`() {
        val now = 100L * day
        assertEquals(93L * day, RetentionPolicy.cutoffMs(now, 7))
        assertEquals(70L * day, RetentionPolicy.cutoffMs(now, 30))
    }

    @Test
    fun `the window is clamped to something sane`() {
        assertEquals(RetentionPolicy.MIN_RETENTION_DAYS, RetentionPolicy.normalizedDays(0))
        assertEquals(RetentionPolicy.MIN_RETENTION_DAYS, RetentionPolicy.normalizedDays(-4))
        assertEquals(RetentionPolicy.MAX_RETENTION_DAYS, RetentionPolicy.normalizedDays(5_000))
        assertEquals(7, RetentionPolicy.normalizedDays(7))
        assertEquals(
            RetentionPolicy.cutoffMs(1_000L * day, RetentionPolicy.MAX_RETENTION_DAYS),
            RetentionPolicy.cutoffMs(1_000L * day, 5_000)
        )
    }

    @Test
    fun `a redacted body is recognisable so the log can say why it is empty`() {
        assertTrue(RetentionPolicy.isRedacted(RetentionPolicy.REDACTED_BODY))
        assertTrue(RetentionPolicy.isRedacted("  ${RetentionPolicy.REDACTED_BODY} "))
        assertFalse(RetentionPolicy.isRedacted("تم استلام 250 جنيه"))
    }

    @Test
    fun `no pins means no signature check, never a blanket rejection`() {
        assertFalse(ApkSignaturePins.isMismatch(emptySet(), "AA:BB"))
    }

    @Test
    fun `an unreadable signature is not treated as tampering`() {
        val pins = setOf("AA:BB")
        assertFalse(ApkSignaturePins.isMismatch(pins, ApkSignaturePins.UNAVAILABLE))
        assertFalse(ApkSignaturePins.isMismatch(pins, ""))
    }

    @Test
    fun `the installed certificate is compared case and spacing insensitively`() {
        val pins = setOf("AB:25:A7:36")
        assertFalse(ApkSignaturePins.isMismatch(pins, "ab:25:a7:36"))
        assertFalse(ApkSignaturePins.isMismatch(pins, " AB:25:A7:36 "))
        assertTrue(ApkSignaturePins.isMismatch(pins, "AB:25:A7:37"))
    }

    @Test
    fun `a rotation can trust the old and the new certificate at once`() {
        val rotation = setOf("OLD:CERT", "NEW:CERT")
        assertFalse(ApkSignaturePins.isMismatch(rotation, "NEW:CERT"))
        assertFalse(ApkSignaturePins.isMismatch(rotation, "OLD:CERT"))
        assertTrue(ApkSignaturePins.isMismatch(rotation, "SOMETHING:ELSE"))
    }

    @Test
    fun `debug builds are never pinned`() {
        assertTrue(ApkSignaturePins.expectedHashes(isDebugBuild = true).isEmpty())
        assertFalse(ApkSignaturePins.expectedHashes(isDebugBuild = false).isEmpty())
    }

    @Test
    fun `release pins accept both old and new certificates and reject any other fingerprint`() {
        val releasePins = ApkSignaturePins.expectedHashes(isDebugBuild = false)
        val oldCert = "AB:25:A7:36:E1:F8:73:59:71:44:AE:B3:1A:65:8A:CE:4D:91:DE:E8:F9:36:3B:77:6F:27:DA:BC:EA:38:43:C4"
        val newCert = "69:E0:72:23:9F:8F:7D:D9:58:BE:CE:2A:3E:64:2D:4A:DB:EA:69:80:54:1A:65:0F:3A:4D:E4:1C:A3:AF:25:3B"
        val unknownCert = "11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00"

        assertEquals(2, releasePins.size)
        assertFalse(ApkSignaturePins.isMismatch(releasePins, oldCert))
        assertFalse(ApkSignaturePins.isMismatch(releasePins, newCert))
        assertTrue(ApkSignaturePins.isMismatch(releasePins, unknownCert))
    }
}
