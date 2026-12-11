package com.example.data

/**
 * Who is changing the configuration.
 *
 * The offline edition freezes the shop's settings once it has been activated and opened, which is her
 * own rule. That freeze is about her and the people she hands the phone to; it is not about the app's
 * own safety writes, which must still be able to switch forwarding off when there is nowhere to send.
 */
enum class SaveOrigin {
    USER,
    INTERNAL
}
