package com.example.sms

import android.content.Context
import android.provider.Telephony
import com.example.data.ForwardingConfig
import com.example.data.MissedInboundDao
import com.example.data.SecurityRepository
import com.example.data.SmsDispatchDao

/**
 * Catches up on messages that arrived while the app was not listening.
 *
 * Forwarding used to depend entirely on the SMS_RECEIVED broadcast: a message that arrived while
 * the phone was off, the app was force-stopped or the permission had not been granted yet was never
 * seen, and nothing looked back. For a shop whose whole point is not missing a payment notice, that
 * is the same silent gap the missed-inbound card now reports; this closes it.
 *
 * A watermark keeps it from forwarding anything twice, and a fresh install sets the watermark to
 * now instead of sending months of history to the shop's phone. Each message keeps the SIM it
 * arrived on, so the log can say which line a payment came through.
 */
object SmsInboxCatchUp {

    /** Newest rows first; enough to cover a long outage without reading the whole inbox. */
    const val MAX_ROWS = 200

    /** Column the platform stores the receiving subscription in on the SMS provider. */
    private const val COLUMN_SUBSCRIPTION_ID = "sub_id"

    suspend fun run(
        context: Context,
        securityRepo: SecurityRepository,
        config: ForwardingConfig,
        dispatchDao: SmsDispatchDao,
        missedDao: MissedInboundDao,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        if (!PermissionsHelper.hasSmsReadPermission(context)) return 0

        val stored = securityRepo.inboxWatermarkMs()
        val watermark = InboxCatchUpPolicy.watermarkFor(stored, nowMs)
        if (stored <= 0L) {
            // First run: remember where "now" is and forward nothing that predates the install.
            securityRepo.saveInboxWatermarkMs(watermark)
            return 0
        }

        val messages = readSince(context, watermark) ?: return 0
        if (messages.isEmpty()) {
            securityRepo.saveInboxWatermarkMs(InboxCatchUpPolicy.nextWatermark(watermark, nowMs))
            return 0
        }

        val written = InboundQueueWriter.write(
            config = config,
            messages = messages,
            subId = config.preferredSubscriptionId,
            dispatchDao = dispatchDao,
            missedDao = missedDao,
            nowMs = nowMs,
            dedupeWindowMs = InboundQueueWriter.CATCH_UP_DEDUPE_WINDOW_MS
        )
        securityRepo.saveInboxWatermarkMs(InboxCatchUpPolicy.nextWatermark(watermark, nowMs))
        return written
    }

    /** Sender, body and receiving SIM of every inbox message newer than the watermark. */
    private fun readSince(context: Context, watermarkMs: Long): List<InboundQueueWriter.InboundMessage>? =
        runCatching {
            val rows = mutableListOf<InboundQueueWriter.InboundMessage>()
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, COLUMN_SUBSCRIPTION_ID),
                "${Telephony.Sms.DATE} > ?",
                arrayOf(watermarkMs.toString()),
                "${Telephony.Sms.DATE} DESC LIMIT $MAX_ROWS"
            )?.use { cursor ->
                val addressIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val subIdx = cursor.getColumnIndex(COLUMN_SUBSCRIPTION_ID)
                while (cursor.moveToNext()) {
                    val sender = if (addressIdx >= 0) cursor.getString(addressIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    val subId = if (subIdx >= 0 && !cursor.isNull(subIdx)) cursor.getInt(subIdx) else -1
                    if (body.isNotBlank()) {
                        rows.add(
                            InboundQueueWriter.InboundMessage(
                                sender = sender,
                                body = body,
                                sourceSubscriptionId = subId
                            )
                        )
                    }
                }
            }
            rows
        }.getOrNull()
}

/**
 * The watermark rules, kept pure so they can be tested without a phone.
 */
object InboxCatchUpPolicy {

    /**
     * How far behind "now" the watermark is left. The scan reads the inbox and only then stores the
     * watermark; a message that lands between those two moments would otherwise be newer than the
     * query but older than the stored watermark, and be skipped by every later scan. Overlapping by
     * a minute closes that hole, and the 24-hour dedupe keeps the overlap from forwarding anything
     * twice.
     */
    const val WATERMARK_OVERLAP_MS = 60_000L

    /** A first run anchors at now: history before the install is not the app's to forward. */
    fun watermarkFor(storedMs: Long, nowMs: Long): Long = if (storedMs <= 0L) nowMs else storedMs

    /** The watermark only moves forward, so a clock that went backwards cannot replay messages. */
    fun nextWatermark(currentMs: Long, nowMs: Long): Long = maxOf(currentMs, nowMs - WATERMARK_OVERLAP_MS)

    fun isNewer(messageMs: Long, watermarkMs: Long): Boolean = messageMs > watermarkMs
}
