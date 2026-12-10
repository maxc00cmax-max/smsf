package com.example.data

import com.example.data.channel.DispatchChannelNames

enum class SectionMatchMode {
    SENDER_ONLY,
    SENDER_OR_BODY,
    ALL_SMS
}

enum class NotificationFormatMode {
    ALL_FROM_APP,
    CONTAINS_KEYWORD,
    REGEX_PATTERN
}

/** Which delivery channels the shop wants. SMS and Telegram share the same queue. */
enum class ChannelSelection {
    SMS_ONLY,
    TELEGRAM_ONLY,
    BOTH;

    val usesSms: Boolean get() = this != TELEGRAM_ONLY
    val usesTelegram: Boolean get() = this != SMS_ONLY

    fun enabledChannels(): List<String> {
        val channels = ArrayList<String>(2)
        if (usesSms) channels.add(DispatchChannelNames.SMS)
        if (usesTelegram) channels.add(DispatchChannelNames.TELEGRAM)
        return channels
    }

    companion object {
        fun fromName(raw: String?): ChannelSelection =
            entries.firstOrNull { it.name == raw } ?: SMS_ONLY
    }
}

data class ForwardingConfig(
    val smsForwardingEnabled: Boolean = true,
    val sectionName: String = "",
    val matchMode: SectionMatchMode = SectionMatchMode.SENDER_ONLY,
    val verifiedSectionMatchesCount: Int = 0,
    val smsRuleVerified: Boolean = false,

    val notificationForwardingEnabled: Boolean = false,
    val notificationPackages: Set<String> = emptySet(),
    /** When true every app's notifications are read and [notificationPackages] is ignored. */
    val notificationCaptureAll: Boolean = false,
    /**
     * Ongoing and persistent notifications are where banks and delivery apps post, so they are
     * captured unless the shop turns them off.
     */
    val notificationCaptureOngoing: Boolean = true,
    val notificationFormatMode: NotificationFormatMode = NotificationFormatMode.CONTAINS_KEYWORD,
    val notificationPattern: String = "",
    val notificationRuleVerified: Boolean = false,

    val targetPhoneNumber: String = "",
    val preferredSubscriptionId: Int = -1,
    val includeSenderHeader: Boolean = true,
    val targetVerified: Boolean = false,

    val channelSelection: ChannelSelection = ChannelSelection.SMS_ONLY,
    /** Cached mirror of the Telegram credential store, so the queue gates stay cheap. */
    val telegramConnected: Boolean = false,

    /** How many days a stored message body is kept before only its metadata remains. */
    val bodyRetentionDays: Int = RetentionPolicy.DEFAULT_RETENTION_DAYS,

    val isForwardingEnabled: Boolean = false
) {
    val isSmsSourceReady: Boolean
        get() = smsForwardingEnabled &&
            (matchMode == SectionMatchMode.ALL_SMS || sectionName.isNotBlank()) &&
            smsRuleVerified

    val isNotificationSourceReady: Boolean
        get() = notificationForwardingEnabled &&
            (notificationCaptureAll || notificationPackages.isNotEmpty()) &&
            (notificationFormatMode == NotificationFormatMode.ALL_FROM_APP || notificationPattern.isNotBlank()) &&
            notificationRuleVerified

    /** How the notification source describes itself, in the words the screens and the notification use. */
    fun notificationScopeLabel(everyAppLabel: String = "كل التطبيقات"): String =
        if (notificationCaptureAll) everyAppLabel else "${notificationPackages.size} تطبيق"

    val isSmsTargetReady: Boolean
        get() = targetPhoneNumber.count { it.isDigit() } in 8..16 && targetVerified

    val isTelegramReady: Boolean
        get() = telegramConnected

    /** True when every destination the selected channels need is configured. */
    val isDestinationReady: Boolean
        get() {
            val selection = channelSelection
            return when {
                selection.usesSms && selection.usesTelegram -> isSmsTargetReady && isTelegramReady
                selection.usesTelegram -> isTelegramReady
                else -> isSmsTargetReady
            }
        }

    val isReadyToForward: Boolean
        get() = (isSmsSourceReady || isNotificationSourceReady) && isDestinationReady

    /**
     * Where messages actually go, in the words the dashboard and the service notification use.
     * A shop that only uses Telegram has no phone destination, so it is never shown one.
     */
    fun destinationLabel(telegramLabel: String = "محادثة تليجرام"): String = when {
        channelSelection.usesSms -> targetPhoneNumber
        else -> telegramLabel
    }
}

sealed interface LicenseSessionState {
    data object Locked : LicenseSessionState
    data object ClockTampered : LicenseSessionState
    data class ActiveUser(
        val token: String,
        val issuedAtMs: Long,
        val expiresAtMs: Long,
        val isDeviceBound: Boolean,
        // True when the build has the licence gate switched off. Nothing is signed, nothing is
        // sent to the server, and the heartbeat must not run: there is no licence to check.
        val isUngated: Boolean = false
    ) : LicenseSessionState
}
