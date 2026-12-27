package com.example.sms

import com.example.data.ForwardingConfig

/**
 * The permissions the app actually needs, and why, in the order a shop owner should grant them.
 *
 * Every row is checked against the live system state, never against a remembered flag: a permission
 * revoked in settings must show as missing the moment she comes back. The list is deliberately
 * short, and nothing is asked for that the app does not use.
 */
enum class GateItem {
    NOTIFICATION_ACCESS,
    ACCESSIBILITY_CAPTURE,
    NOTIFICATION_POLICY,
    RECEIVE_SMS,
    READ_SMS,
    SEND_SMS,
    RECEIVE_MMS,
    PHONE_STATE,
    READ_PHONE_NUMBERS,
    READ_CONTACTS,
    POST_NOTIFICATIONS,
    BATTERY_EXEMPT,
    BACKGROUND_UNRESTRICTED,
    BACKGROUND_DATA,
    AUTO_REVOKE_EXEMPT,
    USAGE_STATS,
    WRITE_SETTINGS,
    EXACT_ALARM,
    FULL_SCREEN_INTENT,
    SYSTEM_ALERT_WINDOW
}

data class GateRow(
    val item: GateItem,
    val titleArabic: String,
    val whyArabic: String,
    val granted: Boolean,
    val required: Boolean
) {
    val needsAction: Boolean get() = required && !granted
}

object PermissionGatePolicy {

    /**
     * Startup gate proactively asks for deep notification access, DND policy, runtime SMS/SIM/contacts,
     * and anti-sleep/wake permissions upfront (with a skip option on the screen if any extra is optional).
     */
    @Suppress("UNUSED_PARAMETER")
    fun startupRows(permissions: PermissionsSnapshot, sdkInt: Int, config: ForwardingConfig): List<GateRow> =
        rows(permissions, sdkInt)

    fun allowsForwarding(config: ForwardingConfig, permissions: PermissionsSnapshot): Boolean =
        (!config.smsForwardingEnabled || (permissions.readSms && permissions.receiveSms)) &&
            (!config.notificationForwardingEnabled || permissions.notificationAccessGranted) &&
            (!config.needsSmsSendPermission || (permissions.sendSms && permissions.readPhoneState))

    fun rows(permissions: PermissionsSnapshot, sdkInt: Int): List<GateRow> {
        val rows = ArrayList<GateRow>(20)
        rows.add(
            GateRow(
                item = GateItem.NOTIFICATION_ACCESS,
                titleArabic = "الوصول إلى الإشعارات",
                whyArabic = "لقراءة إشعارات كل التطبيقات وسحب النشطة منها فوراً.",
                granted = permissions.notificationAccessGranted,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.ACCESSIBILITY_CAPTURE,
                titleArabic = "المحرك الاحتياطي للإشعارات (Accessibility)",
                whyArabic = "لاقتناص الإشعارات والتنبيهات المنبثقة حتى إذا أوقف الهاتف قارئ الإشعارات.",
                granted = permissions.accessibilityCaptureGranted,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.NOTIFICATION_POLICY,
                titleArabic = "سياسة عدم الإزعاج والإشعارات",
                whyArabic = "لتجاوز وضع عدم الإزعاج وضمان وصول التنبيهات الحساسة.",
                granted = permissions.notificationPolicyGranted,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.RECEIVE_SMS,
                titleArabic = "استقبال الرسائل",
                whyArabic = "لقراءة الرسالة الجديدة لحظة وصولها.",
                granted = permissions.receiveSms,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.READ_SMS,
                titleArabic = "قراءة الرسائل",
                whyArabic = "لالتقاط ما وصل والتطبيق مغلق.",
                granted = permissions.readSms,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.SEND_SMS,
                titleArabic = "إرسال الرسائل",
                whyArabic = "لإرسال الرسائل إلى رقم الهدف.",
                granted = permissions.sendSms,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.RECEIVE_MMS,
                titleArabic = "رسائل الوسائط و Push",
                whyArabic = "لاعتراض رسائل الدفع والوسائط الواردة عبر الشبكة.",
                granted = permissions.receiveMms,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.PHONE_STATE,
                titleArabic = "معلومات الشريحة",
                whyArabic = "لمعرفة الشريحة التي استقبلت أو ستُرسل منها.",
                granted = permissions.readPhoneState,
                required = true
            )
        )
        if (sdkInt >= 26) {
            rows.add(
                GateRow(
                    item = GateItem.READ_PHONE_NUMBERS,
                    titleArabic = "أرقام الشرائح",
                    whyArabic = "لتحديد أرقام الشرائح بدقة على أندرويد الحديث.",
                    granted = permissions.readPhoneNumbers,
                    required = true
                )
            )
        }
        rows.add(
            GateRow(
                item = GateItem.READ_CONTACTS,
                titleArabic = "جهات الاتصال",
                whyArabic = "لإظهار اسم المرسل المحفوظ بجانب الرقم.",
                granted = permissions.readContacts,
                required = true
            )
        )
        if (sdkInt >= 33) {
            rows.add(
                GateRow(
                    item = GateItem.POST_NOTIFICATIONS,
                    titleArabic = "إشعارات التطبيق",
                    whyArabic = "ليظهر إشعار الخدمة المستمرة وتنبيهات الأعطال.",
                    granted = permissions.postNotifications,
                    required = true
                )
            )
        }
        rows.add(
            GateRow(
                item = GateItem.BATTERY_EXEMPT,
                titleArabic = "إعفاء من توفير الطاقة",
                whyArabic = "لتبقى الخدمة تعمل بعد إغلاق الشاشة.",
                granted = permissions.batteryOptimizationIgnored,
                required = true
            )
        )
        if (sdkInt >= 28) {
            rows.add(
                GateRow(
                    item = GateItem.BACKGROUND_UNRESTRICTED,
                    titleArabic = "تشغيل غير مقيد بالخلفية",
                    whyArabic = "حتى لا يجمّد النظام الخدمة أو يوقفها عند الخمول.",
                    granted = permissions.backgroundUnrestricted,
                    required = true
                )
            )
        }
        rows.add(
            GateRow(
                item = GateItem.BACKGROUND_DATA,
                titleArabic = "بيانات الخلفية بدون قيود",
                whyArabic = "ليصل التوجيه لتيليجرام عند تفعيل موفر البيانات.",
                granted = permissions.backgroundDataAllowed,
                required = true
            )
        )
        if (sdkInt >= 30) {
            rows.add(
                GateRow(
                    item = GateItem.AUTO_REVOKE_EXEMPT,
                    titleArabic = "منع إيقاف الصلاحيات تلقائياً",
                    whyArabic = "لمنع سبات التطبيق وسحب صلاحياته بعد فترة بدون فتح.",
                    granted = permissions.autoRevokeWhitelisted,
                    required = true
                )
            )
        }
        rows.add(
            GateRow(
                item = GateItem.USAGE_STATS,
                titleArabic = "صلاحية الوصول لسجل الاستخدام",
                whyArabic = "لمعرفة التطبيقات النشطة ومنع تقييد خدمة الإشعارات أثناء العمل.",
                granted = permissions.usageStatsGranted,
                required = true
            )
        )
        rows.add(
            GateRow(
                item = GateItem.WRITE_SETTINGS,
                titleArabic = "صلاحية تعديل إعدادات النظام",
                whyArabic = "لدعم تنبيه الشاشة والصوت عند التقاط الإشعارات المهمة.",
                granted = permissions.writeSettingsGranted,
                required = true
            )
        )
        if (sdkInt >= 31) {
            rows.add(
                GateRow(
                    item = GateItem.EXACT_ALARM,
                    titleArabic = "المنبّهات الدقيقة بالخلفية",
                    whyArabic = "لإعادة تنشيط الخدمة ومراقب الإشعارات في وقتها أثناء السكون.",
                    granted = permissions.exactAlarmAllowed,
                    required = true
                )
            )
        }
        if (sdkInt >= 34) {
            rows.add(
                GateRow(
                    item = GateItem.FULL_SCREEN_INTENT,
                    titleArabic = "إيقاظ الشاشة والتنبيه الفوري",
                    whyArabic = "لإضاءة الشاشة فور التقاط رسالة أو إشعار مهم.",
                    granted = permissions.fullScreenIntentAllowed,
                    required = true
                )
            )
        }
        rows.add(
            GateRow(
                item = GateItem.SYSTEM_ALERT_WINDOW,
                titleArabic = "الظهور فوق التطبيقات",
                whyArabic = "لمنع النظام من حظر التشغيل الخلفي وإيقاظ الشاشة.",
                granted = permissions.overlayAllowed,
                required = true
            )
        )
        return rows
    }

    fun missing(rows: List<GateRow>): List<GateRow> = rows.filter { it.needsAction }

    fun isComplete(rows: List<GateRow>): Boolean = missing(rows).isEmpty()

    /** What the card says above the list: which permission, and nothing more. */
    fun summaryArabic(rows: List<GateRow>): String {
        val missing = missing(rows)
        return when (missing.size) {
            0 -> "كل الصلاحيات ممنوحة."
            1 -> "تبقّى صلاحية واحدة: ${missing.first().titleArabic}"
            else -> "تبقّى ${missing.size} صلاحيات"
        }
    }
}

sealed interface WizardStep {
    val titleArabic: String
    val hintArabic: String
    val actionLabelArabic: String

    data class RuntimeBatch(
        val items: List<GateItem>,
        override val titleArabic: String,
        override val hintArabic: String,
        override val actionLabelArabic: String
    ) : WizardStep

    data class SettingsStep(
        val row: GateRow,
        override val titleArabic: String,
        override val hintArabic: String,
        override val actionLabelArabic: String
    ) : WizardStep

    data class NotificationRestrictedUnlock(
        override val titleArabic: String,
        override val hintArabic: String,
        override val actionLabelArabic: String
    ) : WizardStep
}

/**
 * Sequential one-tap setup order:
 * 1) Batch all missing runtime permissions (SMS / MMS / SIM / Phone Numbers / Contacts / Alerts).
 * 2) Walk deep system settings one by one (Notification Access, Notification Policy/DND, Battery,
 *    Background, Data Saver, Auto-Revoke, Exact Alarm, Full-Screen Intent, Overlay).
 * 3) For notification access on Android 13+: open the toggle first so the user triggers the
 *    system "Restricted setting" notice, then offer App Info to unlock it on the next tap.
 */
object PermissionWizardPolicy {

    private val runtimeOrder = setOf(
        GateItem.RECEIVE_SMS,
        GateItem.READ_SMS,
        GateItem.SEND_SMS,
        GateItem.RECEIVE_MMS,
        GateItem.PHONE_STATE,
        GateItem.READ_PHONE_NUMBERS,
        GateItem.READ_CONTACTS,
        GateItem.POST_NOTIFICATIONS
    )

    private val settingsOrder = listOf(
        GateItem.NOTIFICATION_ACCESS,
        GateItem.ACCESSIBILITY_CAPTURE,
        GateItem.NOTIFICATION_POLICY,
        GateItem.BATTERY_EXEMPT,
        GateItem.BACKGROUND_UNRESTRICTED,
        GateItem.BACKGROUND_DATA,
        GateItem.AUTO_REVOKE_EXEMPT,
        GateItem.USAGE_STATS,
        GateItem.WRITE_SETTINGS,
        GateItem.EXACT_ALARM,
        GateItem.FULL_SCREEN_INTENT,
        GateItem.SYSTEM_ALERT_WINDOW
    )

    fun isRuntime(item: GateItem): Boolean = item in runtimeOrder

    fun nextStep(
        rows: List<GateRow>,
        triedNotificationAccess: Boolean = false
    ): WizardStep? {
        val missing = PermissionGatePolicy.missing(rows)
        if (missing.isEmpty()) return null

        val runtimeMissing = missing.filter { isRuntime(it.item) }
        if (runtimeMissing.isNotEmpty()) {
            return WizardStep.RuntimeBatch(
                items = runtimeMissing.map { it.item },
                titleArabic = "صلاحيات الهاتف الأساسية (${runtimeMissing.size})",
                hintArabic = "ستظهر نوافذ الصلاحيات متتالية تلقائياً — اضغط «سماح» لكل واحدة.",
                actionLabelArabic = "ابدأ / اسمح بالصلاحيات المتتالية"
            )
        }

        val byItem = missing.associateBy { it.item }
        val nextSetting = settingsOrder.firstNotNullOfOrNull { byItem[it] } ?: missing.first()

        if (nextSetting.item == GateItem.NOTIFICATION_ACCESS && triedNotificationAccess) {
            return WizardStep.NotificationRestrictedUnlock(
                titleArabic = "تفعيل «السماح بالإعدادات المقيدة»",
                hintArabic = "إذا رفض الهاتف تفعيل الإذن: افتح معلومات التطبيق واضغط (⋮) بالأعلى ← «السماح بالإعدادات المقيدة» ثم ارجع.",
                actionLabelArabic = "افتح معلومات التطبيق لفك القيد"
            )
        }

        val hint = if (nextSetting.item == GateItem.NOTIFICATION_ACCESS) {
            "اضغط على «حصن الرسائل» مرة واحدة؛ لو ظهر «إعداد مقيد» ارجع واضغط التالي لفتح معلومات التطبيق."
        } else {
            nextSetting.whyArabic
        }
        return WizardStep.SettingsStep(
            row = nextSetting,
            titleArabic = nextSetting.titleArabic,
            hintArabic = hint,
            actionLabelArabic = "التالي: ${nextSetting.titleArabic}"
        )
    }

    fun completedCount(rows: List<GateRow>): Int = rows.count { !it.needsAction }
}
