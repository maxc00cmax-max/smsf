package com.example.sms

import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode

enum class DiagnosticLevel {
    SUCCESS,
    WARNING,
    FAILED
}

enum class DiagnosticAction(val labelArabic: String) {
    GRANT_SMS_PERMISSIONS("منح صلاحية SMS"),
    GRANT_SEND_SMS("منح إرسال SMS"),
    GRANT_PHONE_STATE("منح إذن الشرائح"),
    OPEN_NOTIFICATION_ACCESS("تفعيل قراءة الإشعارات"),
    OPEN_APP_INFO("فتح معلومات التطبيق"),
    OPEN_BATTERY_EXEMPT("إلغاء قيود البطارية"),
    OPEN_BACKGROUND_DATA("السماح ببيانات الخلفية"),
    OPEN_AUTO_REVOKE("منع إيقاف الصلاحيات"),
    OPEN_OEM_AUTOSTART("التشغيل التلقائي"),
    OPEN_DATE_SETTINGS("ضبط الوقت والتاريخ")
}

data class SettingsChangeDiagnostic(
    val actionTitle: String,
    val level: DiagnosticLevel,
    val summaryArabic: String,
    val details: List<String> = emptyList(),
    val actions: List<DiagnosticAction> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
)

object SettingsAnalyzer {

    /**
     * Stands in for a real package when the shop turned on capture-all and selected nothing: the
     * rule allows every package in that mode, so any name proves the same thing.
     */
    private const val SAMPLE_PACKAGE_NAME = "com.example.sample"

    private fun notificationScopeArabic(selectedPackages: Set<String>, captureAll: Boolean): String =
        if (captureAll) "كل التطبيقات" else "${selectedPackages.size} تطبيق"

    fun verifyAndAnalyzeSmsSave(
        smsEnabled: Boolean,
        requestedSection: String,
        requestedMode: SectionMatchMode,
        inboxMatchCount: Int,
        sampleSender: String,
        sampleBody: String,
        permissions: PermissionsSnapshot
    ): Pair<Boolean, SettingsChangeDiagnostic> {
        if (!smsEnabled) {
            return true to SettingsChangeDiagnostic(
                actionTitle = "توجيه SMS",
                level = DiagnosticLevel.SUCCESS,
                summaryArabic = "تم إيقاف مصدر SMS بنجاح."
            )
        }

        if (!permissions.readSms || !permissions.receiveSms) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص SMS",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: صلاحية قراءة واستقبال SMS غير مفعلة.",
                details = listOf("امنح صلاحية SMS أولاً ثم أعد الحفظ. إذا ظهرت «إعدادات مقيدة» فاسمح بها من معلومات التطبيق."),
                actions = listOf(DiagnosticAction.GRANT_SMS_PERMISSIONS, DiagnosticAction.OPEN_APP_INFO)
            )
        }

        val cleanSection = if (requestedMode == SectionMatchMode.ALL_SMS) "" else requestedSection.trim()
        if (requestedMode != SectionMatchMode.ALL_SMS && cleanSection.isBlank()) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص SMS",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: اسم القسم فارغ.",
                details = listOf("اكتب اسم المرسل أو اختر كل رسائل SMS.")
            )
        }

        if (requestedMode == SectionMatchMode.ALL_SMS) {
            return true to SettingsChangeDiagnostic(
                actionTitle = "فحص SMS",
                level = DiagnosticLevel.SUCCESS,
                summaryArabic = "تم الاختبار بنجاح ✓ وضع كل رسائل SMS جاهز."
            )
        }

        val sampleProvided = sampleSender.isNotBlank() || sampleBody.isNotBlank()
        val sampleMatched = sampleProvided && SectionMatcher.matches(
            sectionQuery = cleanSection,
            mode = requestedMode,
            senderAddress = sampleSender,
            messageBody = sampleBody
        )

        if (sampleProvided && !sampleMatched) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص SMS",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: الرسالة التجريبية لا تطابق ($cleanSection).",
                details = listOf("عدّل اسم القسم أو غيّر الوضع إلى (المرسل أو النص).")
            )
        }

        if (inboxMatchCount <= 0 && !sampleMatched) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص SMS",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "لم يُعثر على رسالة مطابقة لـ ($cleanSection) في الصندوق.",
                details = listOf("اختر من الاقتراحات أو أدخل رسالة تجريبية للتحقق.")
            )
        }

        val detail = if (inboxMatchCount > 0) {
            "تطابق فعلي في الصندوق: $inboxMatchCount رسالة"
        } else {
            "تطابق الاختبار التجريبي بنجاح"
        }
        return true to SettingsChangeDiagnostic(
            actionTitle = "فحص SMS",
            level = DiagnosticLevel.SUCCESS,
            summaryArabic = "نجح الاختبار ✓ تم حفظ قسم ($cleanSection).",
            details = listOf(detail)
        )
    }

    fun verifyAndAnalyzeNotificationSave(
        enabled: Boolean,
        selectedPackages: Set<String>,
        captureAll: Boolean = false,
        mode: NotificationFormatMode,
        pattern: String,
        sampleTitle: String,
        sampleBody: String,
        permissions: PermissionsSnapshot
    ): Pair<Boolean, SettingsChangeDiagnostic> {
        if (!enabled) {
            return true to SettingsChangeDiagnostic(
                actionTitle = "توجيه الإشعارات",
                level = DiagnosticLevel.SUCCESS,
                summaryArabic = "تم إيقاف التقاط الإشعارات."
            )
        }

        if (!permissions.notificationAccessGranted) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الإشعارات",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: إذن قراءة الإشعارات غير مفعل.",
                details = listOf(
                    "فعّل «حصن الرسائل» من شاشة الوصول للإشعارات.",
                    "في أندرويد 13+ إذا كان الزر مقفولاً (إعداد مقيد): افتح معلومات التطبيق ← ⋮ ← السماح بالإعدادات المقيدة."
                ),
                actions = listOf(DiagnosticAction.OPEN_NOTIFICATION_ACCESS, DiagnosticAction.OPEN_APP_INFO)
            )
        }

        if (!captureAll && selectedPackages.isEmpty()) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الإشعارات",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: لم تختر أي تطبيق.",
                details = listOf("اختر التطبيق المستهدف من القائمة.")
            )
        }

        val patternError = NotificationMatcher.validatePattern(mode, pattern)
        if (patternError != null) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الإشعارات",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: $patternError."
            )
        }

        val testTitle = sampleTitle.trim()
        val testBody = sampleBody.trim()
        if (mode != NotificationFormatMode.ALL_FROM_APP) {
            if (testTitle.isBlank() && testBody.isBlank()) {
                return false to SettingsChangeDiagnostic(
                    actionTitle = "فحص الإشعارات",
                    level = DiagnosticLevel.FAILED,
                    summaryArabic = "فشل الاختبار: أدخل نص إشعار تجريبي للتحقق من الصيغة."
                )
            }
            val matched = NotificationMatcher.matches(
                selectedPackages = selectedPackages,
                mode = mode,
                pattern = pattern,
                packageName = selectedPackages.firstOrNull() ?: SAMPLE_PACKAGE_NAME,
                title = testTitle,
                body = testBody,
                captureAll = captureAll
            )
            if (!matched) {
                return false to SettingsChangeDiagnostic(
                    actionTitle = "فحص الإشعارات",
                    level = DiagnosticLevel.FAILED,
                    summaryArabic = "فشل الاختبار: الإشعار التجريبي لا يطابق الصيغة.",
                    details = listOf("عدّل الكلمات أو صيغة Regex ثم أعد الاختبار.")
                )
            }
        }

        return true to SettingsChangeDiagnostic(
            actionTitle = "فحص الإشعارات",
            level = DiagnosticLevel.SUCCESS,
            summaryArabic = "نجح الاختبار ✓ مراقبة (${notificationScopeArabic(selectedPackages, captureAll)}) مفعلة."
        )
    }

    fun analyzeTargetPhoneAndSimSave(
        requestedPhone: String,
        requestedSubId: Int,
        includeHeader: Boolean,
        persisted: ForwardingConfig,
        permissions: PermissionsSnapshot,
        activeSims: List<SimSlotInfo>
    ): Pair<Boolean, SettingsChangeDiagnostic> {
        val cleanPhone = requestedPhone.trim()
        val digitsCount = cleanPhone.count { it.isDigit() }
        if (digitsCount !in 8..16) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الرقم والشريحة",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: أدخل رقم هاتف صحيح (8 إلى 16 رقم)."
            )
        }

        if (!permissions.sendSms) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الرقم والشريحة",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "فشل الاختبار: صلاحية إرسال SMS غير ممنوحة.",
                details = listOf("امنح إذن إرسال SMS، وإذا رفض النظام افتح معلومات التطبيق."),
                actions = listOf(DiagnosticAction.GRANT_SEND_SMS, DiagnosticAction.OPEN_APP_INFO)
            )
        }

        val sim = SimSendTargetLabel.resolve(requestedSubId, activeSims)
        if (!permissions.readPhoneState || sim == null) {
            val reason = if (!permissions.readPhoneState) "امنح إذن عرض الشرائح أولاً."
            else SimSendTargetLabel.describe(requestedSubId, activeSims)
            val actions = if (!permissions.readPhoneState) {
                listOf(DiagnosticAction.GRANT_PHONE_STATE, DiagnosticAction.OPEN_APP_INFO)
            } else {
                emptyList()
            }
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الرقم والشريحة",
                level = DiagnosticLevel.FAILED,
                summaryArabic = reason,
                actions = actions
            )
        }

        if (persisted.targetPhoneNumber != cleanPhone ||
            persisted.preferredSubscriptionId != requestedSubId ||
            persisted.includeSenderHeader != includeHeader
        ) {
            return false to SettingsChangeDiagnostic(
                actionTitle = "فحص الرقم والشريحة",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "تعذر حفظ الرقم في الخزنة المشفرة."
            )
        }

        val simDesc = "شريحة ${sim.slotIndex} (${sim.displayName})"

        return true to SettingsChangeDiagnostic(
            actionTitle = "فحص الرقم والشريحة",
            level = DiagnosticLevel.SUCCESS,
            summaryArabic = "نجح الاختبار ✓ الرقم ($cleanPhone) • الشريحة ($simDesc)."
        )
    }

    fun analyzeServiceToggle(
        enableRequested: Boolean,
        persisted: ForwardingConfig,
        permissions: PermissionsSnapshot
    ): SettingsChangeDiagnostic {
        if (!enableRequested) {
            return SettingsChangeDiagnostic(
                actionTitle = "حالة الخدمة",
                level = DiagnosticLevel.SUCCESS,
                summaryArabic = "تم إيقاف التوجيه."
            )
        }

        val failures = mutableListOf<String>()
        val failureActions = linkedSetOf<DiagnosticAction>()
        if (persisted.needsSmsSendPermission && !permissions.sendSms) {
            failures += "صلاحية إرسال SMS"
            failureActions += DiagnosticAction.GRANT_SEND_SMS
        }
        if (persisted.needsSmsSendPermission && !permissions.readPhoneState) {
            failures += "صلاحية معلومات الشريحة"
            failureActions += DiagnosticAction.GRANT_PHONE_STATE
        }
        if (!persisted.isDestinationReady) failures += "إعداد وتفعيل وجهة واحدة على الأقل"
        if (!persisted.smsForwardingEnabled && !persisted.notificationForwardingEnabled) {
            failures += "تفعيل مصدر واحد (SMS أو الإشعارات)"
        }
        if (persisted.smsForwardingEnabled) {
            if (!permissions.readSms || !permissions.receiveSms) {
                failures += "صلاحية قراءة/استقبال SMS"
                failureActions += DiagnosticAction.GRANT_SMS_PERMISSIONS
            }
            if (!persisted.smsRuleVerified) failures += "نجاح اختبار قسم SMS"
        }
        if (persisted.notificationForwardingEnabled) {
            if (!permissions.notificationAccessGranted) {
                failures += "إذن قراءة الإشعارات"
                failureActions += DiagnosticAction.OPEN_NOTIFICATION_ACCESS
                failureActions += DiagnosticAction.OPEN_APP_INFO
            }
            if (!persisted.notificationRuleVerified) failures += "نجاح اختبار صيغة الإشعارات"
        }

        if (failures.isNotEmpty() || !persisted.isForwardingEnabled) {
            return SettingsChangeDiagnostic(
                actionTitle = "تعذر التشغيل",
                level = DiagnosticLevel.FAILED,
                summaryArabic = "اضبط واختبر العناصر التالية أولاً:",
                details = failures,
                actions = failureActions.toList()
            )
        }

        val warnings = mutableListOf<String>()
        val warningActions = linkedSetOf<DiagnosticAction>()
        if (!permissions.batteryOptimizationIgnored) {
            warnings += "إزالة قيود البطارية"
            warningActions += DiagnosticAction.OPEN_BATTERY_EXEMPT
        }
        if (!permissions.backgroundUnrestricted) {
            warnings += "تشغيل غير مقيد بالخلفية"
            warningActions += DiagnosticAction.OPEN_APP_INFO
        }
        if (!permissions.backgroundDataAllowed) {
            warnings += "بيانات الخلفية بدون قيود"
            warningActions += DiagnosticAction.OPEN_BACKGROUND_DATA
        }
        if (!permissions.postNotifications) {
            warnings += "صلاحية الإشعارات"
            warningActions += DiagnosticAction.OPEN_APP_INFO
        }
        if (!permissions.autoRevokeWhitelisted) {
            warnings += "منع سحب الصلاحيات"
            warningActions += DiagnosticAction.OPEN_AUTO_REVOKE
        }

        return if (warnings.isEmpty()) {
            SettingsChangeDiagnostic(
                actionTitle = "الخدمة نشطة 24/7",
                level = DiagnosticLevel.SUCCESS,
                summaryArabic = "الاختبار مكتمل 100% — التوجيه يعمل الآن."
            )
        } else {
            warningActions += DiagnosticAction.OPEN_OEM_AUTOSTART
            SettingsChangeDiagnostic(
                actionTitle = "الخدمة نشطة",
                level = DiagnosticLevel.WARNING,
                summaryArabic = "يعمل الآن، يُفضّل استكمال:",
                details = warnings,
                actions = warningActions.toList()
            )
        }
    }
}
