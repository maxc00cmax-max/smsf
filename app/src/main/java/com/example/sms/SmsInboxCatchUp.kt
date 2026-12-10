package com.example.sms

import android.content.Context
import android.provider.Telephony
import com.example.data.ForwardingConfig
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
 * now instead of sending months of history to the shop's phone.
 */
object SmsInboxCatchUp {

    /** Newest rows first; enough to cover a long outage without reading the whole inbox. */
    const val MAX_ROWS = 200

    suspend fun run(
        context: Context,
        securityRepo: SecurityRepository,
        config: ForwardingConfig,
        dispatchDao: SmsDispatchDao,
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
            messages = messages.map { InboundQueueWriter.InboundMessage(it.first, it.second) },
            subId = config.preferredSubscriptionId,
            dispatchDao = dispatchDao,
            nowMs = nowMs,
            dedupeWindowMs = InboundQueueWriter.CATCH_UP_DEDUPE_WINDOW_MS
        )
        securityRepo.saveInboxWatermarkMs(InboxCatchUpPolicy.nextWatermark(watermark, nowMs))
        return written
    }

    /** Sender and body of every inbox message newer than the watermark, newest first. */
    private fun readSince(context: Context, watermarkMs: Long): List<Pair<String, String>>? =
        runCatching {
            val rows = mutableListOf<Pair<String, String>>()
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} > ?",
                arrayOf(watermarkMs.toString()),
                "${Telephony.Sms.DATE} DESC LIMIT $MAX_ROWS"
            )?.use { cursor ->
                val addressIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                while (cursor.moveToNext()) {
                    val sender = if (addressIdx >= 0) cursor.getString(addressIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    if (body.isNotBlank()) rows.add(sender to body)
                }
            }
            rows
        }.getOrNull()
}

/**
 * The watermark rules, kept pure so they can be tested without a phone.
 */
object InboxCatchUpPolicy {

    /** A first run anchors at now: history before the install is not the app's to forward. */
    fun watermarkFor(storedMs: Long, nowMs: Long): Long = if (storedMs <= 0L) nowMs else storedMs

    /** The watermark only moves forward, so a clock that went backwards cannot replay messages. */
    fun nextWatermark(currentMs: Long, nowMs: Long): Long = maxOf(currentMs, nowMs)

    fun isNewer(messageMs: Long, watermarkMs: Long): Boolean = messageMs > watermarkMs
}
