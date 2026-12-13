package com.example

import com.example.data.PinRecoveryRoute
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round one: a forgotten PIN on the gated build must not be a dead end.
 *
 * What would have to break for these tests to fail: the gated build refusing a server admin token
 * (which is what it did, because the recovery only ever checked offline admin tokens), the offline
 * edition being sent to the server for a token the server has never seen, or a build with no server
 * address pretending it can verify one.
 */
class PinRecoveryRouteTest {

    @Test
    fun `the gated build with a server falls back to the server admin token`() {
        assertEquals(
            PinRecoveryRoute.Route.SERVER_ADMIN_TOKEN,
            PinRecoveryRoute.afterOfflineRejection(licenseGateEnabled = true, serverConfigured = true)
        )
    }

    @Test
    fun `a gated build with no server address says so instead of failing silently`() {
        assertEquals(
            PinRecoveryRoute.Route.REFUSED,
            PinRecoveryRoute.afterOfflineRejection(licenseGateEnabled = true, serverConfigured = false)
        )
    }

    @Test
    fun `the offline edition never sends its admin token to a server it does not have`() {
        assertEquals(
            PinRecoveryRoute.Route.REFUSED,
            PinRecoveryRoute.afterOfflineRejection(licenseGateEnabled = false, serverConfigured = true)
        )
    }
}
