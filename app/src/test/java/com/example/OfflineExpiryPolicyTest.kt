package com.example

import com.example.security.OfflineExpiryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round two, security: the token's own expiry.
 *
 * What would have to break for these tests to fail: a token past its expiry being treated as active,
 * the grace window not being a week, a warning being due more than once a day, or a token issued
 * without an expiry (the admin case) being treated as expired.
 */
class OfflineExpiryPolicyTest {

    private val day = 24L * 60L * 60L * 1000L
    private val issued = 1_700_000_000_000L
    private val expires = issued + 30 * day

    @Test
    fun `a token inside its dates is active`() {
        assertEquals(OfflineExpiryPolicy.State.ACTIVE, OfflineExpiryPolicy.state(expires, issued))
        assertEquals(OfflineExpiryPolicy.State.ACTIVE, OfflineExpiryPolicy.state(expires, expires - 1))
    }

    @Test
    fun `the day it expires starts the grace window, not the end`() {
        assertEquals(OfflineExpiryPolicy.State.GRACE, OfflineExpiryPolicy.state(expires, expires))
        assertEquals(OfflineExpiryPolicy.State.GRACE, OfflineExpiryPolicy.state(expires, expires + 6 * day))
    }

    @Test
    fun `a week after expiry it is expired`() {
        assertEquals(OfflineExpiryPolicy.State.EXPIRED, OfflineExpiryPolicy.state(expires, expires + 7 * day))
        assertEquals(OfflineExpiryPolicy.State.EXPIRED, OfflineExpiryPolicy.state(expires, expires + 60 * day))
    }

    @Test
    fun `a token with no expiry is active, because only the admin kind may be issued that way`() {
        assertEquals(OfflineExpiryPolicy.State.ACTIVE, OfflineExpiryPolicy.state(0L, issued + 900 * day))
    }

    @Test
    fun `a warning is due once a day, not once a minute`() {
        assertTrue(OfflineExpiryPolicy.warningDue(lastWarnedAtMs = 0L, nowMs = expires))
        assertFalse(OfflineExpiryPolicy.warningDue(lastWarnedAtMs = expires, nowMs = expires + day - 1))
        assertTrue(OfflineExpiryPolicy.warningDue(lastWarnedAtMs = expires, nowMs = expires + day))
    }

    @Test
    fun `the days left in the grace window count up to seven and stop at zero`() {
        assertEquals(7L, OfflineExpiryPolicy.daysLeftInGrace(expires, expires))
        assertEquals(1L, OfflineExpiryPolicy.daysLeftInGrace(expires, expires + 6 * day + 1))
        assertEquals(0L, OfflineExpiryPolicy.daysLeftInGrace(expires, expires + 8 * day))
    }
}
