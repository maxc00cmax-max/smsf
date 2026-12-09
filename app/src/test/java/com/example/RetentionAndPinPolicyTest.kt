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
}
