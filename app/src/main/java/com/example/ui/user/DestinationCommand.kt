package com.example.ui.user

/** What the destinations card can ask the app to do. One sealed type, so the wiring stays one lambda. */
sealed interface DestinationCommand {
    data class AddTelegram(val name: String, val botToken: String, val chatId: String) : DestinationCommand

    data class AddSms(val name: String, val phone: String) : DestinationCommand

    data class SetEnabled(val id: String, val enabled: Boolean) : DestinationCommand

    data class Remove(val id: String) : DestinationCommand
}
