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
    /** -1 keeps the whole inbox; a specific choice never falls back to a different SIM. */
    val receiveSubscriptionId: Int = -1,
    val includeSenderHeader: Boolean = true,
    val targetVerified: Boolean = false,

    val channelSelection: ChannelSelection = ChannelSelection.SMS_ONLY,
    /**
     * Every place a forwarded message goes, each with its own state. When this is empty the app
     * falls back to the single SMS number and the single bot of the older build, which keeps an
     * upgraded phone working before its destinations have been migrated.
     */
    val destinations: List<DispatchDestination> = emptyList(),
    val hasDestinationStore: Boolean = false,
    /** Cached mirror of the Telegram credential store, so the queue gates stay cheap. */
    val telegramConnected: Boolean = false,

    /** How many days a stored message body is kept before only its metadata remains. */
    val bodyRetentionDays: Int = RetentionPolicy.DEFAULT_RETENTION_DAYS,

    val isForwardingEnabled: Boolean = false
) {
    val hasBotSmsScope: Boolean
        get() = enabledDestinations().any { dest ->
            dest.acceptSms &&
                (dest.smsMatchMode == SectionMatchMode.ALL_SMS || dest.smsSectionFilter.isNotBlank())
        }

    val hasSmsTargetScope: Boolean
        get() = matchMode == SectionMatchMode.ALL_SMS || sectionName.isNotBlank() || hasBotSmsScope

    val isSmsSourceReady: Boolean
        get() = smsForwardingEnabled &&
            hasSmsTargetScope &&
            smsRuleVerified

    fun effectiveNotificationPackages(): Set<String> {
        val pkgs = notificationPackages.toMutableSet()
        enabledDestinations().forEach { dest ->
            if (dest.acceptNotifications) pkgs.addAll(dest.notificationPackageFilter)
        }
        return pkgs
    }

    private val hasGlobalNotificationScope: Boolean
        get() = (notificationCaptureAll || notificationPackages.isNotEmpty()) &&
            (notificationFormatMode == NotificationFormatMode.ALL_FROM_APP || notificationPattern.isNotBlank())

    private val hasBotNotificationScope: Boolean
        get() = enabledDestinations().any { dest ->
            dest.acceptNotifications &&
                (dest.notificationPackageFilter.isNotEmpty() ||
                    (dest.notificationPatternFilter.isNotBlank() && (notificationCaptureAll || notificationPackages.isNotEmpty())))
        }

    val hasNotificationScope: Boolean
        get() = hasGlobalNotificationScope || hasBotNotificationScope

    val isNotificationSourceReady: Boolean
        get() = notificationForwardingEnabled &&
            notificationRuleVerified &&
            hasNotificationScope

    /** How the notification source describes itself, in the words the screens and the notification use. */
    fun notificationScopeLabel(everyAppLabel: String = "كل التطبيقات"): String =
        if (notificationCaptureAll) everyAppLabel else "${effectiveNotificationPackages().size} تطبيق"

    val isSmsTargetReady: Boolean
        get() = targetPhoneNumber.count { it.isDigit() } in 8..16 && targetVerified

    val hasActiveSmsDestination: Boolean
        get() = if (hasDestinationStore || destinations.isNotEmpty()) {
            destinations.any {
                it.kind == DestinationKind.SMS &&
                    it.enabled &&
                    it.isComplete &&
                    it.phone == targetPhoneNumber
            }
        } else {
            isSmsTargetReady
        }

    val hasEnabledTelegramBot: Boolean
        get() = if (hasDestinationStore || destinations.isNotEmpty()) {
            destinations.any { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
        } else {
            telegramConnected
        }

    val hasActiveTelegramBotRoute: Boolean
        get() = if (hasDestinationStore || destinations.isNotEmpty()) {
            destinations.any {
                it.kind == DestinationKind.TELEGRAM &&
                    it.enabled &&
                    it.isComplete &&
                    (it.acceptSms || it.acceptNotifications)
            }
        } else {
            telegramConnected
        }

    val isTelegramReady: Boolean
        get() = hasEnabledTelegramBot

    /**
     * The destinations that will actually receive a message: on, complete, and of a kind the shop
     * has switched on.
     */
    fun enabledDestinations(): List<DispatchDestination> = destinations.filter { destination ->
        destination.enabled && destination.isComplete && when (destination.kind) {
            DestinationKind.SMS -> channelSelection.usesSms && isSmsTargetReady && destination.phone == targetPhoneNumber
            DestinationKind.TELEGRAM -> channelSelection.usesTelegram
        }
    }

    /** True when at least one destination can receive a message. */
    val isDestinationReady: Boolean
        get() {
            if (hasDestinationStore || destinations.isNotEmpty()) return enabledDestinations().isNotEmpty()
            val selection = channelSelection
            return when {
                selection.usesSms && selection.usesTelegram -> isSmsTargetReady && isTelegramReady
                selection.usesTelegram -> isTelegramReady
                else -> isSmsTargetReady
            }
        }

    val needsSmsSendPermission: Boolean
        get() = if (hasDestinationStore || destinations.isNotEmpty()) {
            enabledDestinations().any { it.kind == DestinationKind.SMS }
        } else {
            channelSelection.usesSms
        }

    val isReadyToForward: Boolean
        get() = (isSmsSourceReady || isNotificationSourceReady) && isDestinationReady

    /**
     * Where messages actually go, in the words the dashboard and the service notification use.
     * A shop that only uses Telegram has no phone destination, so it is never shown one.
     */
    fun destinationLabel(telegramLabel: String = "محادثة تليجرام"): String {
        val ready = enabledDestinations()
        if (ready.isNotEmpty()) return ready.joinToString(" + ") { it.displayLabel() }
        return when {
            channelSelection.usesSms -> targetPhoneNumber
            else -> telegramLabel
        }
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
