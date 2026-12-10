package com.example.sms

/**
 * What a reboot has to put back.
 *
 * After a restart nothing of the app is running: no listener, no service, no watchdog. The boot
 * receiver is the only thing Android starts, so this is the decision that decides whether the shop
 * keeps forwarding without touching the phone.
 */
object BootRearmPolicy {
    fun shouldRearm(
        licenseActive: Boolean,
        criticalThreat: Boolean,
        forwardingEnabled: Boolean,
        readyToForward: Boolean
    ): Boolean = licenseActive && !criticalThreat && forwardingEnabled && readyToForward
}
