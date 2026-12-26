package com.example.sms

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Tells her on the phone when a message fails or is held - not only inside the app.
 *
 * The forwarding bot cannot report its own failure, so this path uses nothing the bot provides: no
 * network, no token, no diagnostics channel. It is one notification with a fixed id, replaced in
 * place, so a bad hour reads as one alert with a count rather than a stream of them. It has its own
 * channel so she controls its sound, and it opens the list of failed messages with their reasons.
 */
object FailureAlertNotifier {

    const val CHANNEL_ID = "hisn_delivery_failures"
    private const val CHANNEL_NAME = "تنبيهات فشل تسليم الرسائل"
    const val NOTIFICATION_ID = 5510

    const val EXTRA_OPEN_FAILURES = "com.example.extra.OPEN_FAILURES"

    fun titleArabic(count: Int): String = when {
        count <= 0 -> "رسالة لم تُسلّم"
        count == 1 -> "رسالة واحدة لم تُسلّم"
        else -> "$count رسائل لم تُسلّم"
    }

    fun bodyArabic(count: Int, reason: String): String = buildString {
        append(titleArabic(count))
        if (reason.isNotBlank()) append(" • ").append(reason)
    }

    /** Posts an arbitrary state line on the same channel and the same single alert. */
    fun postMessage(context: Context, title: String, body: String, nowMs: Long) {
        post(context, count = 0, reason = body, nowMs = nowMs, titleOverride = title)
    }

    /** Posts or updates the one alert. Safe with no network and with every bot switched off. */
    fun post(
        context: Context,
        count: Int,
        reason: String,
        nowMs: Long = System.currentTimeMillis(),
        titleOverride: String? = null
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "تنبيه لما رسالة تفشل أو تفضل مستنية"
                    enableVibration(true)
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                        null
                    )
                }
            )
        }
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_FAILURES, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = if (titleOverride == null) bodyArabic(count, reason) else reason
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setContentTitle(titleOverride ?: titleArabic(count))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_LIGHTS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setWhen(nowMs)
            .setContentIntent(pending)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    fun clear(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }
}
