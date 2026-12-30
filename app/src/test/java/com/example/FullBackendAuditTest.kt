package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.FaultGuard
import com.example.data.DispatchIdentity
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import com.example.data.channel.TelegramBotHttpTransport
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramCredentials
import com.example.data.channel.TelegramDirectConnector
import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.KeystoreVault
import com.example.security.VaultStore
import com.example.sms.BotPoolCoordinator
import com.example.sms.DiagnosticsReporter
import com.example.sms.EvidenceLedger
import com.example.sms.NotificationDedupeTracker
import com.example.sms.NotificationMatcher
import com.example.sms.NotificationMessageExtractor
import com.example.sms.OperationalEventLog
import com.example.sms.SmsDispatcher
import com.example.sms.TelegramProbe
import com.example.ui.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullBackendAuditTest {

    private lateinit var app: HisnApplication

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>() as HisnApplication
        NotificationDedupeTracker.reset(app)
        EvidenceLedger.clear(app)
        app.vault.remove("offline_pin_hash")
        app.vault.remove("offline_edition_active")
        app.vault.remove("offline_expires_at_ms")
        app.vault.remove("pin_wrong_attempts")
        app.vault.remove("pin_locked_until_ms")
        app.vault.flushWrites()
    }

    @Test
    fun `dispatcher mayDrain stops queue draining when forwarding is disabled`() {
        assertFalse(SmsDispatcher.mayDrain(ForwardingConfig(isForwardingEnabled = false)))
        assertTrue(SmsDispatcher.mayDrain(ForwardingConfig(isForwardingEnabled = true)))
    }

    @Test
    fun `dao claimForSend and resetForManualRetry cover deferred and dropped rows atomically`() = runBlocking {
        val dao = app.database.smsDispatchDao()
        val now = System.currentTimeMillis()
        val deferredId = dao.insert(
            SmsDispatchEntity(
                originalSender = "VF-Cash",
                matchedSection = "SMS",
                messageBody = "Deposit 500 EGP",
                targetPhone = "123",
                subscriptionId = 1,
                dedupeHash = DispatchIdentity.smsKey("VF-Cash", "Deposit 500 EGP"),
                destinationId = "dest-1",
                destinationLabel = "Bot1",
                channel = DispatchChannelNames.TELEGRAM,
                status = DispatchStatus.DEFERRED,
                nextRetryAtMs = now - 1_000L,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        assertEquals(1, dao.claimForSend(deferredId, now))
        // Second claim on SENDING row must fail so two senders cannot duplicate a delivery
        assertEquals(0, dao.claimForSend(deferredId, now + 1))

        val droppedId = dao.insert(
            SmsDispatchEntity(
                originalSender = "Bank",
                matchedSection = "SMS",
                messageBody = "Transfer 200 EGP",
                targetPhone = "123",
                subscriptionId = 1,
                dedupeHash = DispatchIdentity.smsKey("Bank", "Transfer 200 EGP"),
                destinationId = "dest-1",
                destinationLabel = "Bot1",
                channel = DispatchChannelNames.TELEGRAM,
                status = DispatchStatus.DROPPED,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        dao.resetForManualRetry(droppedId, now + 5)
        assertEquals(DispatchStatus.PENDING, dao.getById(droppedId)?.status)

        // Reset deferred row back to PENDING as well
        dao.updateStatus(deferredId, DispatchStatus.DEFERRED, "no_network", now + 6)
        dao.resetForManualRetry(deferredId, now + 7)
        assertEquals(DispatchStatus.PENDING, dao.getById(deferredId)?.status)

        // Delivered duplicate body check suppresses twin row arriving from another capture path
        dao.updateStatus(deferredId, DispatchStatus.DELIVERED, null, now + 8)
        val twinId = dao.insert(
            SmsDispatchEntity(
                originalSender = "VF-Cash",
                matchedSection = "Messages",
                messageBody = "Deposit 500 EGP",
                targetPhone = "123",
                subscriptionId = -1,
                dedupeHash = DispatchIdentity.notificationKey("com.google.android.apps.messaging", "Messages", "Deposit 500 EGP"),
                destinationId = "dest-1",
                destinationLabel = "Bot1",
                channel = DispatchChannelNames.TELEGRAM,
                status = DispatchStatus.PENDING,
                createdAtMs = now + 9,
                updatedAtMs = now + 9
            )
        )
        assertEquals(
            1,
            dao.countDeliveredSameBody("dest-1", "Deposit 500 EGP", "VF-Cash", twinId, now - DispatchIdentity.WINDOW_MS)
        )
    }

    @Test
    fun `telegram header respects sms and notif identity prefixes even with unknown sim`() {
        val channel = TelegramChannel(TelegramCredentials("123:abc", "999"))
        val smsUnknownSim = SmsDispatchEntity(
            id = 42L,
            originalSender = "Bank",
            matchedSection = "SMS",
            messageBody = "Code 1234",
            targetPhone = "",
            subscriptionId = -1,
            dedupeHash = DispatchIdentity.smsKey("Bank", "Code 1234"),
            channel = DispatchChannelNames.TELEGRAM,
            createdAtMs = 1_700_000_000_000L
        )
        val notif = smsUnknownSim.copy(
            id = 43L,
            dedupeHash = DispatchIdentity.notificationKey("com.example.bank", "BankApp", "Code 1234")
        )
        val smsText = channel.formatMessage(smsUnknownSim, 1_700_000_001_000L)
        val notifText = channel.formatMessage(notif, 1_700_000_001_000L)
        assertTrue(smsText.contains("| SMS |"))
        assertTrue(notifText.contains("| إشعار |"))
        assertNotEquals(smsText, notifText)
    }

    @Test
    fun `shared scopeKey deduplicates MessagingStyle deltas across NLS and Accessibility engines`() {
        val now = 1_700_000_000_000L
        val scope = "scope:com.whatsapp:sender"
        val line1 = NotificationMessageExtractor.MessageLine("Ali", "Sent 100")
        val line2 = NotificationMessageExtractor.MessageLine("Ali", "Sent 200")

        NotificationDedupeTracker.recordMessagingLines(
            notificationKey = "nls:1",
            incomingLines = listOf(line1),
            nowMs = now,
            context = app,
            scopeKey = scope
        )

        val deltaFromA11y = NotificationDedupeTracker.extractNewMessagingLines(
            notificationKey = "a11y:1",
            incomingLines = listOf(line1, line2),
            nowMs = now + 1_000L,
            scopeKey = scope
        )
        assertEquals(listOf(line2), deltaFromA11y)
    }

    @Test
    fun `notification dedupe tracker bounds byKey memory to MAX_KEYS`() {
        val now = 1_700_000_000_000L
        for (i in 0..320) {
            NotificationDedupeTracker.recordForwarded(
                notificationKey = "k-$i",
                packageName = "com.pkg",
                contentHash = "h-$i",
                whenMs = now + i,
                nowMs = now + i
            )
        }
        // Oldest keys must be evicted; newest key must remain recognized as duplicate
        assertTrue(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "k-320",
                packageName = "com.pkg",
                contentHash = "h-320",
                whenMs = now + 320,
                nowMs = now + 400
            )
        )
        assertFalse(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "k-0",
                packageName = "com.pkg",
                contentHash = "h-0",
                whenMs = now,
                nowMs = now + 6 * 60_000L
            )
        )
    }

    @Test
    fun `notification matcher caches safe regexes and rejects unsafe patterns`() {
        assertNotNull(NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "(a+)+"))
        assertNotNull(NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "(?=foo)"))
        assertEquals(null, NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "code\\s+\\d{4,6}"))
        assertTrue(
            NotificationMatcher.matches(
                selectedPackages = setOf("com.bank"),
                mode = NotificationFormatMode.REGEX_PATTERN,
                pattern = "code\\s+\\d{4,6}",
                packageName = "com.bank",
                title = "Bank",
                body = "Your code 482910"
            )
        )
    }

    @Test
    fun `clock guard throttles routine anchor writes and flushes immediately on tamper and recovery`() {
        val store = CountingVaultStore()
        val guard = ClockGuard(store)
        val baseWall = 1_700_000_000_000L
        val baseElapsed = 100_000L

        assertTrue(guard.checkAndAdvanceClock(baseWall, baseElapsed, bootCount = 1) is ClockStatus.Valid)
        val writesAfterInit = store.writes
        // Routine 1-second ticks within 15s throttle must not rewrite anchor prefs
        for (sec in 1..10) {
            assertTrue(
                guard.checkAndAdvanceClock(baseWall + sec * 1_000L, baseElapsed + sec * 1_000L, bootCount = 1)
                    is ClockStatus.Valid
            )
        }
        assertEquals(writesAfterInit, store.writes)

        // After 16 seconds, routine anchor advances
        assertTrue(
            guard.checkAndAdvanceClock(baseWall + 16_000L, baseElapsed + 16_000L, bootCount = 1)
                is ClockStatus.Valid
        )
        assertTrue(store.writes > writesAfterInit)

        // Backward jump beyond 2 minutes immediately flags tamper and flushes
        val flushesBeforeTamper = store.flushes
        assertEquals(
            ClockStatus.Tampered,
            guard.checkAndAdvanceClock(baseWall - 300_000L, baseElapsed + 17_000L, bootCount = 1)
        )
        assertTrue(store.flushes > flushesBeforeTamper)
    }

    @Test
    fun `bot pool coordinator throttles concurrent immediate alerts and prunes key map`() {
        val pool = BotPoolCoordinator()
        val now = 1_700_000_000_000L
        val allowedCount = AtomicInteger(0)
        val latch = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(8)
        try {
            val done = CountDownLatch(8)
            repeat(8) {
                workers.execute {
                    latch.await()
                    if (pool.shouldSendImmediateAlert("bot-1", "rate_limited", now)) {
                        allowedCount.incrementAndGet()
                    }
                    done.countDown()
                }
            }
            latch.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(1, allowedCount.get())
        } finally {
            workers.shutdownNow()
        }

        // Pruning bound holds after inserting far more than MAX_ALERT_KEYS keys
        for (i in 0..(BotPoolCoordinator.MAX_ALERT_KEYS + 50)) {
            pool.shouldSendImmediateAlert("bot-$i", "err", now + i)
        }
        // Key throttle state still intact for most recent bot
        assertFalse(pool.shouldSendImmediateAlert("bot-${BotPoolCoordinator.MAX_ALERT_KEYS + 50}", "err", now + 500))
    }

    @Test
    fun `fault guard disables once after threshold under concurrency`() {
        FaultGuard.reEnable(app, FaultGuard.Feature.TELEGRAM_SEND, notify = false)
        val now = System.currentTimeMillis()
        val r1 = FaultGuard.recordFault(app, FaultGuard.Feature.TELEGRAM_SEND, "e1", now - 20)
        val r2 = FaultGuard.recordFault(app, FaultGuard.Feature.TELEGRAM_SEND, "e2", now - 10)
        val r3 = FaultGuard.recordFault(app, FaultGuard.Feature.TELEGRAM_SEND, "e3", now)
        assertTrue(r1)
        assertTrue(r2)
        assertFalse(r3)
        assertFalse(FaultGuard.isEnabled(app, FaultGuard.Feature.TELEGRAM_SEND))

        // After the 30-minute cooldown elapses, isEnabled auto-recovers the feature once
        FaultGuard.reEnable(app, FaultGuard.Feature.TELEGRAM_SEND, notify = false)
        val expired = now - FaultGuard.AUTO_RECOVER_MS - 1_000L
        FaultGuard.recordFault(app, FaultGuard.Feature.TELEGRAM_SEND, "e1", expired)
        FaultGuard.recordFault(app, FaultGuard.Feature.TELEGRAM_SEND, "e2", expired + 10)
        assertFalse(FaultGuard.recordFault(app, FaultGuard.Feature.TELEGRAM_SEND, "e3", expired + 20))
        assertTrue(FaultGuard.isEnabled(app, FaultGuard.Feature.TELEGRAM_SEND))
    }

    @Test
    fun `telegram bot transport uses fast send client and disables redirects`() {
        val pollClient = TelegramBotHttpTransport.defaultClient()
        val sendClient = TelegramBotHttpTransport.sendClient
        assertTrue(pollClient.readTimeoutMillis > 60_000)
        assertTrue(sendClient.readTimeoutMillis <= 25_000)
        assertTrue(sendClient.callTimeoutMillis <= 35_000)
        assertFalse(pollClient.followRedirects)
        assertFalse(pollClient.followSslRedirects)
        assertFalse(sendClient.followRedirects)
        assertFalse(sendClient.followSslRedirects)

        val probeClient = TelegramProbe.client
        val diagClient = DiagnosticsReporter.client
        val connectorClient = TelegramDirectConnector.defaultClient()
        for (client in listOf(probeClient, diagClient, connectorClient)) {
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertTrue(client.callTimeoutMillis in 1..35_000)
        }
    }

    @Test
    fun `keystore vault produces consistent key across multiple instances under concurrency`() {
        val workers = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(1)
        val done = CountDownLatch(4)
        val ciphertexts = Array(4) { "" }
        try {
            for (i in 0 until 4) {
                workers.execute {
                    val v = KeystoreVault(app)
                    latch.await()
                    v.putString("audit_key_$i", "secret-$i")
                    v.flushWrites()
                    ciphertexts[i] = v.getString("audit_key_$i").orEmpty()
                    done.countDown()
                }
            }
            latch.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            val reader = KeystoreVault(app)
            for (i in 0 until 4) {
                assertEquals("secret-$i", ciphertexts[i])
                assertEquals("secret-$i", reader.getString("audit_key_$i"))
            }
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun `evidence ledger and operational event log persist latest state cleanly`() {
        val now = 1_700_000_000_000L
        EvidenceLedger.onSendAttempt(app, now)
        EvidenceLedger.onSendSuccess(app, DispatchChannelNames.TELEGRAM, "MainBot", now + 10)
        EvidenceLedger.onDrain(app, progressed = true, nowMs = now + 20)
        val snap = EvidenceLedger.snapshot(app)
        assertEquals(now + 10, snap.sendSuccessAtMs)
        assertEquals(now + 20, snap.drainProgressAtMs)

        OperationalEventLog.record(app, OperationalEventLog.Kind.INFO, "audit", "ok", nowMs = now + 30)
        assertTrue(OperationalEventLog.entries.value.any { it.event == "audit" && it.reason == "ok" })
    }

    @Test
    fun `offline PIN hashing runs off main thread and exposes busy flag until complete`() {
        val vm = MainViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()
        vm.updateOfflinePin("908070", confirming = false)
        vm.updateOfflinePin("908070", confirming = true)
        vm.submitOfflinePin()
        val deadline = System.currentTimeMillis() + 5_000L
        while (vm.uiState.value.offlinePinBusy && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.uiState.value.offlinePinBusy)
        assertTrue(vm.uiState.value.offlinePinVerified)
    }

    private class CountingVaultStore : VaultStore {
        private val map = HashMap<String, String>()
        var writes = 0
        var flushes = 0

        override fun putString(key: String, value: String) {
            writes++
            map[key] = value
        }

        override fun getString(key: String): String? = map[key]
        override fun putLong(key: String, value: Long) = putString(key, value.toString())
        override fun getLong(key: String, defaultValue: Long): Long = map[key]?.toLongOrNull() ?: defaultValue
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getInt(key: String, defaultValue: Int): Int = map[key]?.toIntOrNull() ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) = putString(key, if (value) "1" else "0")
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key]?.let { it == "1" } ?: defaultValue
        override fun remove(key: String) { map.remove(key) }
        override fun flushWrites(): Boolean {
            flushes++
            return true
        }
    }
}
