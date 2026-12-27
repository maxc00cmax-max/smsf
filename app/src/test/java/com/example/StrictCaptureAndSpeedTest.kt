package com.example

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.Telephony
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationCapturePolicy
import com.example.data.SectionMatchMode
import com.example.data.SecurityRepository
import com.example.data.channel.IpFamilyPolicy
import com.example.data.channel.TelegramChannel
import com.example.security.VaultStore
import com.example.sms.InboundQueueWriter
import com.example.sms.SmsBroadcastReceiver
import com.example.sms.SmsForwardService
import com.example.sms.SmsInboxCatchUp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StrictCaptureAndSpeedTest {

    private class MemoryVault : VaultStore {
        private val values = mutableMapOf<String, Any>()
        override fun putString(key: String, value: String) { values[key] = value }
        override fun getString(key: String): String? = values[key] as? String
        override fun putLong(key: String, value: Long) { values[key] = value }
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun putInt(key: String, value: Int) { values[key] = value }
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { values[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun remove(key: String) { values.remove(key) }
        override fun flushWrites(): Boolean = true
    }

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `refreshNotificationCapturePolicy keeps captureAll enabled when packages list is empty`() {
        val context = RuntimeEnvironment.getApplication()
        val repo = SecurityRepository(context, MemoryVault())

        val saved = repo.saveForwardingConfig(
            ForwardingConfig(
                notificationForwardingEnabled = true,
                notificationRuleVerified = true,
                notificationPackages = emptySet(),
                notificationCaptureAll = false
            )
        )
        assertTrue(saved)
        assertTrue(
            "Saving empty packages should enable captureAll",
            NotificationCapturePolicy.load(context).captureAll
        )

        // App restart calls refreshNotificationCapturePolicy(); must NOT wipe captureAll back to false
        repo.refreshNotificationCapturePolicy()
        val snapshot = NotificationCapturePolicy.load(context)
        assertTrue(snapshot.enabled)
        assertTrue(snapshot.captureAll)
        assertTrue(snapshot.allows("com.instapay.app"))
    }

    @Test
    fun `refreshNotificationCapturePolicy respects explicit package selection when captureAll is off`() {
        val context = RuntimeEnvironment.getApplication()
        val repo = SecurityRepository(context, MemoryVault())

        repo.saveForwardingConfig(
            ForwardingConfig(
                notificationForwardingEnabled = true,
                notificationRuleVerified = true,
                notificationPackages = setOf("com.bank.app"),
                notificationCaptureAll = false
            )
        )
        repo.refreshNotificationCapturePolicy()
        val snapshot = NotificationCapturePolicy.load(context)
        assertFalse(snapshot.captureAll)
        assertTrue(snapshot.allows("com.bank.app"))
        assertFalse(snapshot.allows("com.other.app"))
    }

    @Test
    fun `pdu fallback and subsequent inbox scan produce exactly one dispatch row without duplication`() = runBlocking {
        val now = 1_750_000_000_000L
        val config = ForwardingConfig(
            isForwardingEnabled = true,
            smsForwardingEnabled = true,
            smsRuleVerified = true,
            matchMode = SectionMatchMode.ALL_SMS,
            channelSelection = ChannelSelection.TELEGRAM_ONLY,
            destinations = listOf(
                DispatchDestination(
                    id = "tg-1",
                    kind = DestinationKind.TELEGRAM,
                    label = "بوت رئيسي",
                    botToken = "123:ABC",
                    chatId = "-1001",
                    enabled = true
                )
            )
        )

        val pduMsgs = SmsBroadcastReceiver.buildPduMessages(
            grouped = mapOf("VF-Cash" to "تم استلام 500 جنيه من 01012345678 رقم العملية 998877"),
            subId = 2,
            nowMs = now
        )
        assertEquals(1, pduMsgs.size)
        assertTrue(pduMsgs.single().providerIdentity.startsWith("pdu:"))

        val pduIds = mutableListOf<Long>()
        val writtenFirst = InboundQueueWriter.write(
            config = config,
            messages = pduMsgs,
            subId = 2,
            dispatchDao = db.smsDispatchDao(),
            missedDao = db.missedInboundDao(),
            nowMs = now,
            ledgerDao = db.moneyLedgerDao(),
            insertedIds = pduIds
        )
        assertEquals(1, writtenFirst)
        assertEquals(1, pduIds.size)

        // Later inbox catch-up reads the committed SMS row; dedupe must prevent double-sending
        val inboxIds = mutableListOf<Long>()
        val writtenSecond = InboundQueueWriter.write(
            config = config,
            messages = listOf(
                InboundQueueWriter.InboundMessage(
                    sender = "VF-Cash",
                    body = "تم استلام 500 جنيه من 01012345678 رقم العملية 998877",
                    sourceSubscriptionId = 2,
                    providerIdentity = "inbox:${now + 200}:42"
                )
            ),
            subId = -1,
            dispatchDao = db.smsDispatchDao(),
            missedDao = db.missedInboundDao(),
            nowMs = now + 200,
            ledgerDao = db.moneyLedgerDao(),
            insertedIds = inboxIds
        )
        assertEquals(0, writtenSecond)
        assertTrue(inboxIds.isEmpty())
        assertEquals(1, db.smsDispatchDao().countQueued())
    }

    @Test
    fun `extractSubscriptionId checks standard and OEM extras`() {
        assertEquals(3, SmsBroadcastReceiver.extractSubscriptionId(Intent().putExtra("subscription", 3)))
        assertEquals(
            4,
            SmsBroadcastReceiver.extractSubscriptionId(Intent().putExtra("android.telephony.extra.SUBSCRIPTION_INDEX", 4))
        )
        assertEquals(1, SmsBroadcastReceiver.extractSubscriptionId(Intent().putExtra("simId", 1)))
        assertEquals(-1, SmsBroadcastReceiver.extractSubscriptionId(Intent()))
    }

    @Test
    fun `SmsInboxCatchUp captures newer row id even when carrier timestamp is older than watermark`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.READ_SMS)

        val provider = FakeSmsContentProvider(
            rows = listOf(
                FakeSmsRow(
                    id = 101L,
                    address = "BankMisr",
                    body = "تم إيداع 750 جنيه",
                    date = 1_750_000_000_000L - 8_000L, // 8s older than previous watermark!
                    subId = 1
                )
            )
        )
        ShadowContentResolver.registerProviderInternal("sms", provider)

        val repo = SecurityRepository(context, MemoryVault())
        repo.saveInboxPosition(date = 1_750_000_000_000L, id = 100L)

        val config = ForwardingConfig(
            isForwardingEnabled = true,
            smsForwardingEnabled = true,
            smsRuleVerified = true,
            matchMode = SectionMatchMode.ALL_SMS,
            channelSelection = ChannelSelection.TELEGRAM_ONLY,
            destinations = listOf(
                DispatchDestination(
                    id = "tg-1",
                    kind = DestinationKind.TELEGRAM,
                    label = "بوت",
                    botToken = "123:ABC",
                    chatId = "-1001",
                    enabled = true
                )
            )
        )

        val insertedIds = mutableListOf<Long>()
        val written = SmsInboxCatchUp.run(
            context = context,
            securityRepo = repo,
            config = config,
            database = db,
            nowMs = 1_750_000_005_000L,
            hintSubId = 1,
            insertedIds = insertedIds
        )

        assertEquals(1, written)
        assertEquals(1, insertedIds.size)
        assertEquals(101L, repo.inboxWatermarkId())
        assertEquals(1_750_000_000_000L, repo.inboxWatermarkMs())
    }

    @Test
    fun `speed improvements apply 15s active loop delay and IpFamilyPolicy direct client timeouts`() {
        assertEquals(15_000L, SmsForwardService.nextLoopDelayMs(queuedCount = 1))
        assertEquals(300_000L, SmsForwardService.nextLoopDelayMs(queuedCount = 0))

        val directBudget = IpFamilyPolicy.timeouts(vpnActive = false)
        val client = TelegramChannel.defaultClient()
        assertEquals(directBudget.connectMs.toInt(), client.connectTimeoutMillis)
        assertEquals(directBudget.readMs.toInt(), client.readTimeoutMillis)
        assertEquals(directBudget.writeMs.toInt(), client.writeTimeoutMillis)
        assertEquals(directBudget.callMs.toInt(), client.callTimeoutMillis)
    }

    private data class FakeSmsRow(
        val id: Long,
        val address: String,
        val body: String,
        val date: Long,
        val subId: Int
    )

    private class FakeSmsContentProvider(
        private val rows: List<FakeSmsRow> = emptyList()
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf("_id", Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
            val cursor = MatrixCursor(cols)
            if (selection == "1=0") return cursor

            val filtered = if (selection?.contains("_id > ?") == true && selectionArgs != null && selectionArgs.size >= 2) {
                val minId = selectionArgs[0].toLong()
                val minDate = selectionArgs[1].toLong()
                rows.filter { it.id > minId || it.date > minDate }
            } else if (selectionArgs != null && selectionArgs.isNotEmpty() && selection?.contains("date >") == true) {
                val minDate = selectionArgs[0].toLong()
                rows.filter { it.date > minDate }
            } else {
                rows
            }

            for (row in filtered) {
                val vals = Array<Any?>(cols.size) { idx ->
                    when (cols[idx]) {
                        "_id" -> row.id
                        Telephony.Sms.ADDRESS -> row.address
                        Telephony.Sms.BODY -> row.body
                        Telephony.Sms.DATE -> row.date
                        "sub_id" -> row.subId
                        else -> null
                    }
                }
                cursor.addRow(vals)
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
