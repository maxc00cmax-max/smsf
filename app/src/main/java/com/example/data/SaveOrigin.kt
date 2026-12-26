package com.example.data

/**
 * Who is changing the configuration.
 *
 * The offline edition freezes the shop's settings once it has been activated and opened, which is her
 * own rule. That freeze is about her and the people she hands the phone to; it is not about the app's
 * own safety writes, which must still be able to switch forwarding off when there is nowhere to send.
 */
enum class SaveOrigin {
    /** Her own configuration: rules, packages, numbers, bots, retention. Frozen by the settings lock. */
    USER,

    /**
     * An operational on/off control: the master switch, the two capture sources, the channel choice.
     *
     * These are not configuration values, and the freeze must never take them away. A phone whose
     * settings are frozen still has to be stoppable by the person holding it: "nobody changes the
     * settings after activation" is about the setup not drifting, not about being unable to switch
     * forwarding off. Freezing the switches as well left her with an app that could not be stopped
     * or started, which is how the four capability cards came to do nothing at all.
     */
    CONTROL,

    /** The app's own safety write. Never frozen. */
    INTERNAL
}
