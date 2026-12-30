package com.example.sms

import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationCaptureRule
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode

/**
 * Pure per-destination routing rules so each Telegram bot can independently target its own SMS
 * inbox/sender/SIM and/or its own app notification package(s) and keyword filter.
 */
object BotRoutingPolicy {

    fun allowsSms(
        destination: DispatchDestination,
        config: ForwardingConfig,
        sender: String,
        body: String,
        sourceSubId: Int
    ): Boolean {
        if (!destination.acceptSms) return false

        val effectiveSubId = if (destination.smsReceiveSubId != DispatchDestination.INHERIT_RECEIVE_SIM) {
            destination.smsReceiveSubId
        } else {
            config.receiveSubscriptionId
        }
        if (ReceiveSimPolicy.skipReason(effectiveSubId, sourceSubId) != null) return false

        val customSection = destination.smsSectionFilter.trim()
        val customMode = destination.smsMatchMode
        return when {
            customMode == SectionMatchMode.ALL_SMS -> true
            customSection.isNotBlank() -> SectionMatcher.matches(
                sectionQuery = customSection,
                mode = customMode ?: SectionMatchMode.SENDER_ONLY,
                senderAddress = sender,
                messageBody = body
            )
            customMode != null -> SectionMatcher.matches(
                sectionQuery = config.sectionName,
                mode = customMode,
                senderAddress = sender,
                messageBody = body
            )
            else -> SectionMatcher.matches(
                sectionQuery = config.sectionName,
                mode = config.matchMode,
                senderAddress = sender,
                messageBody = body
            )
        }
    }

    fun allowsNotification(
        destination: DispatchDestination,
        config: ForwardingConfig,
        packageName: String,
        title: String,
        body: String
    ): Boolean {
        if (!destination.acceptNotifications) return false

        val hasCustomPkgs = destination.notificationPackageFilter.isNotEmpty()
        val hasCustomPattern = destination.notificationPatternFilter.isNotBlank()

        val resolveCustomPattern: (Set<String>) -> Boolean = { pkgs ->
            val rawPattern = destination.notificationPatternFilter.trim()
            val (mode, effectivePattern) = if (rawPattern.startsWith("regex:", ignoreCase = true)) {
                NotificationFormatMode.REGEX_PATTERN to rawPattern.substring(6).trim()
            } else {
                NotificationFormatMode.CONTAINS_KEYWORD to rawPattern
            }
            NotificationMatcher.matches(
                selectedPackages = pkgs,
                mode = mode,
                pattern = effectivePattern,
                packageName = packageName,
                title = title,
                body = body,
                captureAll = false
            )
        }

        if (hasCustomPkgs) {
            if (packageName !in destination.notificationPackageFilter) return false
            return if (hasCustomPattern) {
                resolveCustomPattern(destination.notificationPackageFilter)
            } else {
                NotificationMatcher.extractNotificationText(title, body).isNotBlank()
            }
        }

        if (hasCustomPattern) {
            val allowedByGlobalScope = NotificationCaptureRule.allowsPackage(
                config.notificationCaptureAll,
                config.notificationPackages,
                packageName
            )
            if (!allowedByGlobalScope) return false
            return resolveCustomPattern(setOf(packageName))
        }

        return NotificationMatcher.matches(
            selectedPackages = config.notificationPackages,
            mode = config.notificationFormatMode,
            pattern = config.notificationPattern,
            packageName = packageName,
            title = title,
            body = body,
            captureAll = config.notificationCaptureAll
        )
    }

    /**
     * Returns every package that the fast notification listener snapshot must let through:
     * the global selection UNION every enabled complete destination's custom package filter.
     */
    fun effectiveAllowedPackages(
        config: ForwardingConfig,
        destinations: List<DispatchDestination>
    ): Set<String> {
        val result = config.notificationPackages.toMutableSet()
        destinations.forEach { dest ->
            if (dest.enabled && dest.isComplete && dest.acceptNotifications) {
                result.addAll(dest.notificationPackageFilter)
            }
        }
        return result
    }
}
