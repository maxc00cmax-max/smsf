package com.example.sms

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
            // The queue is bounded here, on every pass, not only when something new arrives: a shop
            // whose destination was down for a day comes back to a queue inside its ceiling. The batch
            // this pass is paced, so the backlog drains as a trickle rather than a flood.
            QueueCapPolicy.trim(dispatchDao, now)
            val queued = dispatchDao.countQueued()
            val batch = dispatchDao.getActionableBatch(now).take(QueueCapPolicy.drainBatch(queued))
            if (batch.isEmpty()) return@withLock 0

            if (license !is LicenseSessionState.ActiveUser || audit.hasCriticalThreat) {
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
                val reason = LicenseHeartbeatPolicy.reasonArabic(decision)
                batch.forEach { entity ->
                    dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                }
                return@withLock 0
            }

            // Missing SEND_SMS is a setup problem, not a transient one. Every SMS row is failed
            // with the reason the shop can act on, and the row is then left out of the send loop:
            // doing both burned two rungs of the retry ladder and alerted the shop twice for one
            // message.
            val smsBlocked = !PermissionsHelper.getSnapshot(context).sendSms && config.channelSelection.usesSms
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
                }
                batch.filter { it.channel != DispatchChannelNames.SMS }
            } else {
                batch
            }

            var processed = 0
            val blockedChannels = mutableSetOf<String>()
            for (item in sendable) {
                // A message that is going to be retried holds back the ones behind it for the same
                // destination: when the network comes back that destination receives the shop's
                // messages in the order they arrived, and no other destination waits for it.
                val queueKey = item.destinationId.ifBlank { item.channel }
                if (queueKey in blockedChannels) continue
                val outcome = dispatchOne(item, securityRepo.getForwardingConfig())
                if (outcome == AttemptOutcome.SENT) {
                    processed++
                    if (batch.size > 1) delay(1500L)
                }
                if (DispatchOrdering.blocksFollowing(outcome)) blockedChannels += queueKey
            }
            processed
        }
    }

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

            dispatchOne(entity, config) == AttemptOutcome.SENT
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

    /** Drops stored message bodies older than the retention window and keeps the metadata. */
    suspend fun pruneRetainedBodies(retentionDays: Int, nowMs: Long = System.currentTimeMillis()): Int {
        val cutoffMs = RetentionPolicy.cutoffMs(nowMs, retentionDays)
        // The missed-inbound list carries no bodies, so it follows the same window and is trimmed
        // in the same pass: it exists to explain a recent gap, not to become a permanent record.
        missedDao.deleteOlderThan(cutoffMs)
        val redacted = dispatchDao.pruneBodiesBefore(
            cutoffMs = cutoffMs,
            placeholder = RetentionPolicy.REDACTED_BODY,
            nowMs = nowMs
        )
        // The rows themselves are trimmed in the same pass, so a phone that forwards all day does
        // not grow a delivery log and a dedupe history without end.
        dispatchDao.deleteTerminalBefore(cutoffMs)
        return redacted
    }

    private suspend fun dispatchOne(
        item: SmsDispatchEntity,
        config: ForwardingConfig
    ): AttemptOutcome {
        dispatchDao.updateStatus(item.id, DispatchStatus.SENDING, null, System.currentTimeMillis())
        val isSimTest = item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
        val result = when (item.channel) {
            DispatchChannelNames.TELEGRAM -> TelegramDestinationDispatch.send(item, config) { credentials ->
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                val activeNetwork = connectivity?.activeNetwork
                val caps = activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
                val offline = connectivity != null && (
                    activeNetwork == null ||
                        (caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                    )
                if (offline) {
                    ChannelSendResult.Deferred("no_network", 60_000L)
                } else {
                    TelegramChannel(credentials).send(item)
                }
            }
            else -> {
                val recipientStillEnabled = isSimTest ||
                    config.enabledDestinations().any { it.id == item.destinationId && it.phone == item.targetPhone }
                if (recipientStillEnabled) {
                    SmsChannel(context, config.includeSenderHeader).send(item)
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
                }
                AttemptOutcome.SENT
            }

            is ChannelSendResult.Retry -> {
                val reason = reasonArabic(item.channel, result.reason)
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
                val gaveUp = deferOrFail(item, reason, result.delayMs, now)
                if (gaveUp) {
                    reportFailure(item, -4, reason, isSimTest)
                }
                if (gaveUp) AttemptOutcome.FAILED else AttemptOutcome.DEFERRED
            }

            is ChannelSendResult.Unconfirmed -> {
                val reason = reasonArabic(item.channel, result.reason)
                dispatchDao.updateStatus(item.id, DispatchStatus.SENT_UNCONFIRMED, reason, now)
                if (item.channel == DispatchChannelNames.TELEGRAM) {
                    reportFailure(item, -6, reason, isSimTest)
                }
                AttemptOutcome.FAILED
            }

            is ChannelSendResult.Rejected -> {
                val reason = reasonArabic(item.channel, result.reason)
                dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, reason, now)
                reportFailure(item, -3, reason, isSimTest)
                AttemptOutcome.FAILED
            }

            is ChannelSendResult.CredentialInvalid -> {
                val reason = reasonArabic(item.channel, result.reason)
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

    private fun reportFailure(item: SmsDispatchEntity, code: Int, reason: String, isSimTest: Boolean) {
        val target = if (item.channel == DispatchChannelNames.TELEGRAM) {
            item.destinationLabel.ifBlank { "تليجرام" }
        } else {
            item.targetPhone
        }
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
        internal fun reasonArabic(channel: String, reason: String): String {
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
