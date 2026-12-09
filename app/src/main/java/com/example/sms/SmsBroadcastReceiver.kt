package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.HisnApplication
import com.example.data.DispatchStatus
import com.example.data.LicenseSessionState
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val grouped = LinkedHashMap<String, StringBuilder>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress.orEmpty()
            val body = sms.displayMessageBody ?: sms.messageBody.orEmpty()
            grouped.getOrPut(sender) { StringBuilder() }.append(body)
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? HisnApplication ?: return@launch
                val securityRepo = app.securityRepository
                val dispatchDao = app.database.smsDispatchDao()

                val license = securityRepo.evaluateActiveLicense()
                if (license !is LicenseSessionState.ActiveUser) return@launch

                val audit = securityRepo.runSecurityAudit()
                if (audit.hasCriticalThreat) return@launch

                val config = securityRepo.getForwardingConfig()
                if (!config.isForwardingEnabled ||
                    !config.smsForwardingEnabled ||
                    !config.smsRuleVerified ||
                    !config.isDestinationReady
                ) return@launch

                val subIdFromIntent = intent.getIntExtra("subscription", -1)
                    .takeIf { it > 0 } ?: config.preferredSubscriptionId

                var enqueuedAny = false
                val now = System.currentTimeMillis()

                for ((sender, bodyBuilder) in grouped) {
                    val fullBody = bodyBuilder.toString().take(1600)
                    if (fullBody.isBlank()) continue

                    if (SectionMatcher.isSamePhoneNumber(sender, config.targetPhoneNumber)) {
                        continue
                    }

                    val matched = SectionMatcher.matches(
                        sectionQuery = config.sectionName,
                        mode = config.matchMode,
                        senderAddress = sender,
                        messageBody = fullBody
                    )
                    if (!matched) continue

                    val dedupeHash = SectionMatcher.computeDedupeHash(sender, fullBody)
                    val sectionLabel = if (config.matchMode == SectionMatchMode.ALL_SMS) {
                        "الكل"
                    } else {
                        config.sectionName
                    }

                    // One queue row per enabled channel, each with its own dedupe check so the
                    // same message still reaches SMS and Telegram when the shop wants both.
                    for (channel in config.channelSelection.enabledChannels()) {
                        val recentDupes = dispatchDao.countRecentWithHash(dedupeHash, channel, now - 30_000L)
                        if (recentDupes > 0) continue

                        dispatchDao.insert(
                            SmsDispatchEntity(
                                originalSender = sender,
                                matchedSection = sectionLabel,
                                messageBody = fullBody,
                                targetPhone = config.targetPhoneNumber,
                                subscriptionId = subIdFromIntent,
                                dedupeHash = dedupeHash,
                                channel = channel,
                                status = DispatchStatus.PENDING,
                                createdAtMs = now,
                                updatedAtMs = now
                            )
                        )
                        enqueuedAny = true
                    }
                }

                if (enqueuedAny) {
                    val startedFgs = SmsForwardService.startOrKick(context)
                    if (!startedFgs) {
                        SmsDispatcher(context).drainQueue()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep receiver resilient
            } finally {
                pendingResult.finish()
            }
        }
    }
}
