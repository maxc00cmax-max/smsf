package com.example.core

/**
 * What the status card is allowed to say.
 *
 * The card used to take its colour and its headline from the forwarding switch: her intent, not the
 * service. A green card over a stopped service is the exact thing that makes a screen stop being
 * believable, so the two are separated here - the switch is the intent, the service is the fact, and
 * only both together are green.
 */
object RelayState {

    enum class Headline {
        /** Wanted and running: the only state that may be shown as working. */
        ACTIVE,

        /** Running, but the switch is off: the service is up and sending nothing. */
        RUNNING_SWITCH_OFF,

        /** Wanted, but the service is not running: the card must say so, with the way back. */
        WANTED_SERVICE_DOWN,

        /** Neither: stopped, as asked. */
        STOPPED
    }

    fun headline(intentOn: Boolean, serviceUp: Boolean): Headline = when {
        intentOn && serviceUp -> Headline.ACTIVE
        serviceUp -> Headline.RUNNING_SWITCH_OFF
        intentOn -> Headline.WANTED_SERVICE_DOWN
        else -> Headline.STOPPED
    }

    /** Green needs evidence: the switch alone never earns it. */
    fun showsWorking(intentOn: Boolean, serviceUp: Boolean): Boolean = intentOn && serviceUp
}
