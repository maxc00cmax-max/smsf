package com.example.data

/**
 * When the admin door belongs on the dashboard, and when a session has run out.
 *
 * Kept as plain decisions so they can be tested without a screen: the admin card was the second
 * screen in this app that existed in the code and could not be reached, and the fix for that is a
 * rule with a test, not a composable that happens to be wired.
 */
object AdminEntryPolicy {

    /**
     * Never show an admin door on the customer dashboard: the gated build already accepts admin
     * tokens on the activation screen, and the standalone offline/ungated build is a clean
     * lifetime app for the customer with no admin panel entry.
     */
    fun entryVisible(licenseGateEnabled: Boolean): Boolean = false

    /**
     * A session is usable until its expiry. Zero or negative means there is no session at all, which
     * is treated as expired: the app asks for the token rather than showing a panel that cannot act.
     */
    fun sessionExpired(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs <= 0L || nowMs >= expiresAtMs
}
