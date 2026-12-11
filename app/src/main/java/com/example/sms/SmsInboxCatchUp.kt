package com.example.sms

import android.content.Context
import android.provider.Telephony
import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.ForwardingConfig
import com.example.data.SecurityRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Both live SMS broadcasts and recovery scan the same stored inbox; neither writes from PDUs. */
object SmsInboxCatchUp {

    private const val MAX_ROWS = 200
    private const val COLUMN_SUBSCRIPTION_ID = "sub_id"
    private val scanMutex = Mutex()

    private data class InboxRow(val date: Long, val id: Long, val message: InboundQueueWriter.InboundMessage)

    suspend fun run(
        context: Context,
        securityRepo: SecurityRepository,
        config: ForwardingConfig,
        database: AppDatabase,
        nowMs: Long = System.currentTimeMillis()
    ): Int = scanMutex.withLock {
        if (!PermissionsHelper.hasSmsReadPermission(context)) return@withLock 0
        var date = securityRepo.inboxWatermarkMs()
        var id = securityRepo.inboxWatermarkId()
        if (date <= 0L) {
            securityRepo.saveInboxPosition(nowMs, Long.MAX_VALUE)
            return@withLock 0
        }
        val rows = readSince(context, date, id) ?: return@withLock 0
        if (rows.isEmpty()) return@withLock 0
        val written = database.withTransaction {
            InboundQueueWriter.write(
                config = config,
                messages = rows.map { it.message },
                subId = -1,
                dispatchDao = database.smsDispatchDao(),
                missedDao = database.missedInboundDao(),
                nowMs = nowMs,
                ledgerDao = database.moneyLedgerDao()
            )
        }
        date = rows.last().date
        id = rows.last().id
        securityRepo.saveInboxPosition(date, id)
        written
    }

    internal fun matchingNotificationIdentities(
        context: Context,
        notificationAtMs: Long,
        title: String,
        body: String
    ): List<String> {
        if (!PermissionsHelper.hasSmsReadPermission(context)) return emptyList()
        return context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, COLUMN_SUBSCRIPTION_ID),
            "${Telephony.Sms.DATE} BETWEEN ? AND ?",
            arrayOf((notificationAtMs - SmsNotificationOverlap.WINDOW_MS).toString(),
                (notificationAtMs + SmsNotificationOverlap.WINDOW_MS).toString()),
            "${Telephony.Sms.DATE} DESC, _id DESC"
        )?.use { cursor ->
            buildList {
                var seen = 0
                while (seen++ < MAX_ROWS && cursor.moveToNext()) {
                    if (SmsNotificationOverlap.matches(cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty(), title, body)) {
                        val subscriptionId = if (cursor.isNull(4)) -1 else cursor.getInt(4)
                        add(providerIdentity(cursor.getLong(3), cursor.getLong(0), subscriptionId))
                    }
                }
            }
        }.orEmpty()
    }

    private fun providerIdentity(date: Long, id: Long, subscriptionId: Int): String = "inbox:$date:$id:$subscriptionId"

    private fun readSince(context: Context, date: Long, id: Long): List<InboxRow>? =
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, COLUMN_SUBSCRIPTION_ID),
            "(${Telephony.Sms.DATE} > ? OR (${Telephony.Sms.DATE} = ? AND _id > ?))",
            arrayOf(date.toString(), date.toString(), id.toString()),
            "${Telephony.Sms.DATE} ASC, _id ASC"
        )?.use { cursor ->
            val rows = mutableListOf<InboxRow>()
            while (rows.size < MAX_ROWS && cursor.moveToNext()) {
                val rowId = cursor.getLong(0)
                val rowDate = cursor.getLong(3)
                val subId = if (cursor.isNull(4)) -1 else cursor.getInt(4)
                rows += InboxRow(
                    date = rowDate,
                    id = rowId,
                    message = InboundQueueWriter.InboundMessage(
                        sender = cursor.getString(1).orEmpty(),
                        body = cursor.getString(2).orEmpty(),
                        sourceSubscriptionId = subId,
                        providerIdentity = providerIdentity(rowDate, rowId, subId)
                    )
                )
            }
            rows
        }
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
