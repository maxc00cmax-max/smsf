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
     * The ungated build needs the card: it opens on the dashboard and never shows the activation
     * screen, which is where the admin token field otherwise lives. The gated build already opens on
     * that screen, so a second door there would be two ways into the same session.
     */
    fun entryVisible(licenseGateEnabled: Boolean): Boolean = !licenseGateEnabled

    /**
     * A session is usable until its expiry. Zero or negative means there is no session at all, which
     * is treated as expired: the app asks for the token rather than showing a panel that cannot act.
     */
    fun sessionExpired(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs <= 0L || nowMs >= expiresAtMs
}
