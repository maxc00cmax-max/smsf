package com.example

import com.example.ui.AppScreen
import com.example.ui.LaunchDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round one of the ten: the PIN gate she asked for on 11 December, in the build that ships.
 *
 * What would have to break for these tests to fail: the gated build opening the dashboard without a
 * PIN, asking her to choose a PIN before the phone holds a licence, sending a phone whose licence was
 * revoked to the PIN screen instead of activation, a background refresh bouncing a screen she opened
 * herself, or the no-login build quietly gaining a PIN it was never asked to have.
 */
class RoundOneParityTest {

    private fun state(
        currentScreen: AppScreen = AppScreen.ACTIVATION,
        adminSessionActive: Boolean = false,
        adminSessionExpired: Boolean = false,
        offlineEdition: Boolean = false,
        gatedBuild: Boolean = false,
        offlinePinVerified: Boolean = false,
        hasPin: Boolean = false,
        licenceActive: Boolean = false
    ) = LaunchDestination.State(
        currentScreen = currentScreen,
        adminSessionActive = adminSessionActive,
        adminSessionExpired = adminSessionExpired,
        offlineEdition = offlineEdition,
        gatedBuild = gatedBuild,
        offlinePinVerified = offlinePinVerified,
        hasPin = hasPin,
        licenceActive = licenceActive
    )

    @Test
    fun `the gated build's landing matrix`() {
        data class Row(val why: String, val state: LaunchDestination.State, val expected: AppScreen)

        val rows = listOf(
            Row(
                "a fresh gated install has no licence yet, so the token comes before any PIN",
                state(gatedBuild = true),
                AppScreen.ACTIVATION
            ),
            Row(
                "the moment the licence is live she chooses the six digits",
                state(gatedBuild = true, licenceActive = true),
                AppScreen.PIN_SETUP
            ),
            Row(
                "every launch after that asks for the PIN, not for the token",
                state(gatedBuild = true, licenceActive = true, hasPin = true),
                AppScreen.PIN_ENTRY
            ),
            Row(
                "a correct PIN opens the dashboard",
                state(gatedBuild = true, licenceActive = true, hasPin = true, offlinePinVerified = true),
                AppScreen.USER_DASHBOARD
            ),
            Row(
                "a revoked licence goes back to activation, not to a PIN screen with nothing behind it",
                state(gatedBuild = true, hasPin = true, offlinePinVerified = true),
                AppScreen.ACTIVATION
            ),
            Row(
                "a screen she opened herself is not bounced by a refresh",
                state(
                    gatedBuild = true,
                    licenceActive = true,
                    hasPin = true,
                    offlinePinVerified = true,
                    currentScreen = AppScreen.ADMIN_LOGIN
                ),
                AppScreen.ADMIN_LOGIN
            )
        )

        rows.forEach { row ->
            assertEquals(row.why, row.expected, LaunchDestination.nextScreen(row.state))
        }
    }

    @Test
    fun `the standalone ungated build enforces mandatory in-app PIN before dashboard`() {
        assertTrue(
            "the standalone build must always require an in-app PIN",
            LaunchDestination.pinGateApplies(state(gatedBuild = false, licenceActive = true))
        )
        assertEquals(
            AppScreen.PIN_SETUP,
            LaunchDestination.nextScreen(state(gatedBuild = false, licenceActive = true, hasPin = false, offlinePinVerified = false))
        )
        assertEquals(
            AppScreen.PIN_ENTRY,
            LaunchDestination.nextScreen(state(gatedBuild = false, licenceActive = true, hasPin = true, offlinePinVerified = false))
        )
        assertEquals(
            AppScreen.USER_DASHBOARD,
            LaunchDestination.nextScreen(state(gatedBuild = false, licenceActive = true, hasPin = true, offlinePinVerified = true))
        )
    }

    @Test
    fun `the offline edition keeps its PIN gate`() {
        assertTrue(LaunchDestination.pinGateApplies(state(offlineEdition = true)))
    }
}
