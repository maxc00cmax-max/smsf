package com.example

import com.example.data.OfflineLaunchGate
import com.example.security.OfflineExpiryPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The door to the token screen, and the door back when the token runs out.
 *
 * What would have to break for these tests to fail: the ungated build losing its only way into the
 * offline edition (the build opens on the dashboard and never shows the activation screen), an
 * activated install growing a second door into activation, or a lapsed token having no route to the
 * renewal screen, which would leave forwarding stopped with nothing she could do about it.
 */
class OfflineTokenEntryTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun `the ungated lifetime build hides the token entry`() {
        assertFalse(
            OfflineLaunchGate.offlineTokenEntryVisible(
                licenseGateEnabled = false,
                offlineEdition = false,
                renewalDue = false
            )
        )
    }

    @Test
    fun `the gated build does not, because its activation screen already takes the token`() {
        assertFalse(
            OfflineLaunchGate.offlineTokenEntryVisible(
                licenseGateEnabled = true,
                offlineEdition = false,
                renewalDue = false
            )
        )
    }

    @Test
    fun `an activated install has no second door into activation`() {
        assertFalse(
            OfflineLaunchGate.offlineTokenEntryVisible(
                licenseGateEnabled = false,
                offlineEdition = true,
                renewalDue = false
            )
        )
    }

    @Test
    fun `a lapsed token brings the entry back, because renewal is the only way forward`() {
        assertTrue(
            OfflineLaunchGate.offlineTokenEntryVisible(
                licenseGateEnabled = false,
                offlineEdition = true,
                renewalDue = true
            )
        )
    }

    @Test
    fun `renewal is not due while the token is running or inside its grace week`() {
        assertFalse(OfflineLaunchGate.renewalDue(now + day, now))
        assertFalse(OfflineLaunchGate.renewalDue(now - day, now))
        // The last moment of the grace week is still a warning, not a stop.
        assertFalse(OfflineLaunchGate.renewalDue(now - 7 * day + 1000L, now))
    }

    @Test
    fun `renewal is due once the date and the whole grace week have passed`() {
        assertTrue(OfflineLaunchGate.renewalDue(now - 7 * day, now))
        assertTrue(OfflineLaunchGate.renewalDue(now - 30 * day, now))
    }

    @Test
    fun `a token with no expiry never asks for renewal, because the admin kind is the only one allowed that`() {
        assertFalse(OfflineLaunchGate.renewalDue(0L, now))
        assertFalse(OfflineLaunchGate.renewalDue(-1L, now))
    }

    @Test
    fun `the grace week is a week, so the boundary is the policy's and not a second copy of it`() {
        val expiry = now - OfflineExpiryPolicy.GRACE_MS
        assertTrue(OfflineLaunchGate.renewalDue(expiry, now))
        assertFalse(OfflineLaunchGate.renewalDue(expiry + 1, now))
    }
}
