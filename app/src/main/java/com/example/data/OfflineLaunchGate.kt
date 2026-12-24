package com.example.data

import com.example.security.OfflineExpiryPolicy

/**
 * Where an offline install starts, in her order: the token first, then the permissions, then the six
 * digit PIN, and only then the app.
 *
 * Kept as a plain decision so it can be tested without a screen: a gate that lives only in a composable
 * is a gate nobody can prove. Every later launch of an activated install starts at the PIN, which is
 * what "the app does not open without a PIN" means in practice.
 */
object OfflineLaunchGate {

    enum class Screen {
        /** The token entry: the existing activation screen. */
        TOKEN,

        /** The permissions the app needs to read messages and stay alive. */
        PERMISSIONS,

        /** First run only: she chooses the six digit PIN. */
        PIN_SETUP,

        /** Every launch after that: the PIN is asked for before anything else is shown. */
        PIN_ENTRY,

        /** Through the gate. */
        DASHBOARD
    }

    /**
     * @param offlineEdition whether this install was opened with an offline token
     * @param hasPin whether a PIN has been set
     * @param permissionsGranted whether the app has what it needs to work
     * @param pinVerified whether the PIN has been entered correctly in this launch
     */
    fun startScreen(
        offlineEdition: Boolean,
        hasPin: Boolean,
        permissionsGranted: Boolean,
        pinVerified: Boolean
    ): Screen = when {
        !offlineEdition -> Screen.TOKEN
        !hasPin && !permissionsGranted -> Screen.PERMISSIONS
        !hasPin -> Screen.PIN_SETUP
        !pinVerified -> Screen.PIN_ENTRY
        !permissionsGranted -> Screen.PERMISSIONS
        else -> Screen.DASHBOARD
    }

    /**
     * Only show token entry when an actual token-activated offline install has lapsed and needs
     * renewal. The standalone ungated build is treated as lifetime unlocked with no token card.
     */
    fun offlineTokenEntryVisible(
        licenseGateEnabled: Boolean,
        offlineEdition: Boolean,
        renewalDue: Boolean
    ): Boolean = offlineEdition && renewalDue

    /**
     * A lapsed token: past its date and past the week of grace. Renewal is the only thing that puts
     * forwarding back, so the app has to offer the token screen rather than only stop and wait.
     */
    fun renewalDue(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs > 0L && OfflineExpiryPolicy.state(expiresAtMs, nowMs) == OfflineExpiryPolicy.State.EXPIRED

    /**
     * The same question for an install that is already the offline edition.
     *
     * Different answer for one case on purpose: a stored expiry of zero on an activated install is
     * not "a token that never expires", because activation refuses a user token without a date. It
     * is a corrupted or cleared value, so the install asks for a token instead of running for ever.
     */
    fun renewalDueForEdition(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs <= 0L || renewalDue(expiresAtMs, nowMs)
}
