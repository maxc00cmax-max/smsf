package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.example.data.AppDatabase
import com.example.data.SecurityRepository
import com.example.data.cloud.CloudRepository

class HisnApplication : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val securityRepository: SecurityRepository by lazy { SecurityRepository(this) }
    val cloudRepository: CloudRepository by lazy { CloudRepository(this, securityRepository) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return

            val serviceChannel = NotificationChannel(
                getString(R.string.notification_channel_id),
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(serviceChannel)

            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val alertChannel = NotificationChannel(
                getString(R.string.alert_channel_id),
                getString(R.string.alert_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.alert_channel_desc)
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 350L, 180L, 450L)
                enableLights(true)
                setSound(soundUri, audioAttr)
                setShowBadge(true)
            }
            manager.createNotificationChannel(alertChannel)
        }
    }
}
