package com.example

import com.example.data.AdminEntryPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The admin door and the end of an admin session.
 *
 * What would have to break for these tests to fail: the ungated build losing its only way into the
 * admin panel (it opens on the dashboard and never shows the activation screen), the gated build
 * growing a second door into the same session, or an expired session leaving her on a panel whose
 * every button fails.
 */
class AdminEntryPolicyTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `the ungated lifetime build hides the admin door`() {
        assertFalse(AdminEntryPolicy.entryVisible(licenseGateEnabled = false))
    }

    @Test
    fun `the gated build does not, because its activation screen already takes the admin token`() {
        assertFalse(AdminEntryPolicy.entryVisible(licenseGateEnabled = true))
    }

    @Test
    fun `a live session is not expired`() {
        assertFalse(AdminEntryPolicy.sessionExpired(now + 60_000L, now))
    }

    @Test
    fun `a session expires exactly at its expiry time, not a moment later`() {
        assertTrue(AdminEntryPolicy.sessionExpired(now, now))
        assertTrue(AdminEntryPolicy.sessionExpired(now - 1L, now))
    }

    @Test
    fun `no session at all counts as expired, so the app asks rather than showing a dead panel`() {
        assertTrue(AdminEntryPolicy.sessionExpired(0L, now))
        assertTrue(AdminEntryPolicy.sessionExpired(-1L, now))
    }
}
