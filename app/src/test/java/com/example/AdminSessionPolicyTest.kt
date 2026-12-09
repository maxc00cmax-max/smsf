package com.example

import com.example.security.AdminSessionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class AdminSessionPolicyTest {

    @Test
    fun `the typed admin token is normalised the way the server verifies it`() {
        assertEquals("ADMSHIELD1234ABCD5678", AdminSessionPolicy.normalizeToken("adm-shield-1234-abcd-5678"))
        assertEquals("ADMSHIELD1234ABCD5678", AdminSessionPolicy.normalizeToken("  ADM SHIELD 1234 ABCD 5678  "))
        assertEquals("ADMSHIELD1234ABCD5678", AdminSessionPolicy.normalizeToken("توكين الأدمن: ADM-SHIELD-1234-ABCD-5678"))
        assertEquals("ADM1234", AdminSessionPolicy.normalizeToken("ADM-١٢٣٤"))
        assertEquals("ADM1234", AdminSessionPolicy.normalizeToken("ADM\u2013\u06F1\u06F2\u06F3\u06F4"))
        assertEquals("ADMSHIELD", AdminSessionPolicy.normalizeToken("\u200FADM\u200E-SHIELD\u200F"))
    }

    @Test
    fun `only a token with enough substance is treated as an admin login`() {
        assertFalse(AdminSessionPolicy.isTokenShaped(""))
        assertFalse(AdminSessionPolicy.isTokenShaped("1234567"))
        assertTrue(AdminSessionPolicy.isTokenShaped("12345678"))
        assertTrue(AdminSessionPolicy.isTokenShaped("ADM-SHIELD-1234"))
    }

    @Test
    fun `a session is usable until it is nearly expired`() {
        val now = 1_750_000_000_000L
        assertFalse(AdminSessionPolicy.isUsableSession(null, now + 1_800_000L, now))
        assertFalse(AdminSessionPolicy.isUsableSession("", now + 1_800_000L, now))
        assertFalse(AdminSessionPolicy.isUsableSession("s".repeat(43), 0L, now))
        assertFalse(AdminSessionPolicy.isUsableSession("s".repeat(43), now - 1L, now))
        assertFalse(AdminSessionPolicy.isUsableSession("s".repeat(43), now + 60_000L, now))
        assertTrue(AdminSessionPolicy.isUsableSession("s".repeat(43), now + 1_800_000L, now))
    }

    @Test
    fun `remaining time rounds up and never goes negative`() {
        val now = 1_750_000_000_000L
        assertEquals(0L, AdminSessionPolicy.remainingSeconds(now - 5_000L, now))
        assertEquals(1L, AdminSessionPolicy.remainingSeconds(now + 200L, now))
        assertEquals(30L, AdminSessionPolicy.remainingSeconds(now + 29_500L, now))
        assertEquals("انتهت الجلسة", AdminSessionPolicy.sessionLabel(now - 1L, now))
        assertEquals("الجلسة صالحة 29 دقيقة", AdminSessionPolicy.sessionLabel(now + 1_790_000L, now))
    }

    @Test
    fun `a request id is url safe, unique enough, and the shape the server accepts`() {
        val ids = (1..200).map { AdminSessionPolicy.newRequestId() }.toSet()
        assertEquals(200, ids.size)
        for (id in ids) {
            assertTrue(AdminSessionPolicy.isRequestIdShaped(id))
            assertTrue(id.length >= 8 && id.length <= 64)
            assertTrue(id.none { it == '+' || it == '/' || it == '=' })
        }
    }

    @Test
    fun `a request id built from fixed bytes is deterministic`() {
        val fixed = object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) {
                for (index in bytes.indices) bytes[index] = index.toByte()
            }
        }
        assertEquals(AdminSessionPolicy.newRequestId(fixed), AdminSessionPolicy.newRequestId(fixed))
        assertTrue(AdminSessionPolicy.isRequestIdShaped(AdminSessionPolicy.newRequestId(fixed)))
    }

    @Test
    fun `a malformed request id is refused`() {
        assertFalse(AdminSessionPolicy.isRequestIdShaped("short"))
        assertFalse(AdminSessionPolicy.isRequestIdShaped("has space in it"))
        assertFalse(AdminSessionPolicy.isRequestIdShaped("a".repeat(65)))
    }
}
