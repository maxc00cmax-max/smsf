package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.HisnApplication
import com.example.data.LicenseSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootAndTimeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as HisnApplication
                val repo = app.securityRepository

                when (action) {
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> {
                        repo.onSystemTimeChanged()
                    }

                    Intent.ACTION_BOOT_COMPLETED,
                    ACTION_QUICKBOOT_POWERON,
                    ACTION_HTC_QUICKBOOT,
                    Intent.ACTION_MY_PACKAGE_REPLACED -> {
                        val license = repo.evaluateActiveLicense()
                        val config = repo.getForwardingConfig()
                        if (license is LicenseSessionState.ActiveUser &&
                            config.isForwardingEnabled &&
                            config.isReadyToForward
                        ) {
                            SmsWatchdogJobService.schedule(context)
                            SmsForwardService.startOrKick(context)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
