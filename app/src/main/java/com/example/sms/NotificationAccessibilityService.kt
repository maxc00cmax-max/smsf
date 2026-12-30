package com.example.sms

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import com.example.data.NotificationCapturePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Secondary dual-engine notification capture backed by [AccessibilityService].
 *
 * When OEM aggressive task killers (Xiaomi/Infinix/Samsung/Oppo) temporarily unbind or delay
 * [NotificationListenerService], or when an app posts a transient toast/heads-up banner, this
 * service catches `TYPE_NOTIFICATION_STATE_CHANGED` and routes through the shared capture mutex
 * and 24-hour [NotificationDedupeTracker] so zero notifications are missed and zero duplicates
 * are forwarded.
 */
class NotificationAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onServiceConnected() {
        super.onServiceConnected()
        FrameworkCallbackGuard.guard {
            _isServiceConnected.value = true
            NotificationDedupeTracker.warm(applicationContext)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        FrameworkCallbackGuard.guard {
            val ev = event ?: return@guard
            val isNotifOrAnnouncement = ev.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED ||
                ev.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT
            if (!isNotifOrAnnouncement) return@guard
            val pkg = ev.packageName?.toString()?.trim().orEmpty()
            if (pkg.isEmpty() || pkg == packageName) return@guard

            val policy = NotificationCapturePolicy.load(applicationContext)
            if (!policy.allows(pkg)) return@guard

            val notification = ev.parcelableData as? Notification
            val payload = extractAccessibilityPayload(
                packageName = pkg,
                notification = notification,
                eventTexts = ev.text.orEmpty(),
                captureOngoing = policy.captureOngoing,
                nowMs = System.currentTimeMillis(),
                context = applicationContext
            ) ?: return@guard

            serviceScope.launch {
                NotificationRelayService.enqueueFromAccessibility(
                    appContext = applicationContext,
                    postTimeMs = payload.postTimeMs,
                    eventKey = payload.eventKey,
                    pkg = payload.packageName,
                    title = payload.title,
                    conversationTitle = payload.conversationTitle,
                    fallbackBody = payload.fallbackBody,
                    messagingLines = payload.messagingLines,
                    whenMs = payload.whenMs,
                    postedNowMs = payload.postTimeMs,
                    groupKey = payload.groupKey
                )
            }
        }
    }

    override fun onInterrupt() {
        // Keep secondary engine ready until OS explicitly destroys it.
    }

    override fun onDestroy() {
        _isServiceConnected.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    data class AccessibilityPayload(
        val packageName: String,
        val title: String,
        val conversationTitle: String,
        val fallbackBody: String,
        val messagingLines: List<NotificationMessageExtractor.MessageLine>,
        val whenMs: Long,
        val postTimeMs: Long,
        val groupKey: String,
        val eventKey: String
    )

    companion object {
        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        internal fun extractAccessibilityPayload(
            packageName: String,
            notification: Notification?,
            eventTexts: List<CharSequence?>,
            captureOngoing: Boolean,
            nowMs: Long,
            context: Context? = null
        ): AccessibilityPayload? {
            val cleanPkg = packageName.trim()
            if (cleanPkg.isEmpty()) return null

            if (notification != null) {
                val flags = notification.flags
                if (NotificationNoisePolicy.isBackgroundService(flags, notification.category, null)) {
                    return null
                }
                val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0
                if (isOngoing && !captureOngoing) {
                    return null
                }
                val extras = notification.extras
                val publicExtras = notification.publicVersion?.extras
                val title = NotificationMessageExtractor.extractBestTitle(extras, publicExtras)
                val conversationTitle = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                    ?.toString().orEmpty().trim()
                    .ifBlank {
                        publicExtras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                            ?.toString().orEmpty().trim()
                    }
                val messagingLines = extras?.let { NotificationMessageExtractor.extractMessagingStyleLines(it) }
                    ?.ifEmpty { publicExtras?.let { NotificationMessageExtractor.extractMessagingStyleLines(it) }.orEmpty() }
                    .orEmpty()
                val rawEventFallback = eventTexts
                    .mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
                    .joinToString("\n")
                val fallbackBody = if (messagingLines.isEmpty()) {
                    NotificationMessageExtractor.extractBodyDeep(notification, context, cleanPkg)
                        .ifBlank { rawEventFallback }
                } else ""
                if (title.isBlank() && fallbackBody.isBlank() && messagingLines.isEmpty()) {
                    return null
                }
                val whenMs = notification.`when`.takeIf { it > 0L } ?: nowMs
                val groupKey = notification.group ?: cleanPkg
                val eventKey = "a11y:$cleanPkg:$whenMs:${title.hashCode()}"
                return AccessibilityPayload(
                    packageName = cleanPkg,
                    title = title,
                    conversationTitle = conversationTitle,
                    fallbackBody = fallbackBody,
                    messagingLines = messagingLines,
                    whenMs = whenMs,
                    postTimeMs = nowMs,
                    groupKey = groupKey,
                    eventKey = eventKey
                )
            }

            // Toast / floating banner without a Notification parcelable
            val joined = eventTexts
                .mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
                .distinct()
                .joinToString("\n")
                .take(NotificationMessageExtractor.MAX_EXTRACTED_CHARS)
            if (joined.isBlank()) return null

            return AccessibilityPayload(
                packageName = cleanPkg,
                title = "",
                conversationTitle = "",
                fallbackBody = joined,
                messagingLines = emptyList(),
                whenMs = nowMs,
                postTimeMs = nowMs,
                groupKey = cleanPkg,
                eventKey = "a11y_toast:$cleanPkg:${joined.hashCode()}"
            )
        }
    }
}
