package com.example.sms

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.HisnApplication
import com.example.data.DispatchStatus
import com.example.data.LicenseSessionState
import com.example.data.NotificationCapturePolicy
import com.example.data.SmsDispatchEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CapturedNotificationPreview(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val body: String,
    val timestampMs: Long
)

class NotificationRelayService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isListenerConnected.value = true
    }

    override fun onListenerDisconnected() {
        _isListenerConnected.value = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        val pkg = item.packageName ?: return
        if (pkg == packageName) return

        // Read nothing from an app the shop has not chosen, and nothing at all while notification
        // forwarding is off. This used to happen after the title and body were already extracted,
        // which meant every app's notification text was read and kept on the dashboard whether or
        // not the shop had selected it.
        if (!NotificationCapturePolicy.load(applicationContext).allows(pkg)) return

        val notification = item.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
        val plainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
            ?.joinToString("\n")
            .orEmpty()
        val body = bigText.ifBlank { plainText }.ifBlank { textLines }
        val combined = NotificationMatcher.extractNotificationText(title, body)
        if (combined.isBlank()) return

        serviceScope.launch {
            try {
                val app = applicationContext as? HisnApplication ?: return@launch
                val securityRepo = app.securityRepository
                val dispatchDao = app.database.smsDispatchDao()

                val license = securityRepo.evaluateActiveLicense()
                if (license !is LicenseSessionState.ActiveUser) return@launch

                val audit = securityRepo.runSecurityAudit()
                if (audit.hasCriticalThreat) return@launch

                val appLabel = InstalledAppsHelper.resolveAppLabel(applicationContext, pkg)
                recordRecentPreview(
                    CapturedNotificationPreview(
                        packageName = pkg,
                        appLabel = appLabel,
                        title = title,
                        body = body,
                        timestampMs = item.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                )

                val config = securityRepo.getForwardingConfig()
                if (!config.isForwardingEnabled ||
                    !config.notificationForwardingEnabled ||
                    !config.notificationRuleVerified ||
                    !config.isDestinationReady
                ) {
                    return@launch
                }

                val matched = NotificationMatcher.matches(
                    selectedPackages = config.notificationPackages,
                    mode = config.notificationFormatMode,
                    pattern = config.notificationPattern,
                    packageName = pkg,
                    title = title,
                    body = body
                )
                if (!matched) return@launch

                val now = System.currentTimeMillis()
                val dedupeHash = SectionMatcher.computeDedupeHash("NOTIF:$pkg", combined)
                var enqueuedAny = false
                for (channel in config.channelSelection.enabledChannels()) {
                    if (dispatchDao.countRecentWithHash(dedupeHash, channel, now - 30_000L) > 0) continue
                    dispatchDao.insert(
                        SmsDispatchEntity(
                            originalSender = "إشعار: $appLabel",
                            matchedSection = appLabel,
                            messageBody = combined.take(1200),
                            targetPhone = config.targetPhoneNumber,
                            subscriptionId = config.preferredSubscriptionId,
                            dedupeHash = dedupeHash,
                            channel = channel,
                            status = DispatchStatus.PENDING,
                            createdAtMs = now,
                            updatedAtMs = now
                        )
                    )
                    enqueuedAny = true
                }
                if (!enqueuedAny) return@launch

                val startedFgs = SmsForwardService.startOrKick(applicationContext)
                if (!startedFgs) {
                    SmsDispatcher(applicationContext).drainQueue()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep NotificationListenerService resilient on unexpected OEM payload quirks
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        _isListenerConnected.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private val _isListenerConnected = MutableStateFlow(false)
        val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

        private val _recentPreviews = MutableStateFlow<List<CapturedNotificationPreview>>(emptyList())
        val recentPreviews: StateFlow<List<CapturedNotificationPreview>> = _recentPreviews.asStateFlow()

        private fun recordRecentPreview(preview: CapturedNotificationPreview) {
            val current = _recentPreviews.value
            val updated = (listOf(preview) + current.filterNot {
                it.packageName == preview.packageName && it.title == preview.title && it.body == preview.body
            }).take(8)
            _recentPreviews.value = updated
        }
    }
}
