package com.example

import com.example.data.OfflineLaunchGate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The order she asked for: token, then permissions, then the PIN, then the app.
 *
 * What would have to break for these tests to fail: an activated install reaching the dashboard
 * without a PIN being set or entered, the permissions being skipped before the PIN is chosen, or a
 * normal (non offline) install being pushed into the offline flow.
 */
class OfflineLaunchGateTest {

    @Test
    fun `a normal install still starts at the token screen`() {
        assertEquals(
            OfflineLaunchGate.Screen.TOKEN,
            OfflineLaunchGate.startScreen(
                offlineEdition = false,
                hasPin = false,
                permissionsGranted = false,
                pinVerified = false
            )
        )
    }

    @Test
    fun `an offline install asks for permissions before it asks for a pin`() {
        assertEquals(
            OfflineLaunchGate.Screen.PERMISSIONS,
            OfflineLaunchGate.startScreen(
                offlineEdition = true,
                hasPin = false,
                permissionsGranted = false,
                pinVerified = false
            )
        )
    }

    @Test
    fun `an offline install with permissions goes to the pin setup`() {
        assertEquals(
            OfflineLaunchGate.Screen.PIN_SETUP,
            OfflineLaunchGate.startScreen(
                offlineEdition = true,
                hasPin = false,
                permissionsGranted = true,
                pinVerified = false
            )
        )
    }

    @Test
    fun `every later launch starts at the pin, never at the dashboard`() {
        assertEquals(
            OfflineLaunchGate.Screen.PIN_ENTRY,
            OfflineLaunchGate.startScreen(
                offlineEdition = true,
                hasPin = true,
                permissionsGranted = true,
                pinVerified = false
            )
        )
    }

    @Test
    fun `the dashboard is only reachable with the pin entered and permissions granted`() {
        assertEquals(
            OfflineLaunchGate.Screen.DASHBOARD,
            OfflineLaunchGate.startScreen(
                offlineEdition = true,
                hasPin = true,
                permissionsGranted = true,
                pinVerified = true
            )
        )
        assertEquals(
            OfflineLaunchGate.Screen.PERMISSIONS,
            OfflineLaunchGate.startScreen(
                offlineEdition = true,
                hasPin = true,
                permissionsGranted = false,
                pinVerified = true
            )
        )
    }
}
