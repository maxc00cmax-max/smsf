package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.HisnApplication
import com.example.data.LicenseSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootAndTimeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        FrameworkCallbackGuard.guard { onBootOrTimeCallback(context, intent) }
    }

    private fun onBootOrTimeCallback(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? HisnApplication ?: return@launch
                val repo = app.securityRepository

                when (action) {
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> {
                        repo.onSystemTimeChanged()
                    }

                    Intent.ACTION_BOOT_COMPLETED,
                    ACTION_QUICKBOOT_POWERON,
                    ACTION_HTC_QUICKBOOT,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    Intent.ACTION_USER_UNLOCKED -> {
                        val expiryMessage = com.example.data.OfflineExpiryEnforcer(
                            edition = com.example.security.OfflineEditionStore(app.vault),
                            currentConfig = { repo.getForwardingConfig() },
                            saveConfig = { repo.saveForwardingConfig(it, com.example.data.SaveOrigin.INTERNAL) }
                        ).enforce()
                        if (expiryMessage != null) {
                            runCatching { AppHealthReporter.notifyPoolsOnce(context, expiryMessage) }
                        }
                        val license = repo.evaluateActiveLicense()
                        val audit = repo.runSecurityAudit()
                        val config = repo.getForwardingConfig()
                        val canKeepAlive = license is LicenseSessionState.ActiveUser &&
                            !audit.hasCriticalThreat &&
                            config.isForwardingEnabled
                        if (canKeepAlive) {
                            SmsWatchdogJobService.schedule(context)
                            KeepAliveAlarmReceiver.schedule(context)
                            if (config.notificationForwardingEnabled &&
                                PermissionsHelper.getSnapshot(app).notificationAccessGranted
                            ) {
                                NotificationRelayService.rebindIfNeeded(context)
                            }
                            if (config.isSmsSourceReady && config.isDestinationReady) {
                                runCatching { SmsInboxCatchUp.run(context, repo, config, app.database) }
                            }
                        }
                        if (BootRearmPolicy.shouldRearm(
                                licenseActive = license is LicenseSessionState.ActiveUser,
                                criticalThreat = audit.hasCriticalThreat,
                                forwardingEnabled = config.isForwardingEnabled,
                                readyToForward = config.isReadyToForward
                            )
                        ) {
                            val started = SmsForwardService.startOrKick(context)
                            if (!started) {
                                runCatching { SmsDispatcher(context).drainQueue() }
                                runCatching { AppHealthReporter.notifyIfHealthChanged(context) }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep receiver resilient on unexpected OEM boot state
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
