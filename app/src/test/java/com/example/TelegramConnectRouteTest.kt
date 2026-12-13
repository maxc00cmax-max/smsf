package com.example

import com.example.data.TelegramConnectRoute
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round one of the ten: the gated build gets the direct Telegram route the no-login build has.
 *
 * What would have to break for these tests to fail: a chat picked from the direct list being handed
 * to the server call in the gated build (which would look for a licence token the direct route never
 * used, and leave her with no way to finish connecting), the no-login build losing its direct route,
 * or a fresh attempt in the gated build being treated as direct before she has chosen it.
 */
class TelegramConnectRouteTest {

    @Test
    fun `a pick that started on the direct route finishes on the direct route`() {
        assertTrue(TelegramConnectRoute.usesDirect(licenseGateEnabled = true, directRouteChosen = true))
        assertTrue(TelegramConnectRoute.usesDirect(licenseGateEnabled = false, directRouteChosen = true))
    }

    @Test
    fun `the no-login build always finishes directly, because it has no licence to identify the shop`() {
        assertTrue(TelegramConnectRoute.usesDirect(licenseGateEnabled = false, directRouteChosen = false))
    }

    @Test
    fun `the gated build keeps the server route when she did not choose the direct one`() {
        assertFalse(TelegramConnectRoute.usesDirect(licenseGateEnabled = true, directRouteChosen = false))
    }
}
