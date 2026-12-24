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
    RECEIVE_SMS,
    READ_SMS,
    SEND_SMS,
    PHONE_STATE,
    POST_NOTIFICATIONS,
    BATTERY_EXEMPT,
    BACKGROUND_UNRESTRICTED,
    BACKGROUND_DATA,
    AUTO_REVOKE_EXEMPT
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
     * @param sdkInt the phone's API level, so POST_NOTIFICATIONS only appears where it exists. On
     * older phones the permission does not exist and asking for it would be a lie.
     */
    /** The first screen leaves optional source and outbound permissions to their settings. */
    fun startupRows(permissions: PermissionsSnapshot, sdkInt: Int, config: ForwardingConfig): List<GateRow> =
        rows(permissions, sdkInt).filter { row ->
            when (row.item) {
                GateItem.READ_SMS, GateItem.RECEIVE_SMS -> config.smsForwardingEnabled
                GateItem.NOTIFICATION_ACCESS, GateItem.SEND_SMS, GateItem.PHONE_STATE -> false
                GateItem.POST_NOTIFICATIONS,
                GateItem.BATTERY_EXEMPT,
                GateItem.BACKGROUND_UNRESTRICTED,
                GateItem.BACKGROUND_DATA,
                GateItem.AUTO_REVOKE_EXEMPT -> true
            }
        }

    fun allowsForwarding(config: ForwardingConfig, permissions: PermissionsSnapshot): Boolean =
        (!config.smsForwardingEnabled || (permissions.readSms && permissions.receiveSms)) &&
            (!config.notificationForwardingEnabled || permissions.notificationAccessGranted) &&
            (!config.needsSmsSendPermission || (permissions.sendSms && permissions.readPhoneState))

    fun rows(permissions: PermissionsSnapshot, sdkInt: Int): List<GateRow> {
        val rows = ArrayList<GateRow>(7)
        rows.add(
            GateRow(
                item = GateItem.NOTIFICATION_ACCESS,
                titleArabic = "الوصول إلى الإشعارات",
                whyArabic = "بدونها لا يقرأ التطبيق إشعارات التطبيقات الأخرى.",
                granted = permissions.notificationAccessGranted,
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
                item = GateItem.PHONE_STATE,
                titleArabic = "معلومات الشريحة",
                whyArabic = "لمعرفة الشريحة التي ستُرسل منها الرسائل.",
                granted = permissions.readPhoneState,
                required = true
            )
        )
        if (sdkInt >= 33) {
            rows.add(
                GateRow(
                    item = GateItem.POST_NOTIFICATIONS,
                    titleArabic = "إشعارات التطبيق",
                    whyArabic = "ليظهر إشعار الخدمة التي تعمل في الخلفية.",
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
