package com.example.data

/**
 * Which route finishes a Telegram chat pick.
 *
 * Both routes exist in every build. The direct one talks to Telegram itself: the bot token is proved
 * with getMe and the chat is found from getUpdates. The server-mediated one needs the licence to
 * identify the shop. Either route can produce the list of candidate chats, and the route that
 * produced the list is the one that has to finish it: handing a directly-discovered chat to the
 * server call makes it look for a licence token that the direct route never used.
 *
 * The gated build used to offer only the server route, so a shop whose server route failed could not
 * connect Telegram at all. The no-login build has had the direct route from the start, and this is
 * the rule that lets both builds share one screen without the two routes getting mixed up.
 */
object TelegramConnectRoute {

    /**
     * @param licenseGateEnabled whether this is the gated build (the one that ships)
     * @param directRouteChosen whether she started this attempt with the direct connect button
     */
    fun usesDirect(licenseGateEnabled: Boolean, directRouteChosen: Boolean): Boolean =
        directRouteChosen || !licenseGateEnabled
}
