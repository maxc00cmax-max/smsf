package com.example.sms

import android.content.Context
import com.example.HisnApplication
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.QueueCapPolicy
import com.example.data.RetentionPolicy
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.DispatchChannelNames
import com.example.data.channel.SmsChannel
import com.example.data.channel.TelegramChannel
import com.example.security.HeartbeatDecision
import com.example.security.LicenseHeartbeatPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Drains the dispatch queue through whichever channel each row belongs to.
 *
 * One queue, one set of gates, one log. The only per-channel differences are how a send is
 * performed and how a failure is classified: a bounded retry ladder for real send failures,
 * and a long-horizon DEFERRED state for environment failures (no internet, Telegram down)
 * so a shop that loses signal for an hour does not silently lose its payment messages.
 */
class SmsDispatcher(private val context: Context) {

    private val app = context.applicationContext as HisnApplication
    private val securityRepo = app.securityRepository
    private val dispatchDao: SmsDispatchDao = app.database.smsDispatchDao()
    private val missedDao = app.database.missedInboundDao()

    suspend fun drainQueue(): Int {
        return dispatchMutex.withLock {
            val license = securityRepo.evaluateActiveLicense()
            val audit = securityRepo.runSecurityAudit()
            val config = securityRepo.getForwardingConfig()

            val now = System.currentTimeMillis()
            recoverStaleSending(now)
            // Auto-dropping queued rows is disabled so no payment message is ever discarded.
            val startQueued = dispatchDao.countQueued()
            if (startQueued == 0 && dispatchDao.getActionableBatch(now).isEmpty()) return@withLock 0

            if (license !is LicenseSessionState.ActiveUser || audit.hasCriticalThreat) {
                val batch = dispatchDao.getActionableBatch(now)
                val reason = when {
                    license is LicenseSessionState.ClockTampered -> "موقوف: تم رصد تلاعب بساعة النظام"
                    audit.hasCriticalThreat -> "موقوف: تهديد أمني على بيئة التطبيق"
                    else -> "موقوف: الترخيص منتهي أو غير مفعل"
                }
                batch.forEach { entity ->
                    dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                }
                return@withLock 0
            }

            // The licence heartbeat is the only thing that can stop a paying shop's queue on the
            // server's word. Revoked and expired are terminal for the rows; an unreachable backend
            // only pauses the drain, so nothing is lost while the phone has no signal.
            val decision = LicenseHeartbeatPolicy.decide(
                securityRepo.getHeartbeatState(),
                now,
                securityRepo.isServerHeartbeatRequired()
            )
            if (LicenseHeartbeatPolicy.stopsForwarding(decision)) {
                if (decision == HeartbeatDecision.BLOCK_UNVERIFIED) return@withLock 0
                val batch = dispatchDao.getActionableBatch(now)
                val reason = LicenseHeartbeatPolicy.reasonArabic(decision)
                batch.forEach { entity ->
                    dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                }
                return@withLock 0
            }

            if (!mayDrain(config)) return@withLock 0

            val smsBlocked = !PermissionsHelper.getSnapshot(context).sendSms
            var processed = 0
            var attemptedThisPass = 0
            val blockedChannels = mutableSetOf<String>()
            val passStartedAtMs = System.currentTimeMillis()

            while (attemptedThisPass < MAX_PASS_MESSAGES) {
                val passNow = System.currentTimeMillis()
                val batch = dispatchDao.getActionableBatch(passNow)
                    .filter { (it.destinationId.ifBlank { it.channel }) !in blockedChannels }
                    .take(QueueCapPolicy.DRAIN_BATCH)
                if (batch.isEmpty()) break

                val sendable = if (smsBlocked) {
                    val reason = "صلاحية إرسال SMS غير ممنوحة"
                    batch.filter { it.channel == DispatchChannelNames.SMS }.forEach { entity ->
                        dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                        SmsFailureNotifier.reportFailure(
                            context = context,
                            dispatchId = entity.id,
                            targetPhone = entity.targetPhone,
                            errorCode = -1,
                            reasonArabic = reason,
                            isSimTest = entity.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
                        )
                        blockedChannels += entity.destinationId.ifBlank { entity.channel }
                    }
                    batch.filter { it.channel != DispatchChannelNames.SMS }
                } else {
                    batch
                }
                if (sendable.isEmpty()) break

                var madeProgress = false
                for (idx in sendable.indices) {
                    val item = sendable[idx]
                    val queueKey = item.destinationId.ifBlank { item.channel }
                    if (queueKey in blockedChannels) continue
                    attemptedThisPass++
                    val outcome = try {
                        dispatchOne(item, config)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        val reason = t.message?.trim().orEmpty().ifBlank { t.javaClass.simpleName }
                        DiagnosticsReporter.report("drain_dispatch_one", t)
                        val gaveUp = if (item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST) {
                            dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                            true
                        } else {
                            scheduleRetryOrFail(dispatchDao, item, reason)
                        }
                        EvidenceLedger.onSendFailure(context, "dispatch_exception", reason)
                        if (gaveUp) reportFailure(item, -9, reason, item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST)
                        if (gaveUp) AttemptOutcome.FAILED else AttemptOutcome.RETRY_LATER
                    }
                    if (outcome == AttemptOutcome.SENT) {
                        processed++
                        madeProgress = true
                        if (idx < sendable.lastIndex) {
                            delay(if (item.channel == DispatchChannelNames.SMS) SMS_PACING_MS else TELEGRAM_PACING_MS)
                        }
                    }
                    if (DispatchOrdering.blocksFollowing(outcome)) blockedChannels += queueKey
                    if (attemptedThisPass >= MAX_PASS_MESSAGES) break
                }
                if (!madeProgress) break
                // A burst goes out back to back, but one pass yields after its budget: the queue
                // must never be held for ever by a single trigger, and the next one continues.
                if (!DrainPass.shouldContinue(processed, System.currentTimeMillis() - passStartedAtMs)) break
            }
            EvidenceLedger.onDrain(context, progressed = processed > 0, nowMs = System.currentTimeMillis())
            processed
        }
    }

    /**
     * Releases every row whose blocking reason this event clears.
     *
     * A held row must move on its own when the thing that blocked it goes away - the network returns,
     * she saves a fixed bot, forwarding comes back on. No button, no restart, no new capture needed.
     */
    suspend fun releaseBlocked(event: com.example.core.BlockedReasonRelease.Event, nowMs: Long = System.currentTimeMillis()): Int {
        if (event == com.example.core.BlockedReasonRelease.Event.NONE) return 0
        val held = runCatching { dispatchDao.heldRows() }.getOrDefault(emptyList())
        val config = if (event == com.example.core.BlockedReasonRelease.Event.CONFIG_SAVED) {
            runCatching { securityRepo.getForwardingConfig() }.getOrNull()
        } else {
            null
        }
        var released = 0
        for (row in held) {
            val storedReason = row.errorReason.orEmpty()
            if (!com.example.core.BlockedReasonRelease.clears(event, storedReason)) continue
            if (row.channel.isBlank()) {
                if (event != com.example.core.BlockedReasonRelease.Event.CONFIG_SAVED || config == null) continue
                released += releaseHeldCaptureRow(row, config, storedReason, nowMs)
            } else {
                runCatching { dispatchDao.resetForManualRetry(row.id, nowMs) }
                released++
            }
        }
        if (released > 0) runCatching { drainQueue() }
        return released
    }

    private suspend fun releaseHeldCaptureRow(
        row: SmsDispatchEntity,
        config: ForwardingConfig,
        storedReason: String,
        nowMs: Long
    ): Int {
        if (!config.isForwardingEnabled || !config.notificationForwardingEnabled || !config.notificationRuleVerified) {
            return 0
        }
        val targets = InboundQueueWriter.targetsFor(config)
        if (targets.isEmpty()) return 0
        val pkg = storedReason.substringAfter(':', "").trim()
        val matchingTargets = targets.filter { destination ->
            if (!destination.acceptNotifications) return@filter false
            if (pkg.isBlank()) {
                if (destination.notificationPackageFilter.isNotEmpty()) false
                else if (destination.notificationPatternFilter.isBlank()) true
                else {
                    val rawPattern = destination.notificationPatternFilter.trim()
                    val (mode, pattern) = if (rawPattern.startsWith("regex:", ignoreCase = true)) {
                        com.example.data.NotificationFormatMode.REGEX_PATTERN to rawPattern.substring(6).trim()
                    } else {
                        com.example.data.NotificationFormatMode.CONTAINS_KEYWORD to rawPattern
                    }
                    NotificationMatcher.matches(
                        selectedPackages = setOf("held.notification"),
                        mode = mode,
                        pattern = pattern,
                        packageName = "held.notification",
                        title = "",
                        body = row.messageBody,
                        captureAll = false
                    )
                }
            } else {
                BotRoutingPolicy.allowsNotification(destination, config, pkg, "", row.messageBody)
            }
        }
        if (matchingTargets.isEmpty()) return 0
        val pooledTargets = TelegramDestinationDispatch.collapseByChatPool(matchingTargets)
        val freshTargets = pooledTargets.filter { destination ->
            val memberIds = TelegramDestinationDispatch.poolMemberIds(destination, config.destinations)
            memberIds.none { memberId ->
                runCatching {
                    dispatchDao.countRecentWithHash(
                        row.dedupeHash,
                        memberId,
                        row.createdAtMs - NotificationDedupeTracker.SAME_CONTENT_WINDOW_MS
                    )
                }.getOrDefault(0) > 0
            }
        }
        if (freshTargets.isEmpty()) return 0
        var count = 0
        val primary = freshTargets.first()
        val bound = runCatching {
            dispatchDao.bindHeldRowForRetry(
                id = row.id,
                destinationId = primary.id,
                destinationLabel = primary.displayLabel(),
                channel = if (primary.kind == com.example.data.DestinationKind.SMS) {
                    DispatchChannelNames.SMS
                } else {
                    DispatchChannelNames.TELEGRAM
                },
                targetPhone = primary.phone,
                sendSubscriptionId = config.preferredSubscriptionId,
                nowMs = nowMs
            )
        }.getOrDefault(0)
        if (bound > 0) {
            count++
            for (extra in freshTargets.drop(1)) {
                runCatching {
                    dispatchDao.insert(
                        row.copy(
                            id = 0L,
                            destinationId = extra.id,
                            destinationLabel = extra.displayLabel(),
                            channel = if (extra.kind == com.example.data.DestinationKind.SMS) {
                                DispatchChannelNames.SMS
                            } else {
                                DispatchChannelNames.TELEGRAM
                            },
                            targetPhone = extra.phone,
                            sendSubscriptionId = config.preferredSubscriptionId,
                            status = DispatchStatus.PENDING,
                            nextRetryAtMs = 0L,
                            updatedAtMs = nowMs
                        )
                    )
                }
                count++
            }
        }
        return count
    }

    /** Retention is off by her decision; this exists so older call sites still compile and never delete. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun retentionIsDisabled(retentionDays: Int, nowMs: Long = System.currentTimeMillis()): Int = 0

    suspend fun sendSingleDispatchNow(dispatchId: Long): Boolean {
        return dispatchMutex.withLock {
            val entity = dispatchDao.getById(dispatchId) ?: return@withLock false
            if (entity.status != DispatchStatus.PENDING) return@withLock false
            val isSimTest = entity.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
            val license = securityRepo.evaluateActiveLicense()
            val audit = securityRepo.runSecurityAudit()
            if (license !is LicenseSessionState.ActiveUser || audit.hasCriticalThreat) {
                val reason = when {
                    license is LicenseSessionState.ClockTampered -> "موقوف: تم رصد تلاعب بساعة النظام"
                    audit.hasCriticalThreat -> "موقوف: تهديد أمني على بيئة التطبيق"
                    else -> "موقوف: الترخيص منتهي أو غير مفعل"
                }
                dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                return@withLock false
            }
            val config = securityRepo.getForwardingConfig()
            if (!isSimTest && !config.isForwardingEnabled) return@withLock false

            // A Telegram destination needs no SMS permission, so the gate is per row, not per app.
            val needsSmsPermission = entity.channel == DispatchChannelNames.SMS
            if (needsSmsPermission && !PermissionsHelper.getSnapshot(context).sendSms) {
                val reason = "صلاحية إرسال SMS غير ممنوحة على هذا الهاتف"
                dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                SmsFailureNotifier.reportFailure(
                    context = context,
                    dispatchId = entity.id,
                    targetPhone = entity.targetPhone,
                    errorCode = -1,
                    reasonArabic = reason,
                    isSimTest = isSimTest
                )
                return@withLock false
            }

            try {
                dispatchOne(entity, config) == AttemptOutcome.SENT
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val reason = t.message?.trim().orEmpty().ifBlank { t.javaClass.simpleName }
                DiagnosticsReporter.report("single_dispatch_one", t)
                val gaveUp = if (isSimTest) {
                    dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                    true
                } else {
                    scheduleRetryOrFail(dispatchDao, entity, reason)
                }
                EvidenceLedger.onSendFailure(context, "dispatch_exception", reason)
                if (gaveUp) reportFailure(entity, -9, reason, isSimTest)
                false
            }
        }
    }

    /**
     * Rows the carrier took whose sent callback never arrived. Marking them terminal is the
     * duplicate guard: a message that may already have reached the customer is never resent.
     */
    suspend fun recoverStaleSending(nowMs: Long = System.currentTimeMillis()): Int {
        val stale = dispatchDao.getStaleSending(nowMs - SENT_CALLBACK_WINDOW_MS)
        if (stale.isEmpty()) return 0
        val reason = "تعذر تأكيد الإرسال. لم تُعد المحاولة لتجنب التكرار."
        return stale.sumOf { entity ->
            dispatchDao.markSendingUnconfirmed(entity.id, nowMs - SENT_CALLBACK_WINDOW_MS, reason, nowMs)
        }
    }

    /** Retention pruning is disabled so stored messages, bodies, and history are never deleted automatically. */
    suspend fun pruneRetainedBodies(retentionDays: Int, nowMs: Long = System.currentTimeMillis()): Int = 0

    private suspend fun dispatchOne(
        item: SmsDispatchEntity,
        config: ForwardingConfig
    ): AttemptOutcome {
        val claimNow = System.currentTimeMillis()
        if (dispatchDao.claimForSend(item.id, claimNow) == 0) return AttemptOutcome.CLAIMED_ELSEWHERE
        val isSimTest = item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
        if (!isSimTest && dispatchDao.countDeliveredSameBody(
                destinationId = item.destinationId,
                body = item.messageBody,
                sender = item.originalSender,
                id = item.id,
                sinceMs = claimNow - com.example.data.DispatchIdentity.WINDOW_MS
            ) > 0
        ) {
            // The row stays in the log so the shop can see what happened and to whom.
            val senderLabel = item.originalSender.ifBlank { "مرسل غير معروف" }
            dispatchDao.updateStatus(
                item.id,
                DispatchStatus.SUPPRESSED,
                "لم تُرسل: نفس النص من «$senderLabel» وصل الوجهة خلاص خلال آخر 5 دقايق. الصف محفوظ هنا للمراجعة.",
                claimNow
            )
            return AttemptOutcome.SUPPRESSED
        }
        EvidenceLedger.onSendAttempt(context, claimNow)
        // The forwarded line keeps the number exactly as it arrived: 🟡/🔴 #id | type | source.
        // No contact-name lookup, so no READ_CONTACTS permission and no rename she did not ask for.
        val dispatchItem = item
        val result = when (item.channel) {
            DispatchChannelNames.TELEGRAM -> {
                val poolResult = TelegramDestinationDispatch.sendWithPool(
                    row = dispatchItem,
                    config = config,
                    pool = BotPoolCoordinator.shared
                ) { credentials ->
                    TelegramChannel(
                        credentials,
                        TelegramChannel.clientFor(com.example.core.VpnDetector.isActive(context))
                    ).send(dispatchItem)
                }
                emitImmediateBotStatus(dispatchItem, poolResult)
                poolResult.finalResult
            }
            else -> {
                val recipientStillEnabled = isSimTest ||
                    config.enabledDestinations().any { it.id == item.destinationId && it.phone == item.targetPhone }
                if (recipientStillEnabled) {
                    SmsChannel(context, config.includeSenderHeader).send(dispatchItem)
                } else {
                    ChannelSendResult.Rejected("destination_unavailable")
                }
            }
        }

        val now = System.currentTimeMillis()
        return when (result) {
            is ChannelSendResult.Accepted -> {
                if (item.channel == DispatchChannelNames.TELEGRAM) {
                    // Telegram accepted the message for the chat; there is no later callback.
                    dispatchDao.updateStatus(item.id, DispatchStatus.DELIVERED, null, now)
                    SmsFailureNotifier.reportRecovery(
                        context,
                        "نجح الإرسال عبر تليجرام وعادت الحالة الطبيعية."
                    )
                }
                EvidenceLedger.onSendSuccess(
                    context = context,
                    channel = item.channel,
                    target = if (item.channel == DispatchChannelNames.TELEGRAM) item.destinationLabel else item.targetPhone,
                    nowMs = now
                )
                AttemptOutcome.SENT
            }

            is ChannelSendResult.Retry -> {
                val reason = reasonArabic(item.channel, result.reason)
                EvidenceLedger.onSendFailure(context, result.reason, reason, now)
                // One alert per message, at the moment it becomes terminal. A retry that is going
                // to be attempted again in thirty seconds is not news the shop can act on, and a
                // shop with a dead SIM was getting an urgent alert every few minutes.
                val gaveUp = if (isSimTest) {
                    dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, reason, now)
                    true
                } else {
                    scheduleRetryOrFail(dispatchDao, item, reason)
                }
                if (gaveUp) reportFailure(item, -2, reason, isSimTest)
                if (gaveUp) AttemptOutcome.FAILED else AttemptOutcome.RETRY_LATER
            }

            is ChannelSendResult.Deferred -> {
                val reason = reasonArabic(item.channel, result.reason)
                EvidenceLedger.onSendFailure(context, result.reason, reason, now)
                val gaveUp = deferOrFail(item, reason, result.delayMs, now)
                if (gaveUp) {
                    reportFailure(item, -4, reason, isSimTest)
                }
                if (gaveUp) AttemptOutcome.FAILED else AttemptOutcome.DEFERRED
            }

            is ChannelSendResult.Unconfirmed -> {
                val reason = reasonArabic(item.channel, result.reason)
                EvidenceLedger.onSendFailure(context, result.reason, reason, now)
                dispatchDao.updateStatus(item.id, DispatchStatus.SENT_UNCONFIRMED, reason, now)
                if (item.channel == DispatchChannelNames.TELEGRAM) {
                    reportFailure(item, -6, reason, isSimTest)
                }
                AttemptOutcome.FAILED
            }

            is ChannelSendResult.Rejected -> {
                val reason = reasonArabic(item.channel, result.reason)
                EvidenceLedger.onSendFailure(context, result.reason, reason, now)
                dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, reason, now)
                reportFailure(item, -3, reason, isSimTest)
                AttemptOutcome.FAILED
            }

            is ChannelSendResult.CredentialInvalid -> {
                val reason = reasonArabic(item.channel, result.reason)
                EvidenceLedger.onSendFailure(context, result.reason, reason, now)
                dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, reason, now)
                reportFailure(item, -5, reason, isSimTest)
                AttemptOutcome.FAILED
            }
        }
    }

    /**
     * Environment failures are retried for up to a day from the moment the message arrived,
     * then they fail loudly rather than silently sitting in the queue forever.
     *
     * @return true when this attempt was the last one and the row is now terminal.
     */
    private suspend fun deferOrFail(item: SmsDispatchEntity, reason: String, delayMs: Long, nowMs: Long): Boolean {
        val nextAttempt = nextDeferAtMs(item.createdAtMs, delayMs, nowMs)
        if (nextAttempt == null) {
            dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, reason, nowMs)
            return true
        }
        dispatchDao.deferUntil(
            id = item.id,
            status = DispatchStatus.DEFERRED,
            nextRetryAtMs = nextAttempt,
            errorReason = reason,
            nowMs = nowMs
        )
        return false
    }

    /**
     * Dispatches an immediate status update on Telegram via any healthy bot whenever a bot fails,
     * rescues a message via failover, or recovers from an earlier outage.
     */
    private suspend fun emitImmediateBotStatus(
        item: SmsDispatchEntity,
        poolResult: TelegramDestinationDispatch.PoolDispatchResult
    ) {
        val now = System.currentTimeMillis()
        val pending = runCatching { dispatchDao.countQueued() }.getOrDefault(0)
        val preview = "[${item.originalSender.ifBlank { "SMS" }}] ${item.messageBody.trim()}"

        for (attempt in poolResult.failedAttempts) {
            val rawReason = when (val r = attempt.result) {
                is ChannelSendResult.Retry -> r.reason
                is ChannelSendResult.Deferred -> r.reason
                is ChannelSendResult.Unconfirmed -> r.reason
                is ChannelSendResult.Rejected -> r.reason
                is ChannelSendResult.CredentialInvalid -> r.reason
                ChannelSendResult.Accepted -> ""
            }
            if (rawReason.isBlank()) continue
            if (!BotPoolCoordinator.shared.shouldSendImmediateAlert(attempt.bot.id, rawReason, now)) continue
            val reasonText = reasonArabic(DispatchChannelNames.TELEGRAM, rawReason)
            val rescuedBy = poolResult.rescuedByBot?.displayLabel()
            OperationalEventLog.record(
                context = context,
                kind = OperationalEventLog.Kind.FAILURE,
                event = attempt.bot.displayLabel(),
                reason = reasonText,
                resolution = if (rescuedBy != null) "تم التحويل تلقائياً عبر $rescuedBy" else ""
            )
            if (rescuedBy != null) {
                OperationalEventLog.record(
                    context = context,
                    kind = OperationalEventLog.Kind.RECOVERY,
                    event = "تحويل تلقائي",
                    reason = "تعثر ${attempt.bot.displayLabel()}",
                    resolution = "تم الإنقاذ وإرسال الرسالة عبر $rescuedBy"
                )
            }
            val alertText = BotPoolCoordinator.buildFailureAlertText(
                failedBotLabel = attempt.bot.displayLabel(),
                reasonArabic = reasonText,
                rescuedByBotLabel = rescuedBy,
                lastMessagePreview = preview,
                pendingCount = pending
            )
            runCatching {
                AppHealthReporter.sendImmediateBotAlert(
                    context = context,
                    text = alertText,
                    excludeBotToken = attempt.bot.botToken,
                    preferredChatId = attempt.bot.chatId
                )
            }
        }

        poolResult.recoveredBot?.let { recovered ->
            OperationalEventLog.record(
                context = context,
                kind = OperationalEventLog.Kind.RECOVERY,
                event = recovered.displayLabel(),
                reason = "استعاد البوت الاتصال",
                resolution = "يعمل الآن بشكل طبيعي"
            )
            SmsFailureNotifier.reportRecovery(
                context,
                "استعاد البوت ${recovered.displayLabel()} الاتصال وعاد للعمل."
            )
            if (BotPoolCoordinator.shared.shouldSendImmediateAlert(recovered.id, "recovered", now, throttleMs = 30_000L)) {
                runCatching {
                    AppHealthReporter.sendImmediateBotAlert(
                        context = context,
                        text = BotPoolCoordinator.buildRecoveryAlertText(recovered.displayLabel()),
                        preferredChatId = recovered.chatId
                    )
                }
            }
        }
    }

    private fun reportFailure(item: SmsDispatchEntity, code: Int, reason: String, isSimTest: Boolean) {
        val target = if (item.channel == DispatchChannelNames.TELEGRAM) {
            item.destinationLabel.ifBlank { "تليجرام" }
        } else {
            item.targetPhone
        }
        OperationalEventLog.record(
            context = context,
            kind = OperationalEventLog.Kind.FAILURE,
            event = target,
            reason = reason
        )
        SmsFailureNotifier.reportFailure(
            context = context,
            dispatchId = item.id,
            targetPhone = target,
            errorCode = code,
            reasonArabic = reason,
            isSimTest = isSimTest
        )
    }

    companion object {
        private val dispatchMutex = Mutex()

        /** A queued send cannot resolve a destination while a removal is being committed. */
        internal suspend fun <T> withDestinationMutation(change: suspend () -> T): T =
            dispatchMutex.withLock { change() }

        /**
         * When a deferred (environment) failure should be retried, or null when the 24h horizon
         * has passed and the message must fail loudly instead of waiting again.
         */
        internal fun nextDeferAtMs(createdAtMs: Long, delayMs: Long, nowMs: Long): Long? {
            val horizonMs = createdAtMs + DEFER_HORIZON_MS
            if (nowMs >= horizonMs) return null
            return nowMs + delayMs.coerceAtLeast(30_000L).coerceAtMost(horizonMs - nowMs)
        }

        private val RETRY_DELAYS_MS = longArrayOf(30_000L, 120_000L, 300_000L, 600_000L)

        /** How long the carrier's sent callback may take before a row counts as unconfirmed. */
        internal const val SENT_CALLBACK_WINDOW_MS = 5L * 60L * 1000L
        private const val DEFER_HORIZON_MS = 24L * 60L * 60L * 1000L
        private const val MAX_PASS_MESSAGES = 100
        private const val TELEGRAM_PACING_MS = 250L
        private const val SMS_PACING_MS = 1_200L

        /**
         * Books the next rung of the retry ladder, or fails the row when there is none left.
         *
         * @return true when the ladder is exhausted, so the caller knows this is the moment the
         *   shop should be told rather than every intermediate attempt.
         */
        suspend fun scheduleRetryOrFail(
            dao: SmsDispatchDao,
            entity: SmsDispatchEntity,
            reason: String
        ): Boolean {
            val now = System.currentTimeMillis()
            val nextAttempt = entity.retryCount + 1
            if (nextAttempt > RETRY_DELAYS_MS.size) {
                dao.updateStatus(entity.id, DispatchStatus.FAILED, reason, now)
                return true
            }
            val delayMs = RETRY_DELAYS_MS[nextAttempt - 1]
            dao.scheduleRetry(
                id = entity.id,
                status = DispatchStatus.RETRY_SCHEDULED,
                retryCount = nextAttempt,
                nextRetryAtMs = now + delayMs,
                errorReason = reason,
                nowMs = now
            )
            return false
        }

        /** Operator-facing Arabic text for a channel failure, keyed by the raw reason code. */
        /** The queue only drains while forwarding is on; capture keeps storing rows regardless. */
        internal fun mayDrain(config: com.example.data.ForwardingConfig): Boolean = config.isForwardingEnabled

        internal fun reasonArabic(channel: String, reason: String): String {
            if (reason == "unconfirmed_delivery_vpn") {
                return "تعذر تأكيد الإرسال مع VPN شغال. الرسالة قد تكون وصلت — راجع المحادثة قبل إعادة الإرسال."
            }
            if (reason == "no_network_vpn") {
                return "الشبكة مش موصّلة بتليجرام مع VPN شغال، والرسالة محفوظة وهتتبعت بالترتيب لما المسار يرجع."
            }
            if (reason == "unconfirmed_delivery") return "تعذر تأكيد الإرسال. لم تُعد المحاولة لتجنب التكرار."
            if (reason == "sim_unavailable") return "شريحة الإرسال غير متاحة. اختر شريحة نشطة."
            if (reason == "invalid_target_phone") return "رقم الاستلام غير صحيح."
            if (reason == "destination_unavailable") return "الوجهة لم تعد مفعلة أو تغيّرت. لم تُرسل الرسالة."
            if (channel != DispatchChannelNames.TELEGRAM) return reason
            return when (reason) {
                "not_connected" -> "تليجرام غير مربوط على هذا الهاتف"
                "token_rejected" -> "توكين البوت مرفوض من تليجرام، تواصل مع الدعم لإعادة ربطه"
                "bot_blocked" -> "البوت محظور من المحادثة، أرسل Start للبوت من جديد"
                "bot_not_in_chat" -> "البوت ليس عضواً في المجموعة أو القناة"
                "chat_not_found" -> "محادثة الوجهة غير موجودة أو تم حذفها"
                "chat_migrated" -> "تم ترقية المجموعة إلى Supergroup — أعد ربط البوت بالمعرّف الجديد"
                "no_network" -> "لا يوجد إنترنت لإرسال رسالة تليجرام، ستُعاد المحاولة تلقائياً"
                "telegram_unavailable" -> "تليجرام لا يستجيب حالياً، ستُعاد المحاولة تلقائياً"
                "rate_limited" -> "تليجرام يحد من الإرسال حالياً، ستُعاد المحاولة تلقائياً"
                "partial_delivery" -> "تم إرسال جزء من الرسالة فقط، راجع المحادثة"
                "empty_text" -> "لا يوجد نص للإرسال"
                else -> "تعذر الإرسال إلى تليجرام ($reason)"
            }
        }
    }
}
