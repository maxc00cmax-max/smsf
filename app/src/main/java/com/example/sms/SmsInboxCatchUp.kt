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
    private val SIM_COLUMN_CANDIDATES = arrayOf("sub_id", "sim_id", "subscription_id")
    private const val FRESH_HINT_WINDOW_MS = 15_000L
    private const val RECENT_BROADCAST_INBOX_WINDOW_MS = 10_000L
    private val scanMutex = Mutex()
    @Volatile private var resolvedSimColumn: String? = null
    @Volatile private var simColumnProbed = false

    private data class InboxRow(val date: Long, val id: Long, val message: InboundQueueWriter.InboundMessage)

    /**
     * Anchors the inbox watermark to the actual latest row currently stored in content://sms/inbox
     * rather than wall-clock time + Long.MAX_VALUE, preventing skips when an SMS lands right as
     * forwarding starts or carries a carrier timestamp slightly behind local time.
     */
    fun anchorToLatestInboxRow(
        context: Context,
        securityRepo: SecurityRepository,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (!PermissionsHelper.hasSmsReadPermission(context)) {
            securityRepo.saveInboxPosition(nowMs - 5_000L, 0L)
            return
        }
        val latest = runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf("_id", Telephony.Sms.DATE),
                null,
                null,
                "${Telephony.Sms.DATE} DESC, _id DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(1) to cursor.getLong(0) else null
            }
        }.getOrNull()
        if (latest != null) {
            securityRepo.saveInboxPosition(latest.first, latest.second)
        } else {
            securityRepo.saveInboxPosition(nowMs - 5_000L, 0L)
        }
    }

    suspend fun run(
        context: Context,
        securityRepo: SecurityRepository,
        config: ForwardingConfig,
        database: AppDatabase,
        nowMs: Long = System.currentTimeMillis(),
        hintSubId: Int = -1,
        /** Filled with the rows just written, so the caller can deliver them in the same flow. */
        insertedIds: MutableList<Long>? = null
    ): Int = scanMutex.withLock {
        if (!PermissionsHelper.hasSmsReadPermission(context)) return@withLock 0
        var date = securityRepo.inboxWatermarkMs()
        var id = securityRepo.inboxWatermarkId()
        if (date <= 0L) {
            anchorToLatestInboxRow(context, securityRepo, nowMs)
            return@withLock 0
        }
        val rows = readSince(context, date, id, nowMs, hintSubId) ?: return@withLock 0
        if (rows.isEmpty()) return@withLock 0
        val written = database.withTransaction {
            InboundQueueWriter.write(
                config = config,
                messages = rows.map { it.message },
                subId = -1,
                dispatchDao = database.smsDispatchDao(),
                missedDao = database.missedInboundDao(),
                nowMs = nowMs,
                ledgerDao = database.moneyLedgerDao(),
                insertedIds = insertedIds
            )
        }
        val nextDate = maxOf(date, rows.maxOf { it.date })
        val nextId = if (id == Long.MAX_VALUE) rows.maxOf { it.id } else maxOf(id, rows.maxOf { it.id })
        securityRepo.saveInboxPosition(nextDate, nextId)
        written
    }

    internal fun matchingNotificationIdentities(
        context: Context,
        notificationAtMs: Long,
        title: String,
        body: String
    ): List<String> {
        if (!PermissionsHelper.hasSmsReadPermission(context)) return emptyList()
        val simCol = detectSimColumn(context)
        val projection = if (simCol != null) {
            arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, simCol)
        } else {
            arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        }
        return runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                "${Telephony.Sms.DATE} BETWEEN ? AND ?",
                arrayOf(
                    (notificationAtMs - SmsNotificationOverlap.WINDOW_MS).toString(),
                    (notificationAtMs + SmsNotificationOverlap.WINDOW_MS).toString()
                ),
                "${Telephony.Sms.DATE} DESC, _id DESC"
            )?.use { cursor ->
                buildList {
                    var seen = 0
                    while (seen++ < MAX_ROWS && cursor.moveToNext()) {
                        if (SmsNotificationOverlap.matches(cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty(), title, body)) {
                            val rowId = cursor.getLong(0)
                            val rowAddress = cursor.getString(1).orEmpty()
                            val rowBody = cursor.getString(2).orEmpty()
                            val rowDate = cursor.getLong(3)
                            add(com.example.data.DispatchIdentity.smsKey(rowAddress, rowBody))
                            add(providerIdentity(rowDate, rowId))
                            if (simCol != null) {
                                val subscriptionId = if (cursor.isNull(4)) -1 else cursor.getInt(4)
                                // Keep compatibility with rows stored before identity dropped mutable subId
                                add(legacyProviderIdentity(rowDate, rowId, subscriptionId))
                            }
                        }
                    }
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    internal fun inboxContainsRecent(
        context: Context,
        grouped: Map<String, String>,
        nowMs: Long
    ): Boolean {
        val nonBlank = grouped.entries.filter { it.value.isNotBlank() }
        if (nonBlank.isEmpty() || !PermissionsHelper.hasSmsReadPermission(context)) return false
        val expectedKeys = nonBlank.map { (sender, body) ->
            com.example.data.DispatchIdentity.smsKey(sender, body)
        }.toSet()
        return runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} BETWEEN ? AND ?",
                arrayOf(
                    (nowMs - RECENT_BROADCAST_INBOX_WINDOW_MS).toString(),
                    (nowMs + RECENT_BROADCAST_INBOX_WINDOW_MS).toString()
                ),
                "${Telephony.Sms.DATE} DESC, _id DESC"
            )?.use { cursor ->
                val seenKeys = HashSet<String>(expectedKeys.size)
                var seen = 0
                while (seen++ < MAX_ROWS && cursor.moveToNext()) {
                    val key = com.example.data.DispatchIdentity.smsKey(
                        cursor.getString(1).orEmpty(),
                        cursor.getString(2).orEmpty()
                    )
                    if (key in expectedKeys) {
                        seenKeys.add(key)
                        if (seenKeys.size == expectedKeys.size) return@use true
                    }
                }
                false
            } ?: false
        }.getOrDefault(false)
    }

    private fun providerIdentity(date: Long, id: Long): String = "inbox:$date:$id"

    private fun legacyProviderIdentity(date: Long, id: Long, subscriptionId: Int): String =
        "inbox:$date:$id:$subscriptionId"

    private fun detectSimColumn(context: Context): String? {
        if (simColumnProbed) return resolvedSimColumn
        synchronized(this) {
            if (simColumnProbed) return resolvedSimColumn
            for (candidate in SIM_COLUMN_CANDIDATES) {
                val ok = runCatching {
                    context.contentResolver.query(
                        Telephony.Sms.Inbox.CONTENT_URI,
                        arrayOf("_id", candidate),
                        "1=0",
                        null,
                        null
                    )?.use { true } ?: false
                }.getOrDefault(false)
                if (ok) {
                    resolvedSimColumn = candidate
                    break
                }
            }
            simColumnProbed = true
            return resolvedSimColumn
        }
    }

    private fun readSince(
        context: Context,
        date: Long,
        id: Long,
        nowMs: Long,
        hintSubId: Int
    ): List<InboxRow>? {
        val simCol = detectSimColumn(context)
        val projection = if (simCol != null) {
            arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, simCol)
        } else {
            arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        }
        val useIdAnchor = id in 1L until Long.MAX_VALUE
        val selection = if (useIdAnchor) {
            "(_id > ? OR ${Telephony.Sms.DATE} > ?)"
        } else {
            "${Telephony.Sms.DATE} > ?"
        }
        val selectionArgs = if (useIdAnchor) {
            arrayOf(id.toString(), date.toString())
        } else {
            arrayOf(date.toString())
        }
        return runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "_id ASC, ${Telephony.Sms.DATE} ASC"
            )?.use { cursor ->
                val rows = mutableListOf<InboxRow>()
                while (rows.size < MAX_ROWS && cursor.moveToNext()) {
                    val rowId = cursor.getLong(0)
                    val rowDate = cursor.getLong(3)
                    val providerSubId = if (simCol != null && !cursor.isNull(4)) cursor.getInt(4) else -1
                    val effectiveSubId = when {
                        providerSubId >= 0 -> providerSubId
                        hintSubId >= 0 && rowDate >= nowMs - FRESH_HINT_WINDOW_MS -> hintSubId
                        else -> -1
                    }
                    rows += InboxRow(
                        date = rowDate,
                        id = rowId,
                        message = InboundQueueWriter.InboundMessage(
                            sender = cursor.getString(1).orEmpty(),
                            body = cursor.getString(2).orEmpty(),
                            sourceSubscriptionId = effectiveSubId,
                            providerIdentity = providerIdentity(rowDate, rowId)
                        )
                    )
                }
                rows
            }
        }.getOrNull()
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
