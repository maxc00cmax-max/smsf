package com.example.ui.user

import com.example.data.DispatchDestination
import com.example.data.SectionMatchMode

/** What the destinations card can ask the app to do. One sealed type, so the wiring stays one lambda. */
sealed interface DestinationCommand {
    data class AddTelegram(
        val name: String,
        val botToken: String,
        val chatId: String,
        val acceptSms: Boolean = true,
        val smsSectionFilter: String = "",
        val smsMatchMode: SectionMatchMode? = null,
        val smsReceiveSubId: Int = DispatchDestination.INHERIT_RECEIVE_SIM,
        val acceptNotifications: Boolean = true,
        val notificationPackageFilter: Set<String> = emptySet(),
        val notificationPatternFilter: String = ""
    ) : DestinationCommand

    data class SetEnabled(val id: String, val enabled: Boolean) : DestinationCommand

    data class Remove(val id: String) : DestinationCommand

    data class UpdateRouting(val destination: DispatchDestination) : DestinationCommand

    /** Money commands run in one approved private chat per bot. Only the app can grant this. */
    data class ApproveMoneyChat(val id: String) : DestinationCommand

    data class RevokeMoneyChat(val id: String) : DestinationCommand

    /** Directly tests one specific Telegram bot using its own credentials (does not alter settings). */
    data class TestTelegram(val id: String) : DestinationCommand
}
