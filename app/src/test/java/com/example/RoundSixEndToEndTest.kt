package com.example

import com.example.ui.AppScreen
import com.example.ui.LaunchDestination
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round six, fresh eyes over the whole flow: where the app lands.
 *
 * What would have to break for these tests to fail: a launch landing on the wrong screen. That is
 * the whole of what she experiences, and every way it can go wrong is one row below - the offline
 * install asked for a licence token, the PIN gate skipped on a resume, a lapsed admin session
 * sitting on a panel whose every action would fail, an expired token still opening the dashboard,
 * or a screen she opened for the token being bounced by a background refresh.
 */
class RoundSixEndToEndTest {

    private fun state(
        currentScreen: AppScreen = AppScreen.ACTIVATION,
        adminSessionActive: Boolean = false,
        adminSessionExpired: Boolean = false,
        offlineEdition: Boolean = false,
        gatedBuild: Boolean = true,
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
    fun `the landing matrix`() {
        data class Row(val why: String, val state: LaunchDestination.State, val expected: AppScreen)

        val rows = listOf(
            Row(
                "a fresh install with no licence has nothing to show but the activation screen",
                state(),
                AppScreen.ACTIVATION
            ),
            Row(
                "an install that holds a live licence and verified PIN opens the dashboard",
                state(licenceActive = true, hasPin = true, offlinePinVerified = true),
                AppScreen.USER_DASHBOARD
            ),
            Row(
                "a licence the server revoked sends her back to activation",
                state(licenceActive = false),
                AppScreen.ACTIVATION
            ),
            Row(
                "the offline edition's first launch asks her to choose a PIN, not for a token",
                state(offlineEdition = true),
                AppScreen.PIN_SETUP
            ),
            Row(
                "the offline edition's later launches ask for the PIN",
                state(offlineEdition = true, hasPin = true),
                AppScreen.PIN_ENTRY
            ),
            Row(
                "a verified offline install goes to the dashboard even though it holds no licence token",
                state(offlineEdition = true, hasPin = true, offlinePinVerified = true),
                AppScreen.USER_DASHBOARD
            ),
            Row(
                "the PIN gate outranks a live admin session: a resume must not walk past it",
                state(
                    offlineEdition = true,
                    hasPin = true,
                    offlinePinVerified = false,
                    adminSessionActive = true,
                    currentScreen = AppScreen.ADMIN_DASHBOARD
                ),
                AppScreen.PIN_ENTRY
            ),
            Row(
                "the token screen cannot be sat on before the PIN on an offline install",
                state(
                    currentScreen = AppScreen.OFFLINE_TOKEN_ENTRY,
                    offlineEdition = true,
                    hasPin = true
                ),
                AppScreen.PIN_ENTRY
            ),
            Row(
                "a screen she opened for the token is never bounced by a background refresh",
                state(currentScreen = AppScreen.OFFLINE_TOKEN_ENTRY, licenceActive = true, hasPin = true, offlinePinVerified = true),
                AppScreen.OFFLINE_TOKEN_ENTRY
            ),
            Row(
                "the admin door she opened stays put for the same reason",
                state(currentScreen = AppScreen.ADMIN_LOGIN, licenceActive = true, hasPin = true, offlinePinVerified = true),
                AppScreen.ADMIN_LOGIN
            ),
            Row(
                "an admin session that has run out goes back to the door, not to the panel",
                state(
                    currentScreen = AppScreen.ADMIN_DASHBOARD,
                    adminSessionActive = true,
                    adminSessionExpired = true,
                    licenceActive = true,
                    hasPin = true,
                    offlinePinVerified = true
                ),
                AppScreen.ADMIN_LOGIN
            ),
            Row(
                "a live admin session keeps the panel open",
                state(
                    currentScreen = AppScreen.ADMIN_DASHBOARD,
                    adminSessionActive = true,
                    licenceActive = true,
                    hasPin = true,
                    offlinePinVerified = true
                ),
                AppScreen.ADMIN_DASHBOARD
            ),
            Row(
                "an admin who walked over to the dashboard stays there while the session is live",
                state(
                    currentScreen = AppScreen.USER_DASHBOARD,
                    adminSessionActive = true,
                    licenceActive = true,
                    hasPin = true,
                    offlinePinVerified = true
                ),
                AppScreen.USER_DASHBOARD
            ),
            Row(
                "an admin session whose device lost its licence cannot sit on the dashboard",
                state(
                    currentScreen = AppScreen.USER_DASHBOARD,
                    adminSessionActive = true,
                    licenceActive = false
                ),
                AppScreen.ACTIVATION
            ),
            Row(
                "an expiry flag without an open session changes nothing",
                state(
                    currentScreen = AppScreen.ADMIN_DASHBOARD,
                    adminSessionActive = false,
                    adminSessionExpired = true,
                    licenceActive = true,
                    hasPin = true,
                    offlinePinVerified = true
                ),
                AppScreen.USER_DASHBOARD
            )
        )

        rows.forEach { row ->
            assertEquals(row.why, row.expected, LaunchDestination.nextScreen(row.state))
        }
    }

    @Test
    fun `a correct PIN lands on renewal when the token has lapsed`() {
        assertEquals(AppScreen.OFFLINE_TOKEN_ENTRY, LaunchDestination.afterPin(renewalDue = true))
        assertEquals(AppScreen.USER_DASHBOARD, LaunchDestination.afterPin(renewalDue = false))
    }

    /**
     * The two editions walked screen by screen, which is the part no single policy test could see:
     * the offline install must never touch the activation screen, and the licensed install must
     * never touch the PIN.
     */
    @Test
    fun `the offline edition never sees the activation screen`() {
        // First launch, nothing set up yet.
        assertEquals(
            AppScreen.PIN_SETUP,
            LaunchDestination.nextScreen(state(offlineEdition = true))
        )
        // She chooses a PIN; the app re-resolves and asks for it.
        assertEquals(
            AppScreen.PIN_ENTRY,
            LaunchDestination.nextScreen(state(offlineEdition = true, hasPin = true))
        )
        // She gives it correctly.
        val afterPin = LaunchDestination.afterPin(renewalDue = false)
        assertEquals(AppScreen.USER_DASHBOARD, afterPin)
        // Every resume after that stays on the dashboard.
        assertEquals(
            AppScreen.USER_DASHBOARD,
            LaunchDestination.nextScreen(
                state(offlineEdition = true, hasPin = true, offlinePinVerified = true)
            )
        )
    }

    @Test
    fun `a licensed install on the server build activates before setting a PIN`() {
        assertEquals(
            AppScreen.ACTIVATION,
            LaunchDestination.nextScreen(state(gatedBuild = true, licenceActive = false))
        )
        assertEquals(
            AppScreen.USER_DASHBOARD,
            LaunchDestination.nextScreen(state(gatedBuild = true, licenceActive = true, hasPin = true, offlinePinVerified = true))
        )
    }

    @Test
    fun `a standalone offline install never opens without its in-app PIN`() {
        assertEquals(
            AppScreen.PIN_SETUP,
            LaunchDestination.nextScreen(state(gatedBuild = false, licenceActive = true))
        )
        assertEquals(
            AppScreen.PIN_ENTRY,
            LaunchDestination.nextScreen(state(gatedBuild = false, licenceActive = true, hasPin = true))
        )
        assertEquals(
            AppScreen.USER_DASHBOARD,
            LaunchDestination.nextScreen(state(gatedBuild = false, licenceActive = true, hasPin = true, offlinePinVerified = true))
        )
    }
}
