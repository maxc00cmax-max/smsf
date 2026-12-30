package com.example.sms

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.NotificationRuleDraft

/**
 * UI prompt shown when the user tries to enable global "All Apps" notification forwarding while
 * every enabled Telegram notification bot is pinned to specific apps. Lets them add a dedicated
 * general bot immediately so scoped bots remain untouched on their assigned apps.
 */
data class GlobalScopeBotPrompt(
    val draft: NotificationRuleDraft,
    val scopedBotLabels: List<String>,
    val scopedAppsCount: Int,
    val reasonArabic: String,
    val isBusy: Boolean = false,
    val errorArabic: String? = null
)

/**
 * Coordinates global "All Apps" notification settings with per-bot app-specific filters so the
 * app refuses contradictory configurations instead of silently dropping notifications or overriding
 * a bot's pinned apps.
 */
object NotificationScopeCoordinator {

    sealed interface GlobalSaveDecision {
        data object Allowed : GlobalSaveDecision

        data class AllowedCoordinated(
            val scopedBots: List<DispatchDestination>,
            val generalBots: List<DispatchDestination>
        ) : GlobalSaveDecision

        data class BlockedNeedsGeneralBot(
            val scopedBots: List<DispatchDestination>,
            val scopedAppsCount: Int,
            val reasonArabic: String
        ) : GlobalSaveDecision

        data class WarningDisjointPackages(
            val scopedBots: List<DispatchDestination>,
            val reasonArabic: String
        ) : GlobalSaveDecision
    }

    /** Enabled, complete Telegram bots pinned to specific notification packages. */
    fun scopedNotificationBots(destinations: List<DispatchDestination>): List<DispatchDestination> =
        destinations.filter {
            it.kind == DestinationKind.TELEGRAM &&
                it.enabled &&
                it.isComplete &&
                it.acceptNotifications &&
                it.notificationPackageFilter.isNotEmpty()
        }

    /** Enabled, complete Telegram bots without a package filter (they follow global rules). */
    fun generalNotificationBots(destinations: List<DispatchDestination>): List<DispatchDestination> =
        destinations.filter {
            it.kind == DestinationKind.TELEGRAM &&
                it.enabled &&
                it.isComplete &&
                it.acceptNotifications &&
                it.notificationPackageFilter.isEmpty()
        }

    /**
     * Checks whether saving [draft] conflicts with existing per-bot notification filters.
     *
     * Rules:
     * 1. Turning notifications off or having no scoped bots is always allowed.
     * 2. Turning on `captureAll` when scoped bot(s) exist and NO general bot exists is BLOCKED,
     *    because scoped bots refuse to accept other apps; the user is prompted to add a dedicated
     *    general bot.
     * 3. Turning on `captureAll` when both scoped and general bots exist is ALLOWED with a
     *    coordination note confirming scoped bots stay strictly on their apps.
     * 4. Saving specific global packages disjoint from a scoped bot's packages succeeds with a
     *    warning clarifying that the scoped bot keeps watching its own apps.
     */
    fun evaluateGlobalSave(
        draft: NotificationRuleDraft,
        destinations: List<DispatchDestination>
    ): GlobalSaveDecision {
        if (!draft.enabled) return GlobalSaveDecision.Allowed
        val scoped = scopedNotificationBots(destinations)
        if (scoped.isEmpty()) return GlobalSaveDecision.Allowed

        val general = generalNotificationBots(destinations)
        val scopedAppsCount = scoped.flatMap { it.notificationPackageFilter }.toSet().size
        val scopedNames = scoped.joinToString("، ") { it.displayLabel() }

        if (draft.captureAll) {
            return if (general.isEmpty()) {
                GlobalSaveDecision.BlockedNeedsGeneralBot(
                    scopedBots = scoped,
                    scopedAppsCount = scopedAppsCount,
                    reasonArabic = "لا يمكن تفعيل «كل التطبيقات» لأن البوت الحالي ($scopedNames) " +
                        "مخصص لـ $scopedAppsCount تطبيق فقط ولا يوجد بوت عام يستقبل باقي الإشعارات. " +
                        "أضف بوتاً جديداً للإعدادات العامة ليبقى كل بوت على مهمته."
                )
            } else {
                GlobalSaveDecision.AllowedCoordinated(
                    scopedBots = scoped,
                    generalBots = general
                )
            }
        }

        val allScopedPackages = scoped.flatMap { it.notificationPackageFilter }.toSet()
        if (draft.selectedPackages.isNotEmpty() && draft.selectedPackages.none { it in allScopedPackages }) {
            return GlobalSaveDecision.WarningDisjointPackages(
                scopedBots = scoped,
                reasonArabic = "ملاحظة تنسيق: البوت ($scopedNames) ما زال مخصصاً لتطبيقاته ولن يتغير. " +
                    "التطبيقات المختارة هنا ستُرسل عبر البوتات العامة فقط."
            )
        }
        return GlobalSaveDecision.Allowed
    }

    /**
     * Validates a bot's routing configuration before saving.
     * Returns an Arabic error message if invalid, or null if valid.
     */
    fun validateBotRouting(destination: DispatchDestination): String? {
        if (!destination.acceptSms && !destination.acceptNotifications) {
            return "لا يمكن حفظ البوت بدون مصدر: فعّل SMS أو الإشعارات على الأقل."
        }
        val rawPattern = destination.notificationPatternFilter.trim()
        if (destination.acceptNotifications && rawPattern.startsWith("regex:", ignoreCase = true)) {
            val regexBody = rawPattern.substring(6).trim()
            val error = NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, regexBody)
            if (error != null) {
                return "صيغة فلتر الإشعارات للبوت غير صالحة: $error"
            }
        }
        return null
    }

    /**
     * True if replacing an existing destination with [updated] leaves global `captureAll = true`
     * with at least one scoped notification bot and zero general notification bots.
     */
    fun willLeaveGlobalAllWithoutGeneralBot(
        updated: DispatchDestination,
        allDestinations: List<DispatchDestination>,
        config: ForwardingConfig
    ): Boolean {
        if (!config.notificationForwardingEnabled || !config.notificationCaptureAll) return false
        val simulated = allDestinations.filterNot { it.id == updated.id } + updated
        val scoped = scopedNotificationBots(simulated)
        val general = generalNotificationBots(simulated)
        return scoped.isNotEmpty() && general.isEmpty()
    }

    /** True when the candidate token/chat pair already belongs to a scoped notification bot. */
    fun matchesExistingScopedBot(
        botToken: String,
        chatId: String,
        destinations: List<DispatchDestination>
    ): Boolean {
        val cleanToken = DispatchDestination.cleanTelegramInput(botToken)
        val cleanChat = DispatchDestination.cleanTelegramInput(chatId)
        return scopedNotificationBots(destinations).any {
            it.botToken == cleanToken && it.chatId == cleanChat
        }
    }

    /** Builds a verified global "All Apps" draft from current forwarding config. */
    fun draftFromConfig(config: ForwardingConfig): NotificationRuleDraft = NotificationRuleDraft(
        enabled = true,
        selectedPackages = config.notificationPackages,
        captureAll = true,
        captureOngoing = config.notificationCaptureOngoing,
        mode = config.notificationFormatMode,
        pattern = config.notificationPattern,
        sampleTitle = "",
        sampleBody = ""
    )

    /** Short Arabic summary line for the notification rule card, or null if no Telegram notification bots exist. */
    fun coordinationSummaryArabic(destinations: List<DispatchDestination>): String? {
        val scoped = scopedNotificationBots(destinations)
        val general = generalNotificationBots(destinations)
        if (scoped.isEmpty() && general.isEmpty()) return null
        return when {
            scoped.isNotEmpty() && general.isEmpty() ->
                "تنسيق البوتات: ${scoped.size} بوت مخصص لتطبيقات محددة • لا يوجد بوت عام"
            scoped.isNotEmpty() && general.isNotEmpty() ->
                "تنسيق البوتات: ${scoped.size} مخصص + ${general.size} عام لكل التطبيقات"
            else ->
                "تنسيق البوتات: ${general.size} بوت عام يتبع هذه الإعدادات"
        }
    }
}
