package com.example.sms

import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.NotificationRuleDraft
import com.example.data.SectionMatchMode

enum class RepairPage {
    PERMISSIONS,
    SMS_SOURCE,
    NOTIFICATION_TARGET,
    DESTINATIONS,
    MAINTENANCE
}

enum class RepairSeverity {
    CRITICAL,
    WARNING
}

/**
 * Executable one-tap solutions offered by [ConfigRepairEngine]. Every conflict or invalid input
 * maps to a concrete action instead of a dead-end rejection message.
 */
sealed interface RepairAction {
    data class OpenPage(val page: RepairPage) : RepairAction
    data class OpenAddGeneralBotPrompt(val draft: NotificationRuleDraft) : RepairAction
    data class ConvertBotToGeneral(val destinationId: String) : RepairAction
    data class SwitchGlobalToScopedPackages(val packages: Set<String>) : RepairAction
    data class EnableSourceOnBot(
        val destinationId: String,
        val acceptSms: Boolean,
        val acceptNotifications: Boolean
    ) : RepairAction
    data object SwitchSmsToAll : RepairAction
    data object SwitchNotificationToAllApps : RepairAction
    data class SwitchNotificationRegexToKeyword(val suggestedKeyword: String) : RepairAction
    data class SwitchBotRegexToKeyword(val destinationId: String, val suggestedKeyword: String) : RepairAction
    data object SwitchChannelToTelegramOnly : RepairAction
    data object RequestSmsSendPermission : RepairAction
    data object RequestSmsReadPermissions : RepairAction
    data object OpenNotificationAccess : RepairAction
    data object OpenBatterySettings : RepairAction
    data class MergeGlobalWithScopedPackages(val mergedPackages: Set<String>) : RepairAction
    data class EditExistingBot(val destinationId: String) : RepairAction
    data object RunAutoRecover : RepairAction
    data object RunSelfTestAndEnable : RepairAction
    data object DismissOnly : RepairAction
}

/**
 * Plain-Arabic repair card proposal surfaced whenever a user attempts an invalid/conflicting
 * configuration or when live runtime diagnostics detect an actionable problem.
 */
data class ConfigRepairProposal(
    val id: String,
    val titleArabic: String,
    val impactArabic: String,
    val severity: RepairSeverity,
    val primaryLabelArabic: String,
    val primaryAction: RepairAction,
    val secondaryLabelArabic: String? = null,
    val secondaryAction: RepairAction? = null
)

/**
 * Pure conflict-prevention & one-tap auto-repair engine covering all 12 common misconfiguration
 * scenarios so non-technical customers are always guided directly to a working fix.
 */
object ConfigRepairEngine {

    /** Strips regex metacharacters to propose a safe plain keyword when a regex fails validation. */
    fun extractPlainKeyword(regexPattern: String): String =
        regexPattern
            .removePrefix("regex:")
            .removePrefix("REGEX:")
            .replace(Regex("""\\.|[\^\$\.\*\+\?\(\)\[\]\{\}\|]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(40)

    /** Scenarios 1, 5, 7, 10: Global notification rule conflicts and fixes. */
    fun evaluateGlobalNotificationSave(
        draft: NotificationRuleDraft,
        config: ForwardingConfig,
        destinations: List<DispatchDestination>
    ): ConfigRepairProposal? {
        if (!draft.enabled) return null

        val scoped = NotificationScopeCoordinator.scopedNotificationBots(destinations)
        val general = NotificationScopeCoordinator.generalNotificationBots(destinations)

        // Scenario 7: Invalid regex -> offer 1-tap conversion to plain keyword search.
        if (draft.mode == NotificationFormatMode.REGEX_PATTERN) {
            val regexErr = NotificationMatcher.validatePattern(draft.mode, draft.pattern)
            if (regexErr != null) {
                val suggested = extractPlainKeyword(draft.pattern)
                return ConfigRepairProposal(
                    id = "notif_regex_invalid",
                    titleArabic = "نمط البحث المتقدم غير صالح",
                    impactArabic = "لن يلتقط التطبيق أي إشعار بهذا النمط ($regexErr).",
                    severity = RepairSeverity.CRITICAL,
                    primaryLabelArabic = if (suggested.isNotBlank()) {
                        "تحويل إلى كلمة «$suggested»"
                    } else {
                        "تحويل لوضع نصي بسيط"
                    },
                    primaryAction = RepairAction.SwitchNotificationRegexToKeyword(suggested),
                    secondaryLabelArabic = "تعديل النمط يدوياً",
                    secondaryAction = RepairAction.OpenPage(RepairPage.NOTIFICATION_TARGET)
                )
            }
        }

        // Scenario 5: Specific apps chosen with zero packages selected.
        if (!draft.captureAll && draft.selectedPackages.isEmpty() && scoped.isEmpty()) {
            return ConfigRepairProposal(
                id = "notif_no_apps_selected",
                titleArabic = "لم يتم تحديد أي تطبيق",
                impactArabic = "لن يصل أي إشعار حتى تختار تطبيقاً واحداً على الأقل أو تفعّل «كل التطبيقات».",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "اختيار التطبيقات الآن",
                primaryAction = RepairAction.OpenPage(RepairPage.NOTIFICATION_TARGET),
                secondaryLabelArabic = "تفعيل كل التطبيقات",
                secondaryAction = RepairAction.SwitchNotificationToAllApps
            )
        }

        // Scenario 1: Global "All Apps" enabled while every notification bot is pinned to specific apps.
        if (draft.captureAll && scoped.isNotEmpty() && general.isEmpty()) {
            val firstScoped = scoped.first()
            val names = scoped.joinToString("، ") { it.displayLabel() }
            val appsCount = scoped.flatMap { it.notificationPackageFilter }.toSet().size
            return ConfigRepairProposal(
                id = "global_all_needs_general_bot",
                titleArabic = "تعارض مع تخصيص البوت الحالي",
                impactArabic = "البوت ($names) مخصص لـ $appsCount تطبيق فقط، ولن يستقبل باقي الإشعارات.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "إضافة بوت عام جديد",
                primaryAction = RepairAction.OpenAddGeneralBotPrompt(draft),
                secondaryLabelArabic = "تحويل «${firstScoped.displayLabel()}» لبوت عام",
                secondaryAction = RepairAction.ConvertBotToGeneral(firstScoped.id)
            )
        }

        // Scenario 10: Global specific apps disjoint from scoped bot's apps -> offer merge or keep separate.
        val allScopedPkgs = scoped.flatMap { it.notificationPackageFilter }.toSet()
        if (!draft.captureAll &&
            draft.selectedPackages.isNotEmpty() &&
            allScopedPkgs.isNotEmpty() &&
            draft.selectedPackages.none { it in allScopedPkgs } &&
            general.isEmpty()
        ) {
            return ConfigRepairProposal(
                id = "notif_disjoint_no_general_bot",
                titleArabic = "التطبيقات المختارة لا يغطيها أي بوت عام",
                impactArabic = "البوت الحالي يراقب تطبيقاته الخاصة فقط، ولن تصل إشعارات القائمة الجديدة.",
                severity = RepairSeverity.WARNING,
                primaryLabelArabic = "إضافة بوت عام لهذه القائمة",
                primaryAction = RepairAction.OpenAddGeneralBotPrompt(draft),
                secondaryLabelArabic = "دمج القوائم على البوت الحالي",
                secondaryAction = RepairAction.MergeGlobalWithScopedPackages(draft.selectedPackages + allScopedPkgs)
            )
        }

        // Scenario 3: Notifications enabled but no bot accepts notifications.
        val enabledTelegram = destinations.filter {
            it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete
        }
        if (enabledTelegram.isNotEmpty() && enabledTelegram.none { it.acceptNotifications }) {
            val first = enabledTelegram.first()
            return ConfigRepairProposal(
                id = "notif_no_bot_accepts",
                titleArabic = "لا يوجد بوت يستقبل الإشعارات",
                impactArabic = "الإشعارات ستُلتقط ولكن لن تصل لأي بوت لأن استقبال الإشعارات مغلق في البوتات.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "تفعيل الإشعارات في «${first.displayLabel()}»",
                primaryAction = RepairAction.EnableSourceOnBot(
                    destinationId = first.id,
                    acceptSms = first.acceptSms,
                    acceptNotifications = true
                ),
                secondaryLabelArabic = "إضافة بوت جديد",
                secondaryAction = RepairAction.OpenPage(RepairPage.DESTINATIONS)
            )
        }

        return null
    }

    /** Scenarios 2, 4, 7, 8: Saving or editing a Telegram bot/destination. */
    fun evaluateBotSave(
        candidate: DispatchDestination,
        existingDestinations: List<DispatchDestination>,
        config: ForwardingConfig,
        permissions: PermissionsSnapshot
    ): ConfigRepairProposal? {
        // Scenario 4: Bot saved with neither SMS nor Notifications enabled.
        if (!candidate.acceptSms && !candidate.acceptNotifications) {
            val preferNotif = config.notificationForwardingEnabled || !config.smsForwardingEnabled
            val preferSms = config.smsForwardingEnabled || !config.notificationForwardingEnabled
            val label = when {
                preferSms && preferNotif -> "تفعيل SMS والإشعارات"
                preferNotif -> "تفعيل الإشعارات للبوت"
                else -> "تفعيل SMS للبوت"
            }
            return ConfigRepairProposal(
                id = "bot_no_sources",
                titleArabic = "البوت بدون أي مصدر استقبال",
                impactArabic = "لن تصل أي رسائل أو إشعارات لهذا البوت ما لم يُفعّل مصدر واحد على الأقل.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = label,
                primaryAction = RepairAction.EnableSourceOnBot(
                    destinationId = candidate.id,
                    acceptSms = preferSms,
                    acceptNotifications = preferNotif
                )
            )
        }

        // Scenario 8: Duplicate Telegram botToken + chatId.
        if (candidate.kind == DestinationKind.TELEGRAM && candidate.isComplete) {
            val duplicate = existingDestinations.firstOrNull {
                it.id != candidate.id &&
                    it.kind == DestinationKind.TELEGRAM &&
                    it.botToken == candidate.botToken &&
                    it.chatId == candidate.chatId
            }
            if (duplicate != null) {
                return ConfigRepairProposal(
                    id = "bot_duplicate_credentials",
                    titleArabic = "هذا البوت مضاف بالفعل",
                    impactArabic = "تكرار نفس التوكن ونفس المحادثة قد يسبب رسائل مكررة أو تعارض 409.",
                    severity = RepairSeverity.WARNING,
                    primaryLabelArabic = "تعديل «${duplicate.displayLabel()}» الحالي",
                    primaryAction = RepairAction.EditExistingBot(duplicate.id)
                )
            }
        }

        // Scenario 7 (bot-level): Invalid regex pattern in bot filter.
        val rawPattern = candidate.notificationPatternFilter.trim()
        if (candidate.acceptNotifications && rawPattern.startsWith("regex:", ignoreCase = true)) {
            val body = rawPattern.substring(6).trim()
            val error = NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, body)
            if (error != null) {
                val suggested = extractPlainKeyword(body)
                return ConfigRepairProposal(
                    id = "bot_regex_invalid",
                    titleArabic = "فلتر الإشعارات للبوت غير صالح",
                    impactArabic = "لن يستقبل البوت إشعارات بسبب خطأ في النمط ($error).",
                    severity = RepairSeverity.CRITICAL,
                    primaryLabelArabic = if (suggested.isNotBlank()) {
                        "تحويل إلى كلمة «$suggested»"
                    } else {
                        "إزالة الفلتر المعطّل"
                    },
                    primaryAction = RepairAction.SwitchBotRegexToKeyword(candidate.id, suggested)
                )
            }
        }

        // Scenario 2: Editing the last general bot removes global "All Apps" coverage.
        if (NotificationScopeCoordinator.willLeaveGlobalAllWithoutGeneralBot(
                updated = candidate,
                allDestinations = existingDestinations,
                config = config
            )
        ) {
            val scopedPkgs = existingDestinations
                .filterNot { it.id == candidate.id }
                .plus(candidate)
                .flatMap { it.notificationPackageFilter }
                .toSet()
            return ConfigRepairProposal(
                id = "bot_edit_leaves_global_uncovered",
                titleArabic = "هذا آخر بوت يغطي «كل التطبيقات»",
                impactArabic = "بتخصيصه لتطبيقات محددة، لن يكون هناك بوت عام لباقي إشعارات الهاتف.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "تحويل الإعداد العام لنفس التطبيقات",
                primaryAction = RepairAction.SwitchGlobalToScopedPackages(scopedPkgs),
                secondaryLabelArabic = "إبقاء هذا البوت عاماً",
                secondaryAction = RepairAction.ConvertBotToGeneral(candidate.id)
            )
        }

        // Scenario 9: SMS destination enabled without SEND_SMS permission.
        if (candidate.kind == DestinationKind.SMS && candidate.enabled && !permissions.sendSms) {
            return ConfigRepairProposal(
                id = "sms_dest_missing_permission",
                titleArabic = "صلاحية إرسال SMS غير ممنوحة",
                impactArabic = "لن يتمكن التطبيق من إرسال رسائل SMS للرقم المحدد حتى تُمنح الصلاحية.",
                severity = RepairSeverity.WARNING,
                primaryLabelArabic = "منح صلاحية الإرسال",
                primaryAction = RepairAction.RequestSmsSendPermission,
                secondaryLabelArabic = "الاعتماد على تليجرام فقط",
                secondaryAction = RepairAction.SwitchChannelToTelegramOnly
            )
        }

        return null
    }

    /** Scenario 2 (delete path): Protecting coverage before removing a bot. */
    fun evaluateBotDelete(
        target: DispatchDestination,
        allDestinations: List<DispatchDestination>,
        config: ForwardingConfig
    ): ConfigRepairProposal? {
        val remaining = allDestinations.filterNot { it.id == target.id }
        if (config.isForwardingEnabled && remaining.none { it.enabled && it.isComplete }) {
            return ConfigRepairProposal(
                id = "delete_last_destination",
                titleArabic = "هذه الوجهة الوحيدة النشطة",
                impactArabic = "بحذفها سيتوقف وصول الرسائل تماماً حتى تضيف وجهة أو بوتاً بديلاً.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "إضافة بديل أولاً",
                primaryAction = RepairAction.OpenPage(RepairPage.DESTINATIONS),
                secondaryLabelArabic = "تجاهل",
                secondaryAction = RepairAction.DismissOnly
            )
        }
        val remainingScoped = NotificationScopeCoordinator.scopedNotificationBots(remaining)
        val remainingGeneral = NotificationScopeCoordinator.generalNotificationBots(remaining)
        if (config.notificationForwardingEnabled &&
            config.notificationCaptureAll &&
            remainingScoped.isNotEmpty() &&
            remainingGeneral.isEmpty()
        ) {
            val pkgs = remainingScoped.flatMap { it.notificationPackageFilter }.toSet()
            return ConfigRepairProposal(
                id = "delete_last_general_bot",
                titleArabic = "حذف هذا البوت يترك «كل التطبيقات» بدون بوت عام",
                impactArabic = "ستبقى البوتات المخصصة لتطبيقاتها فقط، ولن تصل باقي إشعارات الهاتف.",
                severity = RepairSeverity.WARNING,
                primaryLabelArabic = "تحويل العام لتطبيقات البوتات المخصصة",
                primaryAction = RepairAction.SwitchGlobalToScopedPackages(pkgs),
                secondaryLabelArabic = "إضافة بوت عام جديد",
                secondaryAction = RepairAction.OpenPage(RepairPage.DESTINATIONS)
            )
        }
        return null
    }

    /** Scenarios 3, 6: SMS source rule validation with instant repair options. */
    fun evaluateSmsRuleSave(
        smsEnabled: Boolean,
        sectionName: String,
        mode: SectionMatchMode,
        destinations: List<DispatchDestination>,
        permissions: PermissionsSnapshot
    ): ConfigRepairProposal? {
        if (!smsEnabled) return null

        if (!permissions.readSms || !permissions.receiveSms) {
            return ConfigRepairProposal(
                id = "sms_source_missing_perms",
                titleArabic = "صلاحيات رسائل SMS ناقصة",
                impactArabic = "لن يتمكن التطبيق من رصد رسائل SMS حتى تمنح صلاحيتي الاستقبال والقراءة.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "منح صلاحيات SMS الآن",
                primaryAction = RepairAction.RequestSmsReadPermissions
            )
        }

        if (mode != SectionMatchMode.ALL_SMS && sectionName.isBlank()) {
            return ConfigRepairProposal(
                id = "sms_blank_section",
                titleArabic = "لم تحدد اسم المرسل أو الكلمة",
                impactArabic = "الحقل فارغ، لذا لن تطابق القاعدة أي رسالة SMS واردة.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "تحويل إلى «كل رسائل SMS»",
                primaryAction = RepairAction.SwitchSmsToAll,
                secondaryLabelArabic = "تعديل الحقل الآن",
                secondaryAction = RepairAction.OpenPage(RepairPage.SMS_SOURCE)
            )
        }

        val enabledTelegram = destinations.filter {
            it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete
        }
        if (enabledTelegram.isNotEmpty() && enabledTelegram.none { it.acceptSms }) {
            val first = enabledTelegram.first()
            return ConfigRepairProposal(
                id = "sms_no_bot_accepts",
                titleArabic = "لا يوجد بوت يستقبل رسائل SMS",
                impactArabic = "سيتم التقاط رسائل SMS دون إرسالها لأن استقبال SMS مغلق في البوتات.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "تفعيل SMS في «${first.displayLabel()}»",
                primaryAction = RepairAction.EnableSourceOnBot(
                    destinationId = first.id,
                    acceptSms = true,
                    acceptNotifications = first.acceptNotifications
                ),
                secondaryLabelArabic = "إضافة بوت جديد",
                secondaryAction = RepairAction.OpenPage(RepairPage.DESTINATIONS)
            )
        }

        return null
    }

    /** Scenario 9: Channel selection validation (Telegram / SMS / Both). */
    fun evaluateChannelSelection(
        selection: ChannelSelection,
        permissions: PermissionsSnapshot,
        destinations: List<DispatchDestination>
    ): ConfigRepairProposal? {
        if (selection.usesSms && !permissions.sendSms) {
            return ConfigRepairProposal(
                id = "channel_sms_no_permission",
                titleArabic = "قناة SMS تحتاج إذن الإرسال",
                impactArabic = "الإرسال عبر شريحة الهاتف لن يعمل بدون صلاحية SEND_SMS.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "منح صلاحية الإرسال",
                primaryAction = RepairAction.RequestSmsSendPermission,
                secondaryLabelArabic = "التحويل لتليجرام فقط",
                secondaryAction = RepairAction.SwitchChannelToTelegramOnly
            )
        }
        if (selection.usesTelegram && destinations.none {
                it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete
            }
        ) {
            return ConfigRepairProposal(
                id = "channel_telegram_no_bot",
                titleArabic = "لم يتم ربط أي بوت تليجرام",
                impactArabic = "تم اختيار تليجرام كقناة إرسال ولكن لا يوجد بوت مفعّل ومكتمل.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "إضافة بوت تليجرام الآن",
                primaryAction = RepairAction.OpenPage(RepairPage.DESTINATIONS)
            )
        }
        return null
    }

    /**
     * Scenario 11 & 12: Live scan used on Home & Setup Wizard to surface the single highest-impact
     * actionable repair proposal without overwhelming the customer with stacked walls of warnings.
     */
    fun topLiveProposal(
        config: ForwardingConfig,
        permissions: PermissionsSnapshot,
        listenerConnected: Boolean,
        serviceRunning: Boolean
    ): ConfigRepairProposal? {
        if (config.notificationForwardingEnabled && !permissions.notificationAccessGranted) {
            return ConfigRepairProposal(
                id = "live_notif_access",
                titleArabic = "إذن قراءة الإشعارات مطلوب",
                impactArabic = "لن يلتقط التطبيق إشعارات التطبيقات حتى يُفعّل الإذن من إعدادات الهاتف.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "فتح إذن الإشعارات",
                primaryAction = RepairAction.OpenNotificationAccess
            )
        }
        if (config.notificationForwardingEnabled &&
            permissions.notificationAccessGranted &&
            !listenerConnected
        ) {
            return ConfigRepairProposal(
                id = "live_listener_disconnected",
                titleArabic = "خدمة الإشعارات تحتاج إعادة ربط",
                impactArabic = "الإذن مفعّل لكن النظام فكّ الربط — اضغط إعادة الربط لإصلاحه فوراً.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "إعادة ربط تلقائي الآن",
                primaryAction = RepairAction.RunAutoRecover
            )
        }
        if (config.isForwardingEnabled && !config.isDestinationReady) {
            return ConfigRepairProposal(
                id = "live_no_destination",
                titleArabic = "أضف بوت تليجرام لاستقبال الرسائل",
                impactArabic = "لا توجد وجهة مفعّلة حالياً لإرسال الرسائل والإشعارات إليها.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "إضافة بوت الآن",
                primaryAction = RepairAction.OpenPage(RepairPage.DESTINATIONS)
            )
        }
        if (config.notificationForwardingEnabled &&
            config.notificationCaptureAll &&
            NotificationScopeCoordinator.scopedNotificationBots(config.destinations).isNotEmpty() &&
            NotificationScopeCoordinator.generalNotificationBots(config.destinations).isEmpty()
        ) {
            val draft = NotificationScopeCoordinator.draftFromConfig(config)
            val scoped = NotificationScopeCoordinator.scopedNotificationBots(config.destinations)
            return ConfigRepairProposal(
                id = "live_global_scope_conflict",
                titleArabic = "تعارض: «كل التطبيقات» بدون بوت عام",
                impactArabic = "كل البوتات الحالية مخصصة لتطبيقات محددة، لذا باقي الإشعارات لن تُرسل.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "إضافة بوت عام مستقل",
                primaryAction = RepairAction.OpenAddGeneralBotPrompt(draft),
                secondaryLabelArabic = "تحويل «${scoped.first().displayLabel()}» لبوت عام",
                secondaryAction = RepairAction.ConvertBotToGeneral(scoped.first().id)
            )
        }
        if (!permissions.batteryOptimizationIgnored && config.isForwardingEnabled) {
            return ConfigRepairProposal(
                id = "live_battery_restricted",
                titleArabic = "استثناء البطارية يحمي التطبيق من النوم",
                impactArabic = "قد يوقف الهاتف الخدمة عند قفل الشاشة إذا بقي التطبيق داخل توفير البطارية.",
                severity = RepairSeverity.WARNING,
                primaryLabelArabic = "إيقاف تقييد البطارية",
                primaryAction = RepairAction.OpenBatterySettings
            )
        }
        if (config.isForwardingEnabled && config.isReadyToForward && !serviceRunning) {
            return ConfigRepairProposal(
                id = "live_service_stopped",
                titleArabic = "خدمة التحويل متوقفة مؤقتاً",
                impactArabic = "اضغط تشغيل وإصلاح لاستعادة العمل في الخلفية فوراً.",
                severity = RepairSeverity.CRITICAL,
                primaryLabelArabic = "تشغيل الخدمة الآن",
                primaryAction = RepairAction.RunAutoRecover
            )
        }
        return null
    }
}
