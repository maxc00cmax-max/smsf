package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Telephony
import androidx.room.withTransaction
import com.example.HisnApplication
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // The head reads a system intent; a throw here is dispatched by the system and ends the
        // process, which in this app also means the SMS that arrived is lost.
        FrameworkCallbackGuard.guard { handleBroadcast(context, intent) }
    }

    private fun handleBroadcast(context: Context, intent: Intent) {
        if (!SmsIntentPolicy.isInboundSms(intent.action)) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        // One broadcast carries every part of a long SMS. They are joined into one message here,
        // so a multipart message is forwarded once, whole, in the order the carrier sent it.
        val grouped = SmsMultipartAssembler.assemble(
            messages.map { sms ->
                SmsMultipartAssembler.Part(
                    sender = sms.displayOriginatingAddress ?: sms.originatingAddress.orEmpty(),
                    body = sms.displayMessageBody ?: sms.messageBody.orEmpty()
                )
            }
        )
        if (grouped.isEmpty()) return

        val pendingResult = goAsync()
        val powerMgr = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerMgr?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hisn:sms_rx_wl")
        runCatching { wakeLock?.acquire(25_000L) }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handleInbound(context, intent, grouped)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                // Keep receiver resilient, and report it on the diagnostics channel.
                DiagnosticsReporter.report("sms_receiver", t)
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleInbound(
        context: Context,
        intent: Intent,
        grouped: Map<String, String>
    ) {
        val app = context.applicationContext as? HisnApplication ?: return
        val securityRepo = app.securityRepository
        val missedDao = app.database.missedInboundDao()
        val now = System.currentTimeMillis()
        val subIdFromIntent = extractSubscriptionId(intent)

        // The configuration decides whether this shop is expecting forwarding at all, so it is read
        // first. If the vault cannot be opened there is nothing to decide from, and a shop whose
        // vault is broken would otherwise see total silence with no explanation: the arrival is
        // recorded so the gap shows up in the app.
        val config = try {
            securityRepo.getForwardingConfig()
        } catch (_: Throwable) {
            recordMissed(missedDao, grouped.keys, MissedReason.VAULT_UNAVAILABLE, subIdFromIntent, now)
            return
        }

        val license = try {
            securityRepo.evaluateActiveLicense()
        } catch (_: Throwable) {
            recordMissed(missedDao, grouped.keys, MissedReason.VAULT_UNAVAILABLE, subIdFromIntent, now)
            return
        }

        // A failure inside the integrity audit must not stop a paying shop's forwarding, so an
        // audit that cannot run counts as no threat. Everything else fails closed.
        val criticalThreat = runCatching { securityRepo.runSecurityAudit().hasCriticalThreat }
            .getOrDefault(false)

        val decision = InboundGate.evaluate(
            forwardingEnabled = config.isForwardingEnabled,
            smsForwardingEnabled = config.smsForwardingEnabled,
            licenseActive = license is LicenseSessionState.ActiveUser,
            criticalThreat = criticalThreat,
            ruleVerified = config.smsRuleVerified,
            destinationReady = config.isDestinationReady
        )

        when (decision.outcome) {
            InboundOutcome.IGNORE -> Unit
            InboundOutcome.MISSED -> recordMissed(
                missedDao = missedDao,
                senders = grouped.keys,
                reason = decision.reason ?: MissedReason.NOT_CONFIGURED,
                subscriptionId = subIdFromIntent,
                nowMs = now
            )
            InboundOutcome.FORWARD -> captureAndDispatch(
                context = context,
                app = app,
                config = config,
                grouped = grouped,
                now = now,
                hintSubId = subIdFromIntent,
                forwardImmediately = true
            )
            // Captured and kept, not sent: the queue drains when she switches forwarding on.
            InboundOutcome.HELD -> captureAndDispatch(
                context = context,
                app = app,
                config = config,
                grouped = grouped,
                now = now,
                hintSubId = subIdFromIntent,
                forwardImmediately = false
            )
        }
    }

    private suspend fun captureAndDispatch(
        context: Context,
        app: HisnApplication,
        config: ForwardingConfig,
        grouped: Map<String, String>,
        now: Long,
        hintSubId: Int,
        forwardImmediately: Boolean
    ) {
        val insertedIds = mutableListOf<Long>()
        var written = SmsInboxCatchUp.run(
            context = context,
            securityRepo = app.securityRepository,
            config = config,
            database = app.database,
            nowMs = now,
            hintSubId = hintSubId,
            insertedIds = insertedIds
        )
        var alreadyInInbox = written > 0 || insertedIds.isNotEmpty() ||
            SmsInboxCatchUp.inboxContainsRecent(context, grouped, now)
        if (written == 0 && insertedIds.isEmpty() && !alreadyInInbox && PermissionsHelper.hasSmsReadPermission(context)) {
            delay(INBOX_FAST_RECHECK_MS)
            val recheckNow = System.currentTimeMillis()
            written = SmsInboxCatchUp.run(
                context = context,
                securityRepo = app.securityRepository,
                config = config,
                database = app.database,
                nowMs = recheckNow,
                hintSubId = hintSubId,
                insertedIds = insertedIds
            )
            alreadyInInbox = written > 0 || SmsInboxCatchUp.inboxContainsRecent(context, grouped, recheckNow)
        }
        // Strict capture fallback: if the default SMS app or OEM provider delays writing to
        // content://sms/inbox, has READ_SMS unavailable, just initialized watermark, or carries an
        // older carrier timestamp, enqueue directly from the broadcast PDUs so ZERO messages drop.
        if (written == 0 && insertedIds.isEmpty() && !alreadyInInbox) {
            val pduMessages = buildPduMessages(grouped, hintSubId, now)
            if (pduMessages.isNotEmpty()) {
                written = app.database.withTransaction {
                    InboundQueueWriter.write(
                        config = config,
                        messages = pduMessages,
                        subId = hintSubId,
                        dispatchDao = app.database.smsDispatchDao(),
                        missedDao = app.database.missedInboundDao(),
                        nowMs = now,
                        ledgerDao = app.database.moneyLedgerDao(),
                        insertedIds = insertedIds
                    )
                }
            }
        }

        if (written > 0) ScreenWake.wake(context)
        if (!forwardImmediately) return

        // Dispatch freshly captured rows BEFORE kicking the background service so the fast immediate
        // send doesn't queue behind a competing drain pass lock.
        if (insertedIds.isNotEmpty()) {
            val dispatcher = SmsDispatcher(context)
            for (id in insertedIds) runCatching { dispatcher.sendSingleDispatchNow(id) }
        }
        SmsWatchdogJobService.schedule(context)
        SmsForwardService.startOrKick(context)
    }

    /**
     * Notes that a message arrived and was not forwarded. The same sender repeating the same
     * failure inside one minute collapses into the existing row, so a busy sender cannot turn the
     * list into noise the shop learns to ignore.
     */
    private suspend fun recordMissed(
        missedDao: MissedInboundDao,
        senders: Collection<String>,
        reason: String,
        subscriptionId: Int,
        nowMs: Long
    ) {
        val distinct = senders.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinct.isEmpty()) {
            missedDao.insert(
                MissedInboundEntity(
                    sender = "—",
                    reason = reason,
                    subscriptionId = subscriptionId,
                    createdAtMs = nowMs
                )
            )
            return
        }

        for (sender in distinct) {
            val recent = missedDao.countRecent(sender, reason, nowMs - MISSED_DEDUPE_WINDOW_MS)
            if (recent > 0) continue
            missedDao.insert(
                MissedInboundEntity(
                    sender = sender,
                    reason = reason,
                    subscriptionId = subscriptionId,
                    createdAtMs = nowMs
                )
            )
        }
    }

    internal companion object {
        private const val INBOX_FAST_RECHECK_MS = 250L
        private const val MISSED_DEDUPE_WINDOW_MS = 60_000L

        internal fun extractSubscriptionId(intent: Intent): Int {
            val direct = intent.getIntExtra("subscription", -1)
            if (direct >= 0) return direct
            val extra = intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
            if (extra >= 0) return extra
            return intent.getIntExtra("simId", -1).takeIf { it >= 0 } ?: -1
        }

        internal fun buildPduMessages(
            grouped: Map<String, String>,
            subId: Int,
            nowMs: Long
        ): List<InboundQueueWriter.InboundMessage> {
            var idx = 0
            return grouped.entries.mapNotNull { (sender, body) ->
                if (body.isBlank()) null
                else InboundQueueWriter.InboundMessage(
                    sender = sender,
                    body = body,
                    sourceSubscriptionId = subId,
                    providerIdentity = "pdu:$nowMs:$subId:${idx++}"
                )
            }
        }
    }
}
