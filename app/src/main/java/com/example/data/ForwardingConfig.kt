package com.example.data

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

data class ForwardingConfig(
    val smsForwardingEnabled: Boolean = true,
    val sectionName: String = "",
    val matchMode: SectionMatchMode = SectionMatchMode.SENDER_ONLY,
    val verifiedSectionMatchesCount: Int = 0,
    val smsRuleVerified: Boolean = false,

    val notificationForwardingEnabled: Boolean = false,
    val notificationPackages: Set<String> = emptySet(),
    val notificationFormatMode: NotificationFormatMode = NotificationFormatMode.CONTAINS_KEYWORD,
    val notificationPattern: String = "",
    val notificationRuleVerified: Boolean = false,

    val targetPhoneNumber: String = "",
    val preferredSubscriptionId: Int = -1,
    val includeSenderHeader: Boolean = true,
    val targetVerified: Boolean = false,

    val isForwardingEnabled: Boolean = false
) {
    val isSmsSourceReady: Boolean
        get() = smsForwardingEnabled &&
            (matchMode == SectionMatchMode.ALL_SMS || sectionName.isNotBlank()) &&
            smsRuleVerified

    val isNotificationSourceReady: Boolean
        get() = notificationForwardingEnabled &&
            notificationPackages.isNotEmpty() &&
            (notificationFormatMode == NotificationFormatMode.ALL_FROM_APP || notificationPattern.isNotBlank()) &&
            notificationRuleVerified

    val isReadyToForward: Boolean
        get() = targetPhoneNumber.count { it.isDigit() } >= 8 &&
            targetVerified &&
            (isSmsSourceReady || isNotificationSourceReady)
}

sealed interface LicenseSessionState {
    data object Locked : LicenseSessionState
    data object ClockTampered : LicenseSessionState
    data class ActiveUser(
        val token: String,
        val issuedAtMs: Long,
        val expiresAtMs: Long,
        val isDeviceBound: Boolean
    ) : LicenseSessionState
}
