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
    ): Boolean = refusalReason(destination, config, packageName, title, body) == null

    /**
     * Why this destination refused the notification, in words the log can show, or null when it
     * did not refuse. One function, so the reason a row is logged with is the reason the routing
     * actually applied. An empty per-destination filter is not "no apps": it means "inherit the
     * global selection".
     */
    fun refusalReason(
        destination: DispatchDestination,
        config: ForwardingConfig,
        packageName: String,
        title: String,
        body: String
    ): String? {
        if (!destination.acceptNotifications) return "الوجهة مقفول عليها استقبال إشعارات التطبيقات"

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
            if (packageName !in destination.notificationPackageFilter) {
                val allowed = destination.notificationPackageFilter.sorted().joinToString(", ")
                return "فلتر التطبيقات بتاعها بيسمح بـ: $allowed — والتطبيق ده مش فيه"
            }
            return if (hasCustomPattern) {
                if (resolveCustomPattern(destination.notificationPackageFilter)) null
                else "فلتر النص «${destination.notificationPatternFilter.trim()}» مش مطابق"
            } else {
                if (NotificationMatcher.extractNotificationText(title, body).isNotBlank()) null
                else "الإشعار بلا نص"
            }
        }

        if (hasCustomPattern) {
            val allowedByGlobalScope = NotificationCaptureRule.allowsPackage(
                config.notificationCaptureAll,
                config.notificationPackages,
                packageName
            )
            if (!allowedByGlobalScope) return globalScopeRefusal(config)
            return if (resolveCustomPattern(setOf(packageName))) null
            else "فلتر النص «${destination.notificationPatternFilter.trim()}» مش مطابق"
        }

        return if (NotificationMatcher.matches(
                selectedPackages = config.notificationPackages,
                mode = config.notificationFormatMode,
                pattern = config.notificationPattern,
                packageName = packageName,
                title = title,
                body = body,
                captureAll = config.notificationCaptureAll
            )
        ) {
            null
        } else {
            globalRefusal(config, packageName, title, body)
        }
    }

    /** The global rule's own words, so a refusal never points at a destination that has no filter. */
    private fun globalRefusal(
        config: ForwardingConfig,
        packageName: String,
        title: String,
        body: String
    ): String {
        if (!NotificationCaptureRule.allowsPackage(
                config.notificationCaptureAll,
                config.notificationPackages,
                packageName
            )
        ) {
            return globalScopeRefusal(config)
        }
        return when (config.notificationFormatMode) {
            NotificationFormatMode.ALL_FROM_APP -> "الإعداد العام يسمح بكل التطبيقات — الرفض مش من الإعداد العام"
            NotificationFormatMode.CONTAINS_KEYWORD ->
                if (config.notificationPattern.isBlank()) {
                    "المود «كلمة» والكلمة فاضية — ده بيرفض كل حاجة. اختاري «الكل» أو اكتبي كلمة"
                } else {
                    "كلمة الفلتر العامة «${config.notificationPattern.trim()}» مش موجودة في الإشعار"
                }
            NotificationFormatMode.REGEX_PATTERN ->
                "صيغة الـRegex العامة «${config.notificationPattern.trim()}» مش مطابقة أو غير صالحة"
        }
    }

    private fun globalScopeRefusal(config: ForwardingConfig): String =
        if (config.notificationCaptureAll) {
            "الإعداد العام مش مطابق"
        } else {
            val allowed = config.notificationPackages.sorted().joinToString(", ").ifBlank { "مفيش تطبيقات مختارة" }
            "«كل التطبيقات» مقفول في الإعداد العام، والمختار: $allowed"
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
