package com.example.data

/**
 * When the shipped build's settings lock, and why it is not the offline edition's rule.
 *
 * The offline edition locks its settings the moment the token is accepted, which is coherent there
 * because she configures the app first and activates the token from the dashboard afterwards. The
 * gated build runs the other way round: token, then PIN, then dashboard, then configuration. Copying
 * that latch would refuse her own saves from the moment she activates, and the shipped app would be
 * impossible to configure.
 *
 * So the gated build latches later, when the shop is set up and proven: a destination is ready and a
 * message has actually gone out. Her words were "after it is activated and running", and this keeps
 * the running part.
 *
 * The latch is one-way. Nothing in the app clears it: not clearing the destination, not a new PIN,
 * not the admin recovery route.
 */
object SettingsFreezePolicy {

    /**
     * @param alreadyLatched whether the one-way latch has ever been set on this phone
     */
    fun shouldLatch(
        gatedBuild: Boolean,
        licenceActive: Boolean,
        destinationReady: Boolean,
        deliveredCount: Int,
        alreadyLatched: Boolean
    ): Boolean = gatedBuild && !alreadyLatched && licenceActive && destinationReady && deliveredCount > 0

    /** Whether her own saves are refused right now. */
    fun frozen(offlineFrozen: Boolean, gatedLatched: Boolean): Boolean = offlineFrozen || gatedLatched

    /**
     * Whether a write from this origin is refused while the settings are frozen.
     *
     * Only configuration writes are refused. An on/off control is how the person holding the phone
     * stops the app, and a safety control that a lock can disable is worse than no lock at all.
     */
    fun refuses(origin: SaveOrigin, frozen: Boolean): Boolean =
        frozen && origin == SaveOrigin.USER
}
