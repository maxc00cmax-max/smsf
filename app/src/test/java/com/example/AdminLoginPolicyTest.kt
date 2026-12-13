package com.example

import com.example.data.AdminLoginPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round one: the admin login itself, which is the thing she named.
 *
 * What would have to break for these tests to fail: a blank token reaching the network instead of
 * being refused on the phone, a login attempted on a build with no server address (which is exactly
 * what looked like "the panel does not open"), or a pasted token carrying an invisible format
 * character that the server then refuses even though it looks right on screen.
 *
 * The accept path is not here on purpose: whether a token is the right one is the server's answer,
 * and it is proved against the live backend rather than against a stub.
 */
class AdminLoginPolicyTest {

    @Test
    fun `an empty token is refused before any network call`() {
        val verdict = AdminLoginPolicy.check(token = "", serverConfigured = true)
        assertEquals(AdminLoginPolicy.REASON_EMPTY_TOKEN, (verdict as AdminLoginPolicy.Verdict.Refused).reason)
    }

    @Test
    fun `a token of spaces and marks is empty, not a token`() {
        val verdict = AdminLoginPolicy.check(token = AdminLoginPolicy.sanitize("  \u200F \u200B "), serverConfigured = true)
        assertTrue(verdict is AdminLoginPolicy.Verdict.Refused)
    }

    @Test
    fun `no server address is its own refusal, and it says so rather than failing later`() {
        val verdict = AdminLoginPolicy.check(token = "abcd-1234", serverConfigured = false)
        assertEquals(AdminLoginPolicy.REASON_NO_SERVER, (verdict as AdminLoginPolicy.Verdict.Refused).reason)
    }

    @Test
    fun `a licence token pasted into the admin field is named, not sent to the server`() {
        val verdict = AdminLoginPolicy.check(
            token = "HF1.abc.def",
            serverConfigured = true,
            looksLikeLicenceToken = true
        )
        assertEquals(AdminLoginPolicy.REASON_LICENCE_TOKEN, (verdict as AdminLoginPolicy.Verdict.Refused).reason)
    }

    @Test
    fun `an offline edition token is named as belonging to the other screen`() {
        val verdict = AdminLoginPolicy.check(
            token = "smsf1.abc.def",
            serverConfigured = true,
            looksLikeOfflineToken = true
        )
        assertEquals(AdminLoginPolicy.REASON_OFFLINE_TOKEN, (verdict as AdminLoginPolicy.Verdict.Refused).reason)
    }

    @Test
    fun `something too short to be an admin token is refused before the network`() {
        val verdict = AdminLoginPolicy.check(token = "ab", serverConfigured = true, tokenShaped = false)
        assertEquals(AdminLoginPolicy.REASON_SHAPE, (verdict as AdminLoginPolicy.Verdict.Refused).reason)
    }

    @Test
    fun `a token with an address goes to the server`() {
        assertTrue(AdminLoginPolicy.check(token = "abcd-1234", serverConfigured = true) is AdminLoginPolicy.Verdict.Ready)
    }

    @Test
    fun `pasted invisible characters are stripped and the ends trimmed`() {
        val pasted = "\u200B\u200Fabcd-1234\u200E \u00A0"
        assertEquals("abcd-1234", AdminLoginPolicy.sanitize(pasted))
    }

    @Test
    fun `an ordinary token is left exactly as it was typed`() {
        assertEquals("3F7A-91C2-0B4D", AdminLoginPolicy.sanitize("3F7A-91C2-0B4D"))
    }
}
