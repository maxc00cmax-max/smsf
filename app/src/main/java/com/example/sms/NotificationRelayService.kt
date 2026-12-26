package com.example.sms

import com.example.core.TextCut
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
            EvidenceLedger.onListenerConnected(applicationContext)
            NotificationDedupeTracker.warm(applicationContext)
        }
    }

    override fun onListenerDisconnected() {
        _isListenerConnected.value = false
        live = null
        EvidenceLedger.onListenerDisconnected(applicationContext)
        rebindIfNeeded(applicationContext)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // A notification that cannot be read is one missed message, not a dead app that also stops
        // forwarding SMS. The rule lives in FrameworkCallbackGuard so it can be tested.
        FrameworkCallbackGuard.guard { onNotificationPostedSafely(sbn) }
    }

    private fun onNotificationPostedSafely(sbn: StatusBarNotification?) {
        _isListenerConnected.value = true
        live = this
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
        if (!policy.allows(pkg)) return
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
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
            .ifBlank { publicExtras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim() }
        val conversationTitle = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty().trim()
            .ifBlank { publicExtras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty().trim() }
        val messagingLines = extras?.let { NotificationMessageExtractor.extractMessagingStyleLines(it) }.orEmpty()
        val fallbackBody = if (messagingLines.isEmpty()) {
            extractBody(extras).ifBlank { extractBody(publicExtras) }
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
            NotificationGroupTracker.noteChild(groupKey, now, groupPreviewText)
        }

        serviceScope.launch {
            handleCaptured(
                item = item,
                eventKey = eventKey,
                pkg = pkg,
                title = title,
                conversationTitle = conversationTitle,
                fallbackBody = fallbackBody,
                messagingLines = messagingLines,
                whenMs = whenMs,
                postedNowMs = now,
                groupKey = groupKey,
                isGroupSummary = isGroupSummary
            )
        }
    }

    /** Big text, MessagingStyle messages, plain text, text lines, then sub text. */
    private fun extractBody(extras: android.os.Bundle?): String =
        NotificationMessageExtractor.extractBody(extras)

    /**
     * Everything after the text is in hand, off the listener thread. Every exit records why, so a
     * notification that did not go out is visible in the app instead of vanishing.
     */
    @Suppress("LongMethod")
    private suspend fun handleCaptured(
        item: StatusBarNotification,
        eventKey: String,
        pkg: String,
        title: String,
        conversationTitle: String,
        fallbackBody: String,
        messagingLines: List<NotificationMessageExtractor.MessageLine>,
        whenMs: Long,
        postedNowMs: Long,
        groupKey: String,
        isGroupSummary: Boolean
    ) = captureMutex.withLock {
        val powerMgr = applicationContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val wakeLock = powerMgr?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hisn:notif_capture_wl")
        runCatching { wakeLock?.acquire(20_000L) }
        try {
            val app = applicationContext as? HisnApplication ?: return@withLock
            NotificationDedupeTracker.warm(app, postedNowMs)

            // Resolve MessagingStyle delta INSIDE captureMutex so parallel updates cannot race.
            val body = if (messagingLines.isNotEmpty()) {
                val deltaLines = NotificationDedupeTracker.extractNewMessagingLines(eventKey, messagingLines, postedNowMs)
                if (deltaLines.isEmpty()) {
                    recordDecision(item, pkg, title, CaptureOutcome.DUPLICATE_RECENT, "لا توجد رسائل جديدة في المحادثة")
                    return@withLock
                }
                NotificationMessageExtractor.formatMessageLines(deltaLines)
            } else {
                fallbackBody
            }
            val combined = NotificationMatcher.extractNotificationText(title, body)
            if (combined.isBlank()) {
                recordDecision(item, pkg, title, CaptureOutcome.NO_TEXT, "لا عنوان ولا نص في الإشعار")
                return@withLock
            }
            // A child that is already inside a summary forwarded moments ago is the same event, not
            // a new one: some apps post the summary first and the messages after it.
            if (!isGroupSummary &&
                NotificationGroupTracker.shouldSkipSummary(groupKey, postedNowMs).not() &&
                combined.isBlank()
            ) {
                recordDecision(item, pkg, title, CaptureOutcome.DUPLICATE_RECENT, "محتواه موجود في ملخص المجموعة")
                return@withLock
            }

            val preHash = com.example.data.DispatchIdentity.notificationKey(
                packageName = pkg,
                label = title,
                body = combined
            )
            if (NotificationDedupeTracker.isDuplicate(eventKey, pkg, preHash, whenMs, postedNowMs)) {
                recordDecision(item, pkg, title, CaptureOutcome.DUPLICATE_RECENT, "تم تجاهل إشعار مكرر")
                return@withLock
            }

            val securityRepo = app.securityRepository
            val dispatchDao = app.database.smsDispatchDao()

            val license = securityRepo.evaluateActiveLicense()
            if (license !is LicenseSessionState.ActiveUser) {
                recordDecision(item, pkg, title, CaptureOutcome.LICENSE_INACTIVE, "")
                return@withLock
            }

            val audit = securityRepo.runSecurityAudit()
            if (audit.hasCriticalThreat) {
                recordDecision(item, pkg, title, CaptureOutcome.SECURITY_BLOCKED, "")
                return@withLock
            }

            val appLabel = appLabel(pkg)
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
            val blocked = when {
                !config.isForwardingEnabled -> CaptureOutcome.SOURCE_OFF
                !config.notificationForwardingEnabled -> CaptureOutcome.SOURCE_OFF
                !config.notificationRuleVerified -> CaptureOutcome.RULE_NOT_VERIFIED
                !config.isDestinationReady -> CaptureOutcome.DESTINATION_NOT_READY
                else -> null
            }
            if (blocked != null) {
                recordDecision(item, pkg, title, blocked, "")
                return@withLock
            }

            val targets = InboundQueueWriter.targetsFor(config)
            val matchingTargets = targets.filter { destination ->
                BotRoutingPolicy.allowsNotification(destination, config, pkg, title, body)
            }
            if (matchingTargets.isEmpty()) {
                recordDecision(item, pkg, title, CaptureOutcome.NOT_MATCHED, config.notificationFormatMode.name)
                return@withLock
            }

            val now = System.currentTimeMillis()
            val mirroredFor = matchingSmsDestinations(app, config, item, pkg, title, body, now)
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
                    NotificationDedupeTracker.recordMessagingLines(eventKey, messagingLines, now, app)
                }
                val reason = if (mirroredFor.isNotEmpty() && !repeatNotification) {
                    CaptureOutcome.DUPLICATE_OF_SMS
                } else {
                    CaptureOutcome.DUPLICATE_RECENT
                }
                recordDecision(item, pkg, title, reason, "")
                return@withLock
            }

            NotificationDedupeTracker.recordForwarded(eventKey, pkg, dedupeHash, whenMs, now, app)
            if (messagingLines.isNotEmpty()) {
                NotificationDedupeTracker.recordMessagingLines(eventKey, messagingLines, now, app)
            }
            val detail = when {
                mirroredFor.isNotEmpty() -> "مكرر من رسالة SMS لبعض الوجهات"
                boxName.isNotEmpty() && isSmsApp -> "$appLabel • صندوق: $boxName"
                boxName.isNotEmpty() -> "$appLabel • $boxName"
                else -> appLabel
            }
            // Their tracker records the child text so a following summary can be recognised.
            NotificationGroupTracker.noteChild(groupKey, postedNowMs, combined)
            recordDecision(item, pkg, title, CaptureOutcome.FORWARDED, detail)
            // The capture half of the pipeline is now proven: a real notification produced a real
            // queue row. Whether it reaches Telegram is a separate proof, written by the dispatcher.
            EvidenceLedger.onCaptureQueued(applicationContext, pkg, appLabel)
            // She asked for the screen to come on when something is captured. It happens here, after
            // the capture is queued, never before: a screen lighting up for something that was then
            // dropped would be a lie.
            ScreenWake.wake(applicationContext)
            // The first attempt happens here, in the same flow that captured the notification, one
            // row after another. The queue is the safety net for a retry, never the delivery path:
            // waiting for a service start or an alarm is what turned a day of messages into a burst.
            SmsForwardService.startOrKick(applicationContext)
            if (insertedIds.isNotEmpty()) {
                val dispatcher = SmsDispatcher(applicationContext)
                for (id in insertedIds) runCatching { dispatcher.sendSingleDispatchNow(id) }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            recordDecision(
                item,
                pkg,
                title,
                CaptureOutcome.CAPTURE_ERROR,
                t.javaClass.simpleName.ifBlank { "error" }
            )
        } finally {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
        }
    }

    /**
     * True when this notification is only a second view of an SMS that is already in the queue.
     *
     * The Messages app posts its own notification for the same message a moment after the provider
     * row exists, and the row can also land a little later. The window is therefore bounded and
     * rechecked, but a match still has to be the same sender and the same body: a timer alone would
     * either collapse two real messages or miss the copy.
     */
    private suspend fun matchingSmsDestinations(
        app: HisnApplication,
        config: ForwardingConfig,
        item: StatusBarNotification,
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
        val postedAt = item.postTime.takeIf { it > 0L } ?: now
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
            ) { identity, destinationId -> dao.countRecentWithHash(identity, destinationId, Long.MIN_VALUE) > 0 }
            if (mirrored.isNotEmpty()) return mirrored
        }
        return emptySet()
    }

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
            EvidenceLedger.onListenerDisconnected(applicationContext)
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

        private val _recentPreviews = MutableStateFlow<List<CapturedNotificationPreview>>(emptyList())
        val recentPreviews: StateFlow<List<CapturedNotificationPreview>> = _recentPreviews.asStateFlow()

        fun rebindIfNeeded(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestRebind(ComponentName(context.applicationContext, NotificationRelayService::class.java))
                }
            }
        }

        private fun recordRecentPreview(preview: CapturedNotificationPreview) {
            val current = _recentPreviews.value
            val updated = (listOf(preview) + current.filterNot {
                it.packageName == preview.packageName && it.title == preview.title && it.body == preview.body
            }).take(8)
            _recentPreviews.value = updated
        }
    }
}
