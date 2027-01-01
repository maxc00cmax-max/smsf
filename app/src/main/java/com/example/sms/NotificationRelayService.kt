package com.example.sms

import com.example.core.TextCut
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.room.withTransaction
import com.example.HisnApplication
import com.example.data.DestinationKind
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.NotificationCapturePolicy
import com.example.data.SmsDispatchEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

data class CapturedNotificationPreview(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val body: String,
    val timestampMs: Long
)

class NotificationRelayService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val labelCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        // Warm-up reads and writes the ledger; nothing here may escape into the system's dispatch.
        FrameworkCallbackGuard.guard {
            _isListenerConnected.value = true
            live = this
            ListenerRecoveryPolicy.onConnected()
            EvidenceLedger.onListenerConnected(applicationContext)
            NotificationDedupeTracker.warm(applicationContext)
            runCatching {
                (applicationContext as? HisnApplication)?.securityRepository?.refreshNotificationCapturePolicy()
            }
            sweepActiveNotificationsAsync()
        }
    }

    override fun onListenerDisconnected() {
        _isListenerConnected.value = false
        live = null
        ListenerRecoveryPolicy.onDisconnectedOrFailed()
        EvidenceLedger.onListenerDisconnected(applicationContext)
        FrameworkCallbackGuard.guard {
            val app = applicationContext
            if (NotificationCapturePolicy.load(app).enabled &&
                PermissionsHelper.getSnapshot(app).notificationAccessGranted
            ) {
                rebindIfNeeded(app)
                KeepAliveAlarmReceiver.scheduleSoon(app, 8_000L)
            }
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        FrameworkCallbackGuard.guard {
            _isListenerConnected.value = true
            live = this
            ListenerRecoveryPolicy.onConnected()
            EvidenceLedger.onListenerCallback(applicationContext)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // A notification that cannot be read is one missed message, not a dead app that also stops
        // forwarding SMS. The rule lives in FrameworkCallbackGuard so it can be tested.
        FrameworkCallbackGuard.guard { onNotificationPostedSafely(sbn) }
    }

    private fun onNotificationPostedSafely(sbn: StatusBarNotification?) {
        _isListenerConnected.value = true
        live = this
        ListenerRecoveryPolicy.onConnected()
        EvidenceLedger.onListenerCallback(applicationContext)
        val item = sbn ?: return
        val pkg = item.packageName ?: return
        if (pkg == packageName) {
            // The one notification from this app that matters is the self test probe: the OS handing
            // it back here is the proof that the binding works. It is never queued or forwarded.
            SelfTestSignal.consume(
                item.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                item.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            )
            return
        }

        // Read nothing from an app the shop has not chosen, and nothing at all while notification
        // forwarding is off. This happens before any text is extracted, so an app that was not
        // chosen never has its notification read.
        val policy = NotificationCapturePolicy.load(applicationContext)
        if (!policy.allows(pkg)) {
            // Not read, by design: the shop has not chosen this app. It is still recorded, because a
            // silent drop is the one thing the capture log exists to prevent.
            recordDecision(item, pkg, "", CaptureOutcome.OUTSIDE_CAPTURE_POLICY, "")
            return
        }
        EvidenceLedger.onCaptureAllowed(applicationContext)

        val notification = item.notification ?: return
        val flags = notification.flags
        val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val now = System.currentTimeMillis()
        NotificationDedupeTracker.warm(applicationContext, now)
        val ranking = Ranking()
        val importance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && currentRanking?.getRanking(item.key, ranking) == true) {
            ranking.importance
        } else null
        if (NotificationNoisePolicy.isBackgroundService(flags, notification.category, importance)) {
            recordDecision(item, pkg, "", CaptureOutcome.BACKGROUND_SERVICE_SKIPPED, "")
            return
        }

        // Ongoing notifications are where banks and delivery apps post, so they are captured when
        // the shop asked for them and recorded as skipped when it did not.
        if (isOngoing && !policy.captureOngoing) {
            recordDecision(item, pkg, "", CaptureOutcome.ONGOING_SKIPPED, "التقاط الإشعارات المستمرة متوقف")
            return
        }

        val extras = notification.extras
        val publicExtras = notification.publicVersion?.extras
        val title = NotificationMessageExtractor.extractBestTitle(extras, publicExtras)
        val conversationTitle = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty().trim()
            .ifBlank { publicExtras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty().trim() }
        val messagingLines = extras?.let { NotificationMessageExtractor.extractMessagingStyleLines(it) }
            ?.ifEmpty { publicExtras?.let { NotificationMessageExtractor.extractMessagingStyleLines(it) }.orEmpty() }
            .orEmpty()
        val fallbackBody = if (messagingLines.isEmpty()) {
            NotificationMessageExtractor.extractBodyDeep(notification, applicationContext, pkg)
        } else ""
        val eventKey = item.key ?: "$pkg:${item.id}:${item.tag.orEmpty()}"
        val whenMs = notification.`when`

        // The notification carries the group key; StatusBarNotification has no Kotlin property for it.
        val groupKey = notification.group ?: pkg
        val groupPreviewText = fallbackBody.ifBlank { messagingLines.joinToString(" ") { it.text } }
        if (isGroupSummary) {
            if (NotificationGroupTracker.shouldSkipSummary(groupKey, groupPreviewText, now)) {
                recordDecision(item, pkg, title, CaptureOutcome.GROUP_SUMMARY_SKIPPED, "وصل محتوى المجموعة قبله")
                return
            }
        } else {
            val previewCombined = NotificationMatcher.extractNotificationText(title, groupPreviewText)
            if (previewCombined.isNotBlank()) {
                NotificationGroupTracker.noteChild(groupKey, now, groupPreviewText)
            }
        }

        serviceScope.launch {
            val insertedIds = captureMutex.withLock {
                captureToQueueLocked(
                    appContext = applicationContext,
                    postTimeMs = item.postTime,
                    eventKey = eventKey,
                    pkg = pkg,
                    title = title,
                    conversationTitle = conversationTitle,
                    fallbackBody = fallbackBody,
                    messagingLines = messagingLines,
                    whenMs = whenMs,
                    postedNowMs = now,
                    groupKey = groupKey,
                    sourceLabel = ""
                )
            }
            if (insertedIds.isNotEmpty()) {
                dispatchCapturedIds(applicationContext, insertedIds)
            }
        }
    }

    /** Big text, MessagingStyle messages, plain text, ticker, text lines, then summary/info/sub text. */
    private fun extractBody(extras: android.os.Bundle?): String =
        NotificationMessageExtractor.extractBody(extras)

    /**
     * Sweeps currently active (and API 26+ snoozed) notifications from the status bar so alerts
     * that landed during reboot, reconnect, or Doze are captured once through the dedupe gate.
     */
    fun sweepActiveNotificationsAsync(): Boolean {
        serviceScope.launch {
            FrameworkCallbackGuard.guard {
                val active = runCatching { activeNotifications?.toList() }.getOrNull().orEmpty()
                _activeNotificationCount.value = active.size
                val snoozed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching { snoozedNotifications?.toList() }.getOrNull().orEmpty()
                } else {
                    emptyList()
                }
                val combined = (active + snoozed).distinctBy { it.key ?: "${it.packageName}:${it.id}:${it.tag.orEmpty()}" }
                if (combined.isEmpty()) return@guard
                val policy = NotificationCapturePolicy.load(applicationContext)
                if (!policy.enabled) return@guard
                for (sbn in orderActiveNotifications(combined)) {
                    onNotificationPostedSafely(sbn)
                }
            }
        }
        return true
    }

    /**
     * Enqueues a captured notification under [captureMutex] without holding the lock across slow
     * HTTP network calls, so back-to-back notifications are never delayed or dropped.
     */
    private suspend fun captureToQueueLocked(
        appContext: Context,
        postTimeMs: Long,
        eventKey: String,
        pkg: String,
        title: String,
        conversationTitle: String,
        fallbackBody: String,
        messagingLines: List<NotificationMessageExtractor.MessageLine>,
        whenMs: Long,
        postedNowMs: Long,
        groupKey: String,
        sourceLabel: String
    ): List<Long> = enqueueExtractedLocked(
        appContext = appContext,
        postTimeMs = postTimeMs,
        eventKey = eventKey,
        pkg = pkg,
        title = title,
        conversationTitle = conversationTitle,
        fallbackBody = fallbackBody,
        messagingLines = messagingLines,
        whenMs = whenMs,
        postedNowMs = postedNowMs,
        groupKey = groupKey,
        sourceLabel = sourceLabel
    )

    /** Labels change only on install, so one lookup per app is enough even at notification rates. */
    private fun appLabel(pkg: String): String {
        labelCache[pkg]?.let { return it }
        val label = InstalledAppsHelper.resolveAppLabel(applicationContext, pkg)
        labelCache[pkg] = label
        return label
    }

    private fun recordDecision(
        item: StatusBarNotification,
        pkg: String,
        title: String,
        outcome: CaptureOutcome,
        detail: String
    ) {
        runCatching {
            NotificationCaptureLog.record(
                applicationContext,
                CaptureDecision(
                    packageName = pkg,
                    appLabel = appLabel(pkg),
                    title = title,
                    outcome = outcome,
                    detail = detail,
                    timestampMs = item.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
                )
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        FrameworkCallbackGuard.guard {
            _isListenerConnected.value = false
            if (live === this) live = null
            ListenerRecoveryPolicy.onDisconnectedOrFailed()
            EvidenceLedger.onListenerDisconnected(applicationContext)
            val app = applicationContext
            if (NotificationCapturePolicy.load(app).enabled &&
                PermissionsHelper.getSnapshot(app).notificationAccessGranted
            ) {
                rebindIfNeeded(app)
                KeepAliveAlarmReceiver.scheduleSoon(app, 8_000L)
            }
            serviceScope.cancel()
        }
        super.onDestroy()
    }

    companion object {
        /** The bound service instance, so a live binding can be asked a question only it can answer. */
        @Volatile
        private var live: NotificationRelayService? = null

        fun liveService(): NotificationRelayService? = live

        /** The first pass is immediate; the rest give the provider row time to land. */
        /**
         * One check, no waiting.
         *
         * The recheck existed to collapse an SMS that was also seen as a notification. The send-time
         * guard now does that on the text itself, so waiting up to 3.2 seconds inside the capture -
         * which delayed every notification from the Messages app - buys nothing.
         */
        private const val MIRROR_ATTEMPTS = 1
        private val captureMutex = Mutex()

        private val _isListenerConnected = MutableStateFlow(false)
        val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

        private val _activeNotificationCount = MutableStateFlow(0)
        val activeNotificationCount: StateFlow<Int> = _activeNotificationCount.asStateFlow()

        private val _recentPreviews = MutableStateFlow<List<CapturedNotificationPreview>>(emptyList())
        val recentPreviews: StateFlow<List<CapturedNotificationPreview>> = _recentPreviews.asStateFlow()

        /** Processes non-summary children first, oldest to newest, then group summaries. */
        internal fun orderActiveNotifications(items: List<StatusBarNotification>): List<StatusBarNotification> =
            items.sortedWith(
                compareBy<StatusBarNotification>(
                    { ((it.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY) != 0 },
                    { it.postTime }
                )
            )

        private val recoveryInFlight = AtomicBoolean(false)

        fun sweepIfConnected(): Boolean = live?.sweepActiveNotificationsAsync() ?: false

        /**
         * Probes the live service binder so callers never trust a stale boolean after an OS kill,
         * upgrade, or silent binder drop. Reconciles [_isListenerConnected] to match truth.
         */
        fun isEffectivelyConnected(): Boolean {
            val current = live ?: run {
                if (_isListenerConnected.value) _isListenerConnected.value = false
                return false
            }
            val answered = runCatching { current.activeNotifications }.isSuccess
            return if (answered) {
                if (!_isListenerConnected.value) _isListenerConnected.value = true
                ListenerRecoveryPolicy.onConnected()
                true
            } else {
                _isListenerConnected.value = false
                if (live === current) live = null
                ListenerRecoveryPolicy.onDisconnectedOrFailed()
                false
            }
        }

        private fun toggleComponentToRebind(context: Context, component: ComponentName) {
            val app = context.applicationContext
            val pm = app.packageManager
            runCatching {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            runCatching {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { requestRebind(component) }
            }
        }

        fun rebindIfNeeded(
            context: Context,
            force: Boolean = false,
            allowComponentReset: Boolean = true
        ) {
            val app = context.applicationContext
            val accessGranted = PermissionsHelper.getSnapshot(app).notificationAccessGranted
            val connected = isEffectivelyConnected()
            val action = ListenerRecoveryPolicy.decideAndRecord(
                accessGranted = accessGranted,
                connected = connected,
                force = force,
                allowComponentReset = allowComponentReset
            )
            if (action == ListenerRecoveryPolicy.RecoveryAction.NONE) return
            val component = ComponentName(app, NotificationRelayService::class.java)
            when (action) {
                ListenerRecoveryPolicy.RecoveryAction.REQUEST_REBIND -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        runCatching { requestRebind(component) }
                    }
                }
                ListenerRecoveryPolicy.RecoveryAction.COMPONENT_TOGGLE_RESET -> {
                    toggleComponentToRebind(app, component)
                }
                ListenerRecoveryPolicy.RecoveryAction.NONE -> Unit
            }
        }

        /**
         * Actively attempts to restore a live listener binding and waits briefly for Android's
         * async [onListenerConnected] callback. Escalates once to a safe component toggle reset
         * when [requestRebind] alone fails and the reset cooldown has elapsed.
         */
        suspend fun ensureConnectedAndWait(
            context: Context,
            maxWaitMs: Long = ListenerRecoveryPolicy.DEFAULT_REBIND_WAIT_MS,
            allowComponentReset: Boolean = true
        ): Boolean {
            if (isEffectivelyConnected()) return true
            val app = context.applicationContext
            if (!PermissionsHelper.getSnapshot(app).notificationAccessGranted) return false

            if (!recoveryInFlight.compareAndSet(false, true)) {
                val deadline = System.currentTimeMillis() + maxWaitMs.coerceAtLeast(500L)
                while (System.currentTimeMillis() < deadline) {
                    if (isEffectivelyConnected()) return true
                    delay(200L)
                }
                return isEffectivelyConnected()
            }

            try {
                val component = ComponentName(app, NotificationRelayService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching { requestRebind(component) }
                }
                val firstWaitMs = (maxWaitMs * 6L / 10L).coerceAtLeast(1_500L)
                val firstDeadline = System.currentTimeMillis() + firstWaitMs
                while (System.currentTimeMillis() < firstDeadline) {
                    if (isEffectivelyConnected()) return true
                    delay(200L)
                }

                if (allowComponentReset && ListenerRecoveryPolicy.canComponentResetNow()) {
                    ListenerRecoveryPolicy.markComponentResetNow()
                    toggleComponentToRebind(app, component)
                    val secondWaitMs = (maxWaitMs - firstWaitMs).coerceAtLeast(1_800L)
                    val secondDeadline = System.currentTimeMillis() + secondWaitMs
                    while (System.currentTimeMillis() < secondDeadline) {
                        if (isEffectivelyConnected()) return true
                        delay(200L)
                    }
                }

                val connected = isEffectivelyConnected()
                if (!connected) {
                    ListenerRecoveryPolicy.onDisconnectedOrFailed()
                }
                return connected
            } finally {
                recoveryInFlight.set(false)
            }
        }

        private fun recordRecentPreview(preview: CapturedNotificationPreview) {
            val current = _recentPreviews.value
            val updated = (listOf(preview) + current.filterNot {
                it.packageName == preview.packageName && it.title == preview.title && it.body == preview.body
            }).take(8)
            _recentPreviews.value = updated
        }

        /**
         * Keeps a captured notification that nothing could receive, with its full text and its
         * place in the order, as a held row. The release matrix owns the way out: saving a
         * destination fires CONFIG_SAVED and the row goes back to the queue on its own.
         */
        private suspend fun holdCapture(
            context: Context,
            postTimeMs: Long,
            pkg: String,
            title: String,
            body: String,
            appLabel: String,
            dedupeHash: String,
            reason: String
        ) {
            runCatching {
                val app = context as? HisnApplication ?: return
                val dao = app.database.smsDispatchDao()
                val now = System.currentTimeMillis()
                if (dao.countRecentWithHash(dedupeHash, "", now - NotificationDedupeTracker.SAME_CONTENT_WINDOW_MS) > 0) return
                val reasonWithPkg = if (pkg.isNotBlank()) "$reason:$pkg" else reason
                dao.insert(
                    SmsDispatchEntity(
                        originalSender = appLabel.ifBlank { pkg },
                        matchedSection = appLabel.ifBlank { pkg },
                        messageBody = body,
                        targetPhone = "",
                        subscriptionId = -1,
                        dedupeHash = dedupeHash,
                        destinationId = "",
                        destinationLabel = "",
                        channel = "",
                        status = DispatchStatus.FAILED,
                        errorReason = reasonWithPkg,
                        createdAtMs = postTimeMs.takeIf { it > 0L } ?: now,
                        updatedAtMs = now
                    )
                )
                EvidenceLedger.onCaptureAllowed(context)
            }
        }

        private fun resolveLabelFor(context: Context, pkg: String): String =
            InstalledAppsHelper.resolveAppLabel(context, pkg)

        private fun recordDecisionFor(
            context: Context,
            postTimeMs: Long,
            pkg: String,
            title: String,
            outcome: CaptureOutcome,
            detail: String,
            body: String = ""
        ) {
            runCatching {
                NotificationCaptureLog.record(
                    context,
                    CaptureDecision(
                        packageName = pkg,
                        appLabel = resolveLabelFor(context, pkg),
                        title = title,
                        outcome = outcome,
                        detail = detail,
                        timestampMs = postTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        body = TextCut.at(body.trim(), 300)
                    )
                )
            }
        }

        @Suppress("LongMethod")
        internal suspend fun enqueueExtractedLocked(
            appContext: Context,
            postTimeMs: Long,
            eventKey: String,
            pkg: String,
            title: String,
            conversationTitle: String,
            fallbackBody: String,
            messagingLines: List<NotificationMessageExtractor.MessageLine>,
            whenMs: Long,
            postedNowMs: Long,
            groupKey: String,
            sourceLabel: String
        ): List<Long> {
            val powerMgr = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            val wakeLock = powerMgr?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hisn:notif_capture_wl")
            runCatching { wakeLock?.acquire(10_000L) }
            try {
                val app = appContext as? HisnApplication ?: return emptyList()
                NotificationDedupeTracker.warm(app, postedNowMs)

                // The delta is compared per conversation, not per engine key: the two capture
                // engines key the same post differently, and a shared conversation key is what
                // stops the accessibility engine re-sending lines the listener already sent.
                val conversationKey =
                    NotificationDedupeTracker.conversationKey(pkg, title, conversationTitle)
                val body = if (messagingLines.isNotEmpty()) {
                    val deltaLines = NotificationDedupeTracker.extractNewMessagingLines(conversationKey, messagingLines, postedNowMs)
                    if (deltaLines.isEmpty()) {
                        recordDecisionFor(appContext, postTimeMs, pkg, title, CaptureOutcome.DUPLICATE_RECENT, "لا توجد رسائل جديدة في المحادثة")
                        return emptyList()
                    }
                    NotificationMessageExtractor.formatMessageLines(deltaLines)
                } else {
                    fallbackBody
                }
                val combined = NotificationMatcher.extractNotificationText(title, body)
                if (combined.isBlank()) {
                    recordDecisionFor(appContext, postTimeMs, pkg, title, CaptureOutcome.NO_TEXT, "لا عنوان ولا نص في الإشعار")
                    return emptyList()
                }

                val preHash = com.example.data.DispatchIdentity.notificationKey(
                    packageName = pkg,
                    label = title,
                    body = combined
                )
                if (NotificationDedupeTracker.isDuplicate(eventKey, pkg, preHash, whenMs, postedNowMs)) {
                    recordDecisionFor(appContext, postTimeMs, pkg, title, CaptureOutcome.DUPLICATE_RECENT, "تم تجاهل إشعار مكرر")
                    return emptyList()
                }

                val securityRepo = app.securityRepository
                val dispatchDao = app.database.smsDispatchDao()

                val license = securityRepo.evaluateActiveLicense()
                if (license !is LicenseSessionState.ActiveUser) {
                    recordDecisionFor(appContext, postTimeMs, pkg, title, CaptureOutcome.LICENSE_INACTIVE, "")
                    return emptyList()
                }

                val audit = securityRepo.runSecurityAudit()
                if (audit.hasCriticalThreat) {
                    recordDecisionFor(appContext, postTimeMs, pkg, title, CaptureOutcome.SECURITY_BLOCKED, "")
                    return emptyList()
                }

                val appLabel = resolveLabelFor(appContext, pkg)
                recordRecentPreview(
                    CapturedNotificationPreview(
                        packageName = pkg,
                        appLabel = appLabel,
                        title = title,
                        body = body,
                        timestampMs = postTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                )

                val config = securityRepo.getForwardingConfig()
                val blocked = when {
                    !config.isForwardingEnabled -> CaptureOutcome.SOURCE_OFF
                    !config.notificationForwardingEnabled -> CaptureOutcome.SOURCE_OFF
                    !config.notificationRuleVerified -> CaptureOutcome.RULE_NOT_VERIFIED
                    else -> null
                }
                if (blocked != null) {
                    recordDecisionFor(appContext, postTimeMs, pkg, title, blocked, "")
                    return emptyList()
                }
                val appLabelEarly = appLabel
                if (!config.isDestinationReady) {
                    holdCapture(appContext, postTimeMs, pkg, title, combined, appLabelEarly, preHash, "no_destination")
                    recordDecisionFor(
                        appContext, postTimeMs, pkg, title,
                        CaptureOutcome.DESTINATION_NOT_READY, "no_destination", combined
                    )
                    return emptyList()
                }

                val targets = InboundQueueWriter.targetsFor(config)
                if (targets.isEmpty()) {
                    // Nothing could receive it: that is a hold, not a refusal. The text is kept and
                    // released by CONFIG_SAVED the moment a destination is ready.
                    holdCapture(appContext, postTimeMs, pkg, title, combined, appLabel, preHash, "no_destination")
                    recordDecisionFor(
                        appContext, postTimeMs, pkg, title,
                        CaptureOutcome.DESTINATION_NOT_READY, "no_destination", combined
                    )
                    return emptyList()
                }
                if (targets.all { !it.acceptNotifications }) {
                    holdCapture(appContext, postTimeMs, pkg, title, combined, appLabel, preHash, "destination_muted")
                    recordDecisionFor(
                        appContext, postTimeMs, pkg, title,
                        CaptureOutcome.DESTINATION_MUTED, "destination_muted", combined
                    )
                    return emptyList()
                }
                val matchingTargets = targets.filter { destination ->
                    BotRoutingPolicy.allowsNotification(destination, config, pkg, title, body)
                }
                if (matchingTargets.isEmpty()) {
                    // The only real refusal: the shop's own filter. The line names the destination
                    // that refused and what its filter actually allows, so there is something to go
                    // and fix. Its text is logged and nothing is deleted.
                    holdCapture(appContext, postTimeMs, pkg, title, combined, appLabel, preHash, "no_matching_destination")
                    val refusals = targets.joinToString(" | ") { destination ->
                        val why = BotRoutingPolicy.refusalReason(destination, config, pkg, title, body)
                            ?: "مسموح"
                        "${destination.displayLabel()}: $why"
                    }
                    recordDecisionFor(
                        appContext, postTimeMs, pkg, title,
                        CaptureOutcome.NOT_MATCHED, refusals, combined
                    )
                    return emptyList()
                }

                val now = System.currentTimeMillis()
                val mirroredFor = matchingSmsDestinationsFor(app, config, postTimeMs, pkg, title, body, now)
                val isSmsApp = runCatching { Telephony.Sms.getDefaultSmsPackage(app) == pkg }.getOrDefault(false)
                val boxName = NotificationMessageExtractor.resolveBoxName(
                    conversationTitle = conversationTitle,
                    title = title,
                    messagingLines = messagingLines,
                    appLabel = appLabel
                )
                val senderLabel = NotificationMessageExtractor.formatSenderLabel(
                    appLabel = appLabel,
                    boxName = boxName,
                    isSmsAppNotification = isSmsApp
                )
                val dedupeHash = preHash
                var enqueuedAny = false
                var repeatNotification = false
                val pooledTargets = TelegramDestinationDispatch.collapseByChatPool(matchingTargets)
                val insertedIds = ArrayList<Long>(pooledTargets.size)
                app.database.withTransaction {
                    for (destination in pooledTargets) {
                        val memberIds = TelegramDestinationDispatch.poolMemberIds(destination, config.destinations)
                        if (memberIds.any { it in mirroredFor }) continue
                        if (memberIds.any { memberId ->
                                dispatchDao.countRecentWithHash(
                                    dedupeHash,
                                    memberId,
                                    now - NotificationDedupeTracker.SAME_CONTENT_WINDOW_MS
                                ) > 0
                            }
                        ) {
                            repeatNotification = true
                            continue
                        }
                        val newId = dispatchDao.insert(
                            SmsDispatchEntity(
                                originalSender = senderLabel,
                                matchedSection = appLabel,
                                messageBody = TextCut.at(combined, NotificationMessageExtractor.MAX_EXTRACTED_CHARS),
                                targetPhone = destination.phone,
                                subscriptionId = -1,
                                sendSubscriptionId = config.preferredSubscriptionId,
                                dedupeHash = dedupeHash,
                                destinationId = destination.id,
                                destinationLabel = destination.displayLabel(),
                                channel = if (destination.kind == DestinationKind.SMS) "SMS" else "TELEGRAM",
                                status = DispatchStatus.PENDING,
                                createdAtMs = now,
                                updatedAtMs = now
                            )
                        )
                        if (newId > 0L) insertedIds.add(newId)
                        enqueuedAny = true
                    }
                }
                if (!enqueuedAny) {
                    if (messagingLines.isNotEmpty()) {
                        NotificationDedupeTracker.recordMessagingLines(conversationKey, messagingLines, now, app)
                    }
                    val reason = if (mirroredFor.isNotEmpty() && !repeatNotification) {
                        CaptureOutcome.DUPLICATE_OF_SMS
                    } else {
                        CaptureOutcome.DUPLICATE_RECENT
                    }
                    recordDecisionFor(appContext, postTimeMs, pkg, title, reason, "")
                    return emptyList()
                }

                NotificationDedupeTracker.recordForwarded(eventKey, pkg, dedupeHash, whenMs, now, app)
                if (messagingLines.isNotEmpty()) {
                    NotificationDedupeTracker.recordMessagingLines(conversationKey, messagingLines, now, app)
                }
                val baseDetail = when {
                    mirroredFor.isNotEmpty() -> "مكرر من رسالة SMS لبعض الوجهات"
                    boxName.isNotEmpty() && isSmsApp -> "$appLabel • صندوق: $boxName"
                    boxName.isNotEmpty() -> "$appLabel • $boxName"
                    else -> appLabel
                }
                val detail = if (sourceLabel.isNotBlank()) "$baseDetail ($sourceLabel)" else baseDetail
                NotificationGroupTracker.noteChild(groupKey, postedNowMs, combined)
                recordDecisionFor(appContext, postTimeMs, pkg, title, CaptureOutcome.FORWARDED, detail)
                EvidenceLedger.onCaptureQueued(appContext, pkg, appLabel)
                ScreenWake.wake(appContext)
                return insertedIds
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                recordDecisionFor(
                    appContext,
                    postTimeMs,
                    pkg,
                    title,
                    CaptureOutcome.CAPTURE_ERROR,
                    t.javaClass.simpleName.ifBlank { "error" }
                )
                return emptyList()
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
            }
        }

        private suspend fun matchingSmsDestinationsFor(
            app: HisnApplication,
            config: ForwardingConfig,
            postTimeMs: Long,
            pkg: String,
            title: String,
            body: String,
            now: Long
        ): Set<String> {
            if (!SmsMirrorPolicy.canMirror(
                    config.isSmsSourceReady,
                    PermissionsHelper.hasSmsReadPermission(app),
                    Telephony.Sms.getDefaultSmsPackage(app) == pkg
                )
            ) {
                return emptySet()
            }
            val postedAt = postTimeMs.takeIf { it > 0L } ?: now
            val dao = app.database.smsDispatchDao()
            val destinationIds = InboundQueueWriter.targetsFor(config).map { it.id }
            repeat(MIRROR_ATTEMPTS) { attempt ->
                if (attempt > 0) return@repeat
                val identities = SmsInboxCatchUp.matchingNotificationIdentities(app, postedAt, title, body)
                if (identities.isEmpty()) return@repeat
                val written = SmsInboxCatchUp.run(app, app.securityRepository, config, app.database)
                if (written > 0 && !SmsForwardService.startOrKick(app)) SmsWatchdogJobService.schedule(app)
                val mirrored = SmsMirrorPolicy.mirroredDestinations(
                    SmsMirrorPolicy.Context(
                        smsSourceReady = config.isSmsSourceReady,
                        hasSmsReadPermission = true,
                        isDefaultSmsPackage = true,
                        identities = identities,
                        destinationIds = destinationIds
                    )
                ) { identity, destinationId ->
                    dao.countRecentWithHash(
                        identity,
                        destinationId,
                        now - com.example.data.DispatchIdentity.WINDOW_MS
                    ) > 0
                }
                if (mirrored.isNotEmpty()) return mirrored
            }
            return emptySet()
        }

        internal suspend fun dispatchCapturedIds(appContext: Context, insertedIds: List<Long>) {
            val powerMgr = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            val wakeLock = powerMgr?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hisn:notif_dispatch_wl")
            runCatching { wakeLock?.acquire(25_000L) }
            try {
                val dispatcher = SmsDispatcher(appContext)
                for (id in insertedIds) {
                    runCatching { dispatcher.sendSingleDispatchNow(id) }
                }
                SmsWatchdogJobService.schedule(appContext)
                SmsForwardService.startOrKick(appContext)
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
            }
        }

        suspend fun enqueueFromAccessibility(
            appContext: Context,
            postTimeMs: Long,
            eventKey: String,
            pkg: String,
            title: String,
            conversationTitle: String,
            fallbackBody: String,
            messagingLines: List<NotificationMessageExtractor.MessageLine>,
            whenMs: Long,
            postedNowMs: Long,
            groupKey: String
        ) {
            val insertedIds = captureMutex.withLock {
                enqueueExtractedLocked(
                    appContext = appContext,
                    postTimeMs = postTimeMs,
                    eventKey = eventKey,
                    pkg = pkg,
                    title = title,
                    conversationTitle = conversationTitle,
                    fallbackBody = fallbackBody,
                    messagingLines = messagingLines,
                    whenMs = whenMs,
                    postedNowMs = postedNowMs,
                    groupKey = groupKey,
                    sourceLabel = "التقاط احتياطي"
                )
            }
            if (insertedIds.isNotEmpty()) {
                dispatchCapturedIds(appContext, insertedIds)
            }
        }
    }
}
