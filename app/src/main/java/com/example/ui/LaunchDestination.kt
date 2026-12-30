package com.example.ui

/**
 * Where the app lands, in one place.
 *
 * This decision used to be a `when` inside the refresh loop of [MainViewModel], which is the single
 * most visible thing the app does and had no test of its own. Every launch, every resume and every
 * licence change ends here, so the whole landing matrix can be read and checked in one table
 * instead of being traced through a two thousand line view model.
 */
object LaunchDestination {

    /** Everything the landing decision is allowed to look at. */
    data class State(
        /** The screen she is on now; two of them are hers to hold and are never bounced. */
        val currentScreen: AppScreen,
        val adminSessionActive: Boolean,
        /** The admin session has run past its own expiry. */
        val adminSessionExpired: Boolean,
        /** The offline token edition, which has no licence token and no activation screen. */
        val offlineEdition: Boolean,
        /**
         * The build that ships: the one with the licence gate. It carries the same PIN gate as the
         * offline edition, because that is what she asked for in her own words, and a token screen
         * with a logout icon does not do the same job.
         */
        val gatedBuild: Boolean = false,
        /** The PIN has been given correctly in this process. */
        val offlinePinVerified: Boolean,
        /** A PIN exists, so the gate asks for it; otherwise it asks her to choose one. */
        val hasPin: Boolean,
        /** The device holds a licence the server has not revoked or expired. */
        val licenceActive: Boolean,
        /** True while the user deliberately left the PIN screen to enter an admin recovery token. */
        val offlineRecoveringAdmin: Boolean = false
    )

    /**
     * Whether this install is behind a PIN:
     * - Standalone builds (!gatedBuild) and offline token installs are ALWAYS locked behind a PIN.
     * - Gated builds enter behind a PIN once activated.
     */
    fun pinGateApplies(state: State): Boolean =
        !state.gatedBuild || state.offlineEdition || (state.gatedBuild && state.licenceActive)

    fun nextScreen(state: State): AppScreen = when {
        // Holding the admin recovery screen avoids kicking a user back to PIN entry when she
        // switches apps to copy the admin token and onResume refreshes state.
        state.offlineRecoveringAdmin && state.currentScreen == AppScreen.ACTIVATION -> AppScreen.ACTIVATION
        // The PIN gate is asked first, before any screen is allowed to hold itself open. Nothing
        // reaches the token or admin screens on an offline install without it today, and this order
        // is what keeps that true if one of those doors is ever opened a different way.
        //
        // In the gated build the gate sits behind the licence, not in front of it: a phone with no
        // licence has nothing to protect yet, and asking for a PIN before the token would be a door
        // with no room behind it. Once the licence is live, every launch asks for the PIN.
        pinGateApplies(state) && !state.offlinePinVerified ->
            if (state.hasPin) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
        // A screen she opened herself must not be bounced by a background refresh.
        state.currentScreen == AppScreen.OFFLINE_TOKEN_ENTRY -> AppScreen.OFFLINE_TOKEN_ENTRY
        state.currentScreen == AppScreen.ADMIN_LOGIN -> AppScreen.ADMIN_LOGIN
        // A session that has run out goes back to the door rather than to a panel whose every
        // action would fail.
        state.adminSessionActive && state.adminSessionExpired -> AppScreen.ADMIN_LOGIN
        // The offline edition carries its own licence, so the licence branches below would send a
        // verified install back to an activation screen it must never see.
        state.offlineEdition -> AppScreen.USER_DASHBOARD
        // The panel stays open while its session is live.
        state.adminSessionActive && state.currentScreen == AppScreen.ADMIN_DASHBOARD ->
            AppScreen.ADMIN_DASHBOARD
        // An admin who walked over to the dashboard stays there while the session is live.
        state.adminSessionActive && state.currentScreen == AppScreen.USER_DASHBOARD &&
            state.licenceActive -> AppScreen.USER_DASHBOARD
        state.licenceActive -> AppScreen.USER_DASHBOARD
        else -> AppScreen.ACTIVATION
    }

    /**
     * Where a correct PIN lands. A lapsed offline token outranks the dashboard: renewal is the only
     * way forwarding comes back, so it has to be reachable from the gate.
     */
    fun afterPin(renewalDue: Boolean): AppScreen =
        if (renewalDue) AppScreen.OFFLINE_TOKEN_ENTRY else AppScreen.USER_DASHBOARD
}
