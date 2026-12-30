package com.example.sms

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.security.KeystoreVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UrgentFailureAlert(
    val dispatchId: Long,
    val title: String,
    val reasonArabic: String,
    val targetPhone: String,
    val errorCode: Int,
    val isBalanceLikelyIssue: Boolean,
    val isSimTest: Boolean,
    val timestampMs: Long
)

enum class SimTestState {
    IDLE,
    SENDING,
    SENT_OK,
    DELIVERED_OK,
    FAILED
}

data class SimTestOutcome(
    val state: SimTestState = SimTestState.IDLE,
    val dispatchId: Long = -1L,
    val targetPhone: String = "",
    val messageArabic: String = "",
    val errorCode: Int = 0,
    val timestampMs: Long = 0L
)

object SmsFailureNotifier {

    const val SECTION_SIM_TEST = "__SIM_TEST__"

    private const val ALERT_NOTIFICATION_ID = 5509
    private const val KEY_ALERT_DISPATCH_ID = "alert_dispatch_id"
    private const val KEY_ALERT_TITLE = "alert_title"
    private const val KEY_ALERT_REASON = "alert_reason"
    private const val KEY_ALERT_TARGET = "alert_target"
    private const val KEY_ALERT_CODE = "alert_code"
    private const val KEY_ALERT_BALANCE = "alert_balance"
    private const val KEY_ALERT_IS_TEST = "alert_is_test"
    private const val KEY_ALERT_TS = "alert_ts"

    private val _urgentAlert = MutableStateFlow<UrgentFailureAlert?>(null)
    val urgentAlert: StateFlow<UrgentFailureAlert?> = _urgentAlert.asStateFlow()

    private val _simTestOutcome = MutableStateFlow(SimTestOutcome())
    val simTestOutcome: StateFlow<SimTestOutcome> = _simTestOutcome.asStateFlow()

    fun loadPersistedAlert(context: Context): UrgentFailureAlert? {
        val vault = KeystoreVault(context)
        val ts = vault.getLong(KEY_ALERT_TS, 0L)
        if (ts <= 0L) {
            _urgentAlert.value = null
            return null
        }
        val alert = UrgentFailureAlert(
            dispatchId = vault.getLong(KEY_ALERT_DISPATCH_ID, -1L),
            title = vault.getString(KEY_ALERT_TITLE).orEmpty(),
            reasonArabic = vault.getString(KEY_ALERT_REASON).orEmpty(),
            targetPhone = vault.getString(KEY_ALERT_TARGET).orEmpty(),
            errorCode = vault.getInt(KEY_ALERT_CODE, 0),
            isBalanceLikelyIssue = vault.getBoolean(KEY_ALERT_BALANCE, false),
            isSimTest = vault.getBoolean(KEY_ALERT_IS_TEST, false),
            timestampMs = ts
        )
        _urgentAlert.value = alert
        return alert
    }

    fun dismissAlert(context: Context) {
        clearPersistedAlert(context)
        val mgr = context.getSystemService(NotificationManager::class.java)
        mgr?.cancel(ALERT_NOTIFICATION_ID)
    }

    /**
     * Clears an active urgent alert and updates the same notification slot in-place so the phone
     * immediately reflects recovery offline without leaving stale red error alerts behind.
     */
    fun reportRecovery(context: Context, reasonArabic: String) {
        val vault = KeystoreVault(context)
        val hadActiveAlert = _urgentAlert.value != null || vault.getLong(KEY_ALERT_TS, 0L) > 0L
        if (!hadActiveAlert) return
        clearPersistedAlert(context)
        val safeReason = BotPoolCoordinator.sanitizeForUser(reasonArabic)
        postRecoveryNotification(context, safeReason)
    }

    private fun clearPersistedAlert(context: Context) {
        val vault = KeystoreVault(context)
        vault.remove(KEY_ALERT_TS)
        vault.remove(KEY_ALERT_DISPATCH_ID)
        vault.remove(KEY_ALERT_TITLE)
        vault.remove(KEY_ALERT_REASON)
        vault.remove(KEY_ALERT_TARGET)
        vault.remove(KEY_ALERT_CODE)
        vault.remove(KEY_ALERT_BALANCE)
        vault.remove(KEY_ALERT_IS_TEST)
        vault.flushWrites()
        _urgentAlert.value = null
    }

    fun updateSimTestState(outcome: SimTestOutcome) {
        _simTestOutcome.value = outcome
    }

    fun reportFailure(
        context: Context,
        dispatchId: Long,
        targetPhone: String,
        errorCode: Int,
        reasonArabic: String,
        isSimTest: Boolean
    ) {
        val likelyBalance = isLikelyBalanceOrPlanError(errorCode)
        val title = when {
            isSimTest && likelyBalance -> "فشل اختبار الشريحة: يُحتمل عدم وجود رصيد!"
            isSimTest -> "فشل اختبار الإرسال الفعلي"
            likelyBalance -> "تنبيه عاجل: تعذر إرسال SMS (تحقق من الرصيد)"
            else -> "فشل توجيه رسالة SMS"
        }

        val safeReason = BotPoolCoordinator.sanitizeForUser(reasonArabic)
        val safeTarget = BotPoolCoordinator.sanitizeForUser(targetPhone)
        val now = System.currentTimeMillis()
        val alert = UrgentFailureAlert(
            dispatchId = dispatchId,
            title = title,
            reasonArabic = safeReason,
            targetPhone = safeTarget,
            errorCode = errorCode,
            isBalanceLikelyIssue = likelyBalance,
            isSimTest = isSimTest,
            timestampMs = now
        )
        persistAlert(context, alert)
        _urgentAlert.value = alert

        if (isSimTest) {
            _simTestOutcome.value = SimTestOutcome(
                state = SimTestState.FAILED,
                dispatchId = dispatchId,
                targetPhone = targetPhone,
                messageArabic = reasonArabic,
                errorCode = errorCode,
                timestampMs = now
            )
        }

        postUrgentNotification(context, alert)
    }

    private fun persistAlert(context: Context, alert: UrgentFailureAlert) {
        val vault = KeystoreVault(context)
        vault.putLong(KEY_ALERT_DISPATCH_ID, alert.dispatchId)
        vault.putString(KEY_ALERT_TITLE, alert.title)
        vault.putString(KEY_ALERT_REASON, alert.reasonArabic)
        vault.putString(KEY_ALERT_TARGET, alert.targetPhone)
        vault.putInt(KEY_ALERT_CODE, alert.errorCode)
        vault.putBoolean(KEY_ALERT_BALANCE, alert.isBalanceLikelyIssue)
        vault.putBoolean(KEY_ALERT_IS_TEST, alert.isSimTest)
        vault.putLong(KEY_ALERT_TS, alert.timestampMs)
        vault.flushWrites()
    }

    private fun postUrgentNotification(context: Context, alert: UrgentFailureAlert) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            5509,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notification = NotificationCompat.Builder(context, context.getString(R.string.alert_channel_id))
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setContentTitle(alert.title)
            .setContentText("${alert.reasonArabic} (إلى: ${alert.targetPhone})")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("${alert.reasonArabic}\nالرقم المستهدف: ${alert.targetPhone}")
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_LIGHTS)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0L, 350L, 180L, 450L))
            .setAutoCancel(true)
            .setContentIntent(pendingOpen)
            .build()

        val mgr = context.getSystemService(NotificationManager::class.java)
        mgr?.notify(ALERT_NOTIFICATION_ID, notification)
    }

    private fun postRecoveryNotification(context: Context, reasonArabic: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            5509,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, context.getString(R.string.notification_channel_id))
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setContentTitle("✅ عادت الحالة الطبيعية")
            .setContentText(reasonArabic)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reasonArabic))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pendingOpen)
            .build()

        val mgr = context.getSystemService(NotificationManager::class.java)
        mgr?.notify(ALERT_NOTIFICATION_ID, notification)
    }

    fun isLikelyBalanceOrPlanError(code: Int): Boolean {
        return code == SmsManager.RESULT_ERROR_GENERIC_FAILURE ||
            code == SmsManager.RESULT_ERROR_LIMIT_EXCEEDED
    }

    fun mapCarrierErrorArabic(code: Int): String = ReasonText.clean(mapCarrierErrorRaw(code))

    private fun mapCarrierErrorRaw(code: Int): String {
        return when (code) {
            0 ->
                "الشبكة ما استلمتش الرسالة (رمز 0) — مفيش إشارة أو الشريحة مش متاحة لحظياً. هتتعاد المحاولة تلقائياً."
            SmsManager.RESULT_ERROR_GENERIC_FAILURE ->
                "رفضت الشبكة إرسال الرسالة: يرجى التحقق فوراً من وجود رصيد كافٍ أو باقة رسائل نشطة على الشريحة."
            SmsManager.RESULT_ERROR_NO_SERVICE ->
                "لا توجد تغطية شبكة على الشريحة حالياً؛ تأكد من وجود إشارة."
            SmsManager.RESULT_ERROR_RADIO_OFF ->
                "شبكة الهاتف مغلقة أو وضع الطيران مفعل؛ أطفئ وضع الطيران وشغّل الشريحة."
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED ->
                "تم تجاوز الحد المسموح للرسائل من شركة الاتصالات أو النظام."
            SmsManager.RESULT_ERROR_NULL_PDU ->
                "خطأ فني في تنسيق حزمة الرسالة (PDU)."
            android.app.Activity.RESULT_CANCELED ->
                "تم إلغاء إرسال الرسالة من الشبكة مؤقتاً؛ ستُعاد المحاولة تلقائياً."
            else ->
                "تعذر إرسال الرسالة عبر الشبكة (رمز الخطأ: $code) — تحقق من الرصيد والشبكة."
        }
    }
}
