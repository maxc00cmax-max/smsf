package com.example.data

/**
 * What a forgotten PIN on the gated build falls back to.
 *
 * The offline edition's admin token is a signed token the app checks itself. The gated build's admin
 * token is the server's master token, which only the server can judge. The PIN screen offered one
 * "open with the admin token" button in both builds, and on the gated build that button went to the
 * offline check, which refuses a server token: a shop owner who forgot her PIN had no way back in.
 * Her rule is that the admin token is the only door and that nothing is ever wiped.
 */
object PinRecoveryRoute {

    enum class Route {
        /** The signed offline admin token, checked on the phone. */
        OFFLINE_ADMIN_TOKEN,

        /** The server's master token, checked by opening an admin session. */
        SERVER_ADMIN_TOKEN,

        /** Neither is available, so the screen must say so rather than fail silently. */
        REFUSED
    }

    fun afterOfflineRejection(licenseGateEnabled: Boolean, serverConfigured: Boolean): Route = when {
        !licenseGateEnabled -> Route.REFUSED
        serverConfigured -> Route.SERVER_ADMIN_TOKEN
        else -> Route.REFUSED
    }
}
