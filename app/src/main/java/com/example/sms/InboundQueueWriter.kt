package com.example.sms

import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity

/**
 * One place that turns an inbound message into queue rows.
 *
 * Both sources go through it: the SMS_RECEIVED broadcast for messages that arrive while the app is
 * live, and the inbox catch-up for messages that arrived while it was not. Sharing the writer is
 * what keeps the two from disagreeing about matching, deduplication and channel fan-out.
 */
object InboundQueueWriter {

    data class InboundMessage(val sender: String, val body: String)

    /** Live broadcasts dedupe inside half a minute; a catch-up looks back much further. */
    const val LIVE_DEDUPE_WINDOW_MS = 30_000L
    const val CATCH_UP_DEDUPE_WINDOW_MS = 24L * 60L * 60L * 1000L

    /**
     * Writes one row per enabled channel for every message that matches the shop's rule, and
     * returns how many rows it wrote. A message that matches nothing, or that is already queued on
     * that channel, writes nothing.
     */
    suspend fun write(
        config: ForwardingConfig,
        messages: List<InboundMessage>,
        subId: Int,
        dispatchDao: SmsDispatchDao,
        nowMs: Long,
        dedupeWindowMs: Long = LIVE_DEDUPE_WINDOW_MS
    ): Int {
        var written = 0

        for (message in messages) {
            val sender = message.sender
            val fullBody = message.body.take(1600)
            if (fullBody.isBlank()) continue
            if (SectionMatcher.isSamePhoneNumber(sender, config.targetPhoneNumber)) continue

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

            for (channel in config.channelSelection.enabledChannels()) {
                val recentDupes = dispatchDao.countRecentWithHash(dedupeHash, channel, nowMs - dedupeWindowMs)
                if (recentDupes > 0) continue

                dispatchDao.insert(
                    SmsDispatchEntity(
                        originalSender = sender,
                        matchedSection = sectionLabel,
                        messageBody = fullBody,
                        targetPhone = config.targetPhoneNumber,
                        subscriptionId = subId,
                        dedupeHash = dedupeHash,
                        channel = channel,
                        status = DispatchStatus.PENDING,
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs
                    )
                )
                written++
            }
        }

        return written
    }
}
