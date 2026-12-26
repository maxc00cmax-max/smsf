package com.example.sms

import com.example.data.ForwardingConfig

/**
 * Whether the background service and its keep-alive alarm should exist at all.
 *
 * A service that keeps running with every source switched off is not harmless: it holds a foreground
 * notification, wakes the phone on an alarm, and tells the shop that forwarding is on when nothing is
 * listening. So the switches decide this, in one place, and the caller applies it on every change.
 */
object ServiceRunPolicy {

    fun shouldRun(config: ForwardingConfig): Boolean =
        config.isForwardingEnabled &&
            (config.smsForwardingEnabled || config.notificationForwardingEnabled)
}
