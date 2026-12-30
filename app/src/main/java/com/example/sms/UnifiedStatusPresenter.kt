package com.example.sms

import com.example.data.DestinationKind
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState

enum class UnifiedTone {
    HEALTHY_PROVEN,
    ATTENTION,
    CRITICAL
}

enum class SetupStepId(val number: Int, val titleArabic: String) {
    PERMISSIONS(1, "الأذونات والحماية"),
    SOURCES(2, "مصادر الالتقاط"),
    BOTS(3, "البوتات والوجهات"),
    VERIFY(4, "التحقق والتشغيل")
}

data class SetupStepState(
    val id: SetupStepId,
    val subtitleArabic: String,
    val completed: Boolean,
    val isCurrent: Boolean
)

sealed interface UnifiedPrimaryAction {
    data object RunSelfTest : UnifiedPrimaryAction
    data object RunAutoRecover : UnifiedPrimaryAction
    data object EnableForwarding : UnifiedPrimaryAction
    data object OpenNotificationAccess : UnifiedPrimaryAction
    data object OpenBatterySettings : UnifiedPrimaryAction
    data object RequestSmsPermissions : UnifiedPrimaryAction
    data object OpenDestinations : UnifiedPrimaryAction
    data object OpenNotificationRules : UnifiedPrimaryAction
    data object OpenSmsRules : UnifiedPrimaryAction
    data object RequeueUndelivered : UnifiedPrimaryAction
    data object OpenPermissions : UnifiedPrimaryAction
}

/**
 * Single source of truth for the Home screen hero status card and the 4-step Setup Wizard.
 * Guarantees the UI never displays contradictory green "proven" and red "disconnected" cards at
 * the same time: the live current status always wins the headline, while historical evidence is
 * shown calmly as secondary context inside the same card.
 */
data class UnifiedDashboardStatus(
    val tone: UnifiedTone,
    val badgeArabic: String,
    val titleArabic: String,
    val summaryArabic: String,
    val proofLineArabic: String,
    val readinessPercent: Int,
    val primaryActionLabel: String,
    val primaryAction: UnifiedPrimaryAction,
    val secondaryIssues: List<ReadinessIssue>,
    val activeBotsCount: Int,
    val scopedBotsCount: Int,
    val generalBotsCount: Int,
    val setupSteps: List<SetupStepState>,
    val completedStepsCount: Int,
    val isSetupComplete: Boolean
)

object UnifiedStatusPresenter {

    fun present(
        config: ForwardingConfig,
        permissions: PermissionsSnapshot,
        listenerConnected: Boolean,
        serviceRunning: Boolean,
        licenseActive: Boolean,
        readiness: AppReadinessReport,
        selfTestPassed: Boolean = false
    ): UnifiedDashboardStatus {
        val activeBots = config.destinations.filter {
            it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete
        }
        val scopedBotsCount = NotificationScopeCoordinator.scopedNotificationBots(config.destinations).size
        val generalBotsCount = NotificationScopeCoordinator.generalNotificationBots(config.destinations).size

        val steps = buildSetupSteps(
            config = config,
            permissions = permissions,
            listenerConnected = listenerConnected,
            readiness = readiness,
            selfTestPassed = selfTestPassed
        )
        val completedStepsCount = steps.count { it.completed }
        val isSetupComplete = completedStepsCount == steps.size

        val captureLine = when {
            readiness.captureProof.ageLabelArabic.isNotBlank() &&
                readiness.captureProof.state == ProofState.PROVEN ->
                "آخر التقاط ${readiness.captureProof.ageLabelArabic}"
            else -> "لا يوجد التقاط مسجل بعد"
        }
        val deliveryLine = when {
            readiness.deliveryProof.ageLabelArabic.isNotBlank() &&
                readiness.deliveryProof.state == ProofState.PROVEN ->
                "آخر إرسال ${readiness.deliveryProof.ageLabelArabic}"
            else -> "لا يوجد إرسال مؤكد بعد"
        }
        val proofLine = "$captureLine • $deliveryLine"

        val topIssue = readiness.issues.firstOrNull()
        val tone = when {
            !licenseActive || !config.isForwardingEnabled || readiness.hasCriticalBlocker -> UnifiedTone.CRITICAL
            readiness.issues.isNotEmpty() ||
                readiness.deliveryProof.state != ProofState.PROVEN -> UnifiedTone.ATTENTION
            else -> UnifiedTone.HEALTHY_PROVEN
        }

        val (primaryLabel, primaryAction) = when {
            !config.isForwardingEnabled -> "تشغيل التحويل" to UnifiedPrimaryAction.EnableForwarding
            topIssue != null -> actionForIssue(topIssue)
            else -> "اختبار شامل" to UnifiedPrimaryAction.RunSelfTest
        }

        val (badge, title, summary) = when {
            !licenseActive -> Triple(
                "يتطلب تفعيل",
                "التطبيق بانتظار التفعيل",
                "أكمل تفعيل النسخة لبدء التقاط الرسائل وإرسالها تلقائياً."
            )
            !config.isForwardingEnabled -> Triple(
                "متوقف",
                "التحويل متوقف الآن",
                "اضغط «تشغيل التحويل» لتفعيل الرصد والإرسال في الخلفية."
            )
            topIssue != null && readiness.hasCriticalBlocker -> Triple(
                "يحتاج إصلاح",
                topIssue.titleArabic,
                topIssue.detailArabic
            )
            topIssue != null -> Triple(
                "ملاحظة",
                topIssue.titleArabic,
                topIssue.detailArabic
            )
            readiness.deliveryProof.state == ProofState.PROVEN -> Triple(
                "يعمل ومُثبت",
                "كل شيء يعمل بثبات",
                "الالتقاط والإرسال التلقائي يعملان الآن بدون أي أخطاء."
            )
            else -> Triple(
                "جاهز للاختبار",
                "الإعدادات مكتملة",
                "شغّل «اختبار شامل» للتأكد من وصول إشعار حقيقي إلى بوت تليجرام."
            )
        }

        val secondaryIssues = if (topIssue != null) readiness.issues.drop(1) else emptyList()

        return UnifiedDashboardStatus(
            tone = tone,
            badgeArabic = badge,
            titleArabic = title,
            summaryArabic = summary,
            proofLineArabic = proofLine,
            readinessPercent = readiness.readinessPercent,
            primaryActionLabel = primaryLabel,
            primaryAction = primaryAction,
            secondaryIssues = secondaryIssues,
            activeBotsCount = activeBots.size,
            scopedBotsCount = scopedBotsCount,
            generalBotsCount = generalBotsCount,
            setupSteps = steps,
            completedStepsCount = completedStepsCount,
            isSetupComplete = isSetupComplete
        )
    }

    private fun actionForIssue(issue: ReadinessIssue): Pair<String, UnifiedPrimaryAction> =
        when (issue.fixTarget) {
            ReadinessFixTarget.ENABLE_FORWARDING ->
                "تشغيل التحويل" to UnifiedPrimaryAction.EnableForwarding
            ReadinessFixTarget.REBIND_LISTENER,
            ReadinessFixTarget.NONE ->
                issue.fixLabelArabic.ifBlank { "إصلاح تلقائي" } to UnifiedPrimaryAction.RunAutoRecover
            ReadinessFixTarget.OPEN_NOTIFICATION_ACCESS ->
                "تفعيل الإذن" to UnifiedPrimaryAction.OpenNotificationAccess
            ReadinessFixTarget.OPEN_BATTERY_EXEMPT,
            ReadinessFixTarget.OPEN_BACKGROUND_DATA,
            ReadinessFixTarget.OPEN_APP_INFO,
            ReadinessFixTarget.OPEN_AUTO_REVOKE,
            ReadinessFixTarget.OPEN_OEM_AUTOSTART,
            ReadinessFixTarget.OPEN_DATE_SETTINGS ->
                issue.fixLabelArabic.ifBlank { "إصلاح الإعداد" } to UnifiedPrimaryAction.OpenBatterySettings
            ReadinessFixTarget.GRANT_SMS_PERMISSIONS,
            ReadinessFixTarget.GRANT_SEND_SMS,
            ReadinessFixTarget.GRANT_PHONE_STATE ->
                issue.fixLabelArabic.ifBlank { "منح الصلاحية" } to UnifiedPrimaryAction.RequestSmsPermissions
            ReadinessFixTarget.DESTINATIONS_PAGE ->
                "إعداد البوتات" to UnifiedPrimaryAction.OpenDestinations
            ReadinessFixTarget.NOTIFICATION_TARGET_PAGE ->
                "إعداد الإشعارات" to UnifiedPrimaryAction.OpenNotificationRules
            ReadinessFixTarget.SMS_SOURCE_PAGE ->
                "إعداد SMS" to UnifiedPrimaryAction.OpenSmsRules
            ReadinessFixTarget.RETRY_DROPPED ->
                "إعادة الإرسال" to UnifiedPrimaryAction.RequeueUndelivered
            ReadinessFixTarget.RUN_SELF_TEST ->
                "اختبار شامل" to UnifiedPrimaryAction.RunSelfTest
            ReadinessFixTarget.PERMISSIONS_PAGE ->
                "مراجعة الأذونات" to UnifiedPrimaryAction.OpenPermissions
        }

    private fun buildSetupSteps(
        config: ForwardingConfig,
        permissions: PermissionsSnapshot,
        listenerConnected: Boolean,
        readiness: AppReadinessReport,
        selfTestPassed: Boolean
    ): List<SetupStepState> {
        val permsDone = permissions.allSystemImmunityGranted &&
            (!config.notificationForwardingEnabled || listenerConnected)
        val sourcesDone = (config.smsForwardingEnabled && config.isSmsSourceReady) ||
            (config.notificationForwardingEnabled && config.isNotificationSourceReady)
        val botsDone = config.isDestinationReady
        val verifyDone = permsDone && sourcesDone && botsDone &&
            config.isForwardingEnabled &&
            !readiness.hasCriticalBlocker &&
            (selfTestPassed || readiness.deliveryProof.state == ProofState.PROVEN)

        val raw = listOf(
            SetupStepId.PERMISSIONS to (
                if (permsDone) "جميع الأذونات الأساسية والربط مفعّلة"
                else "منح إذن الإشعارات/SMS واستثناء البطارية"
                ) to permsDone,
            SetupStepId.SOURCES to (
                if (sourcesDone) {
                    buildString {
                        val parts = buildList {
                            if (config.notificationForwardingEnabled) {
                                add(if (config.notificationCaptureAll) "كل الإشعارات" else "${config.effectiveNotificationPackages().size} تطبيق")
                            }
                            if (config.smsForwardingEnabled) add("SMS")
                        }
                        append("مفعّل: ${parts.joinToString(" + ")}")
                    }
                } else {
                    "حدد الإشعارات أو رسائل SMS المطلوب رصدها"
                }
                ) to sourcesDone,
            SetupStepId.BOTS to (
                if (botsDone) {
                    val count = config.enabledDestinations().size
                    "$count وجهة مفعّلة وجاهزة للاستقبال"
                } else {
                    "أضف بوت تليجرام عام أو مخصص لتطبيقات محددة"
                }
                ) to botsDone,
            SetupStepId.VERIFY to (
                if (verifyDone) "مُختبر ويعمل الآن في الخلفية"
                else "تشغيل الاختبار الشامل وتفعيل التحويل"
                ) to verifyDone
        )

        val firstIncompleteIndex = raw.indexOfFirst { !it.second }
        return raw.mapIndexed { idx, (pair, done) ->
            SetupStepState(
                id = pair.first,
                subtitleArabic = pair.second,
                completed = done,
                isCurrent = idx == firstIncompleteIndex
            )
        }
    }
}
