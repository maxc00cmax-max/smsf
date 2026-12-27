package com.example.data

import com.example.data.channel.TelegramCredentials

/** Where a message can go. One row per message per destination, so each one has its own state. */
enum class DestinationKind {
    SMS,
    TELEGRAM;

    companion object {
        fun fromName(raw: String?): DestinationKind =
            entries.firstOrNull { it.name == raw } ?: SMS
    }
}

/**
 * One place a forwarded message is delivered to.
 *
 * Destinations are a list on purpose: a shop may want two Telegram bots (one for the owner, one for
 * the shop group) and the SMS number at the same time, and each of them has to succeed or fail on
 * its own. A bot that was blocked by Telegram must not stop the SMS copy from going out, and a
 * retry must never re-send to a destination that already has the message.
 */
data class DispatchDestination(
    /** Stable id, used by the queue rows and never shown to the shop. */
    val id: String,
    val kind: DestinationKind,
    /** What she called it. Falls back to something readable when it is blank. */
    val label: String = "",
    val enabled: Boolean = true,
    /** SMS only. */
    val phone: String = "",
    /** Telegram only. Held in the encrypted vault, never in the queue database. */
    val botToken: String = "",
    val chatId: String = "",
    val chatTitle: String = "",
    /** Independent per-bot routing rules (defaults inherit global app rules). */
    val acceptSms: Boolean = true,
    val smsSectionFilter: String = "",
    val smsMatchMode: SectionMatchMode? = null,
    /** -2 = inherit global receiveSubscriptionId; -1 = all SIMs; >= 0 = strict SIM only. */
    val smsReceiveSubId: Int = INHERIT_RECEIVE_SIM,
    val acceptNotifications: Boolean = true,
    /** Empty = inherit global notification app selection; non-empty = ONLY these packages. */
    val notificationPackageFilter: Set<String> = emptySet(),
    /** Optional per-bot keyword filter for notifications. */
    val notificationPatternFilter: String = ""
) {
    val isComplete: Boolean
        get() = when (kind) {
            DestinationKind.SMS -> phone.count { it.isDigit() } in 8..16
            DestinationKind.TELEGRAM -> botToken.isNotBlank() && chatId.isNotBlank()
        }

    fun hasCustomRouting(): Boolean =
        !acceptSms ||
            smsSectionFilter.isNotBlank() ||
            smsMatchMode != null ||
            smsReceiveSubId != INHERIT_RECEIVE_SIM ||
            !acceptNotifications ||
            notificationPackageFilter.isNotEmpty() ||
            notificationPatternFilter.isNotBlank()

    fun hasCustomSmsRouting(): Boolean =
        !acceptSms ||
            smsSectionFilter.isNotBlank() ||
            smsMatchMode != null ||
            smsReceiveSubId != INHERIT_RECEIVE_SIM

    fun hasCustomNotificationRouting(): Boolean =
        !acceptNotifications ||
            notificationPackageFilter.isNotEmpty() ||
            notificationPatternFilter.isNotBlank()

    /** Compact Arabic description of this destination's own routing rule. */
    fun routingSummaryArabic(): String {
        if (!hasCustomRouting()) return "يرث الإعدادات العامة"
        val parts = mutableListOf<String>()
        if (!acceptSms) {
            parts += "SMS: متوقف"
        } else if (smsSectionFilter.isNotBlank()) {
            parts += "SMS: $smsSectionFilter"
        } else if (smsReceiveSubId >= 0) {
            parts += "SMS: شريحة مخصصة"
        } else if (smsReceiveSubId == -1) {
            parts += "SMS: كل الشرائح"
        } else {
            parts += "SMS: عام"
        }
        if (!acceptNotifications) {
            parts += "إشعارات: متوقفة"
        } else if (notificationPackageFilter.isNotEmpty()) {
            parts += "إشعارات: ${notificationPackageFilter.size} تطبيق فقط"
        } else if (notificationPatternFilter.isNotBlank()) {
            parts += "إشعارات: فلتر مخصص"
        } else {
            parts += "إشعارات: عام"
        }
        return parts.joinToString(" • ")
    }

    /** The line the log and the settings card show for this destination. */
    fun displayLabel(): String {
        if (label.isNotBlank()) return label
        return when (kind) {
            DestinationKind.SMS -> phone.ifBlank { "رقم SMS" }
            DestinationKind.TELEGRAM -> chatTitle.ifBlank { "بوت تليجرام" }
        }
    }

    fun telegramCredentials(): TelegramCredentials? {
        if (kind != DestinationKind.TELEGRAM) return null
        if (botToken.isBlank() || chatId.isBlank()) return null
        return TelegramCredentials(
            botToken = botToken,
            chatId = chatId,
            chatTitle = chatTitle
        )
    }

    companion object {
        /** Sentinel meaning inherit the global receiveSubscriptionId setting. */
        const val INHERIT_RECEIVE_SIM = -2

        /** The id the SMS number gets, so a message never fans out to two SMS rows. */
        const val SMS_ID = "sms"

        fun sms(phone: String, label: String = ""): DispatchDestination = DispatchDestination(
            id = SMS_ID,
            kind = DestinationKind.SMS,
            label = label.ifBlank { phone },
            phone = phone
        )

        /** Strips whitespace and invisible Unicode bidi/zero-width marks copied from Telegram. */
        fun cleanTelegramInput(raw: String): String =
            raw.replace(INVISIBLE_TELEGRAM_CHARS, "").trim()

        private val INVISIBLE_TELEGRAM_CHARS = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\u2066-\\u2069\\uFEFF]")

        /** A destination binds both the Telegram bot account and the chat. Token rotation keeps the ID. */
        fun telegram(
            botToken: String,
            chatId: String,
            label: String = "",
            chatTitle: String = ""
        ): DispatchDestination {
            val cleanToken = cleanTelegramInput(botToken)
            val cleanChat = cleanTelegramInput(chatId)
            return DispatchDestination(
                id = "tg-${cleanToken.substringBefore(':')}-$cleanChat",
                kind = DestinationKind.TELEGRAM,
                label = label.trim(),
                botToken = cleanToken,
                chatId = cleanChat,
                chatTitle = chatTitle.trim()
            )
        }
    }
}
