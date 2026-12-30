package com.example.sms

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.HisnApplication
import com.example.data.LicenseSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Periodic 15-minute OS-persisted watchdog that ensures SmsForwardService stays alive
 * and drains any queued/retry-scheduled SMS dispatches if the OS terminated the process.
 */
class SmsWatchdogJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        FrameworkCallbackGuard.guard { runWatchdogPass(params) }
        return true
    }

    private fun runWatchdogPass(params: JobParameters?) {
        scope.launch {
            try {
                val app = applicationContext as? HisnApplication ?: return@launch
                val repo = app.securityRepository
                val expiryMessage = com.example.data.OfflineExpiryEnforcer(
                    edition = com.example.security.OfflineEditionStore(app.vault),
                    currentConfig = { repo.getForwardingConfig() },
                    saveConfig = { repo.saveForwardingConfig(it, com.example.data.SaveOrigin.INTERNAL) }
                ).enforce()
                if (expiryMessage != null) {
                    runCatching { AppHealthReporter.notifyPoolsOnce(applicationContext, expiryMessage) }
                }
                val license = repo.evaluateActiveLicense()
                val audit = repo.runSecurityAudit()
                val config = repo.getForwardingConfig()

                if (license is LicenseSessionState.ActiveUser &&
                    !audit.hasCriticalThreat &&
                    config.isForwardingEnabled
                ) {
                    KeepAliveAlarmReceiver.schedule(applicationContext)
                    val accessGranted = PermissionsHelper.getSnapshot(app).notificationAccessGranted
                    val listenerRequired = config.notificationForwardingEnabled && accessGranted
                    var listenerConnected = !listenerRequired || NotificationRelayService.isEffectivelyConnected()
                    if (!listenerConnected) {
                        listenerConnected = NotificationRelayService.ensureConnectedAndWait(
                            context = applicationContext,
                            maxWaitMs = 3_500L,
                            allowComponentReset = true
                        )
                    }
                    var serviceStarted = true
                    if (config.isReadyToForward) {
                        serviceStarted = SmsForwardService.startOrKick(applicationContext)
                        if (!serviceStarted) {
                            if (config.isSmsSourceReady) SmsInboxCatchUp.run(applicationContext, repo, config, app.database)
                            SmsDispatcher(applicationContext).drainQueue()
                        }
                    }
                    if (!serviceStarted || !listenerConnected || !config.isReadyToForward) {
                        runCatching { AppHealthReporter.notifyIfHealthChanged(applicationContext) }
                    }
                } else {
                    KeepAliveAlarmReceiver.cancel(applicationContext)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep JobService resilient
            } finally {
                jobFinished(params, false)
            }
        }
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val WATCHDOG_JOB_ID = 7741

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val existing = scheduler.allPendingJobs.any { it.id == WATCHDOG_JOB_ID }
            if (existing) return

            val job = JobInfo.Builder(
                WATCHDOG_JOB_ID,
                ComponentName(context, SmsWatchdogJobService::class.java)
            )
                .setPeriodic(15 * 60 * 1000L)
                .setPersisted(true)
                .build()

            runCatching { scheduler.schedule(job) }
        }

        fun cancel(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            runCatching { scheduler.cancel(WATCHDOG_JOB_ID) }
        }
    }
}
