package com.example

import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.DispatchDestinationStore
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.security.VaultStore
import com.example.sms.AppHealthReporter
import com.example.sms.BotRoutingPolicy
import com.example.sms.KeepAliveAlarmReceiver
import com.example.sms.MoneyBotPoller
import com.example.sms.MoneyBotRouter
import com.example.sms.NotificationDedupeTracker
import com.example.sms.NotificationMessageExtractor.MessageLine
import com.example.sms.OwnerChat
import com.example.sms.PermissionsSnapshot
import com.example.sms.TelegramBotStateStore
import com.example.sms.TelegramBotTransport
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BotRoutingAndHealthTest {

    private class MemoryVault : VaultStore {
        private val strings = mutableMapOf<String, String>()
        private val longs = mutableMapOf<String, Long>()
        private val ints = mutableMapOf<String, Int>()
        private val bools = mutableMapOf<String, Boolean>()
        override fun putString(key: String, value: String) { strings[key] = value }
        override fun getString(key: String): String? = strings[key]
        override fun putLong(key: String, value: Long) { longs[key] = value }
        override fun getLong(key: String, defaultValue: Long): Long = longs[key] ?: defaultValue
        override fun putInt(key: String, value: Int) { ints[key] = value }
        override fun getInt(key: String, defaultValue: Int): Int = ints[key] ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { bools[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = bools[key] ?: defaultValue
        override fun remove(key: String) {
            strings.remove(key)
            longs.remove(key)
            ints.remove(key)
            bools.remove(key)
        }
        override fun flushWrites(): Boolean = true
    }

    private fun healthyPermissions() = PermissionsSnapshot(
        readSms = true,
        receiveSms = true,
        sendSms = true,
        readPhoneState = true,
        postNotifications = true,
        notificationAccessGranted = true,
        batteryOptimizationIgnored = true,
        autoRevokeWhitelisted = true,
        backgroundUnrestricted = true,
        backgroundDataAllowed = true
    )

    private fun baseConfig() = ForwardingConfig(
        smsForwardingEnabled = true,
        sectionName = "GENERAL",
        matchMode = SectionMatchMode.SENDER_ONLY,
        smsRuleVerified = true,
        notificationForwardingEnabled = true,
        notificationPackages = setOf("com.bank.global"),
        notificationCaptureAll = false,
        notificationFormatMode = NotificationFormatMode.CONTAINS_KEYWORD,
        notificationPattern = "إيداع",
        notificationRuleVerified = true,
        receiveSubscriptionId = -1,
        isForwardingEnabled = true
    )

    @Test
    fun twoBotsRouteDifferentSmsSendersAndSimsIndependently() {
        val vfBot = DispatchDestination.telegram("111:aaa", "1001", label = "VF Bot").copy(
            acceptSms = true,
            smsSectionFilter = "VF-Cash",
            smsMatchMode = SectionMatchMode.SENDER_ONLY,
            smsReceiveSubId = 1,
            acceptNotifications = false
        )
        val cibBot = DispatchDestination.telegram("222:bbb", "1002", label = "CIB Bot").copy(
            acceptSms = true,
            smsSectionFilter = "CIB",
            smsMatchMode = SectionMatchMode.SENDER_ONLY,
            smsReceiveSubId = 2,
            acceptNotifications = false
        )
        val cfg = baseConfig().copy(destinations = listOf(vfBot, cibBot))

        assertTrue(BotRoutingPolicy.allowsSms(vfBot, cfg, "VF-Cash", "تم تحويل 100", sourceSubId = 1))
        assertFalse(BotRoutingPolicy.allowsSms(vfBot, cfg, "VF-Cash", "تم تحويل 100", sourceSubId = 2))
        assertFalse(BotRoutingPolicy.allowsSms(vfBot, cfg, "CIB", "تم تحويل 100", sourceSubId = 1))

        assertTrue(BotRoutingPolicy.allowsSms(cibBot, cfg, "CIB", "خصم 200", sourceSubId = 2))
        assertFalse(BotRoutingPolicy.allowsSms(cibBot, cfg, "CIB", "خصم 200", sourceSubId = 1))
        assertFalse(BotRoutingPolicy.allowsSms(cibBot, cfg, "VF-Cash", "خصم 200", sourceSubId = 2))
    }

    @Test
    fun perBotNotificationFilterOverridesGlobalAndComputesUnionPackages() {
        val appBot = DispatchDestination.telegram("333:ccc", "2001", label = "App Bot").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.whatsapp"),
            notificationPatternFilter = "تحويل"
        )
        val smsOnlyBot = DispatchDestination.telegram("444:ddd", "2002", label = "SMS Only").copy(
            acceptSms = true,
            acceptNotifications = false,
            notificationPackageFilter = setOf("com.ignored.app")
        )
        val cfg = baseConfig().copy(destinations = listOf(appBot, smsOnlyBot))

        assertTrue(
            BotRoutingPolicy.allowsNotification(appBot, cfg, "com.whatsapp", "أحمد", "تم تحويل 500")
        )
        assertFalse(
            BotRoutingPolicy.allowsNotification(appBot, cfg, "com.whatsapp", "أحمد", "مساء الخير")
        )
        assertFalse(
            BotRoutingPolicy.allowsNotification(appBot, cfg, "com.bank.global", "بنك", "تم إيداع 500")
        )
        assertFalse(
            BotRoutingPolicy.allowsNotification(smsOnlyBot, cfg, "com.whatsapp", "أحمد", "تم تحويل 500")
        )

        val effective = BotRoutingPolicy.effectiveAllowedPackages(cfg, listOf(appBot, smsOnlyBot))
        assertEquals(setOf("com.bank.global", "com.whatsapp"), effective)
    }

    @Test
    fun destinationStoreRoundTripsAllRoutingFieldsAndReadsLegacyJson() {
        val vault = MemoryVault()
        val store = DispatchDestinationStore(vault)
        val rich = DispatchDestination.telegram("555:eee", "3001", label = "مخصص", chatTitle = "غرفة").copy(
            acceptSms = false,
            smsSectionFilter = "VF-Cash",
            smsMatchMode = SectionMatchMode.SENDER_OR_BODY,
            smsReceiveSubId = 7,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.whatsapp", "com.instapay"),
            notificationPatternFilter = "إيداع"
        )
        val encoded = store.encode(listOf(rich))
        val decoded = store.decode(encoded)
        assertEquals(1, decoded.size)
        val item = decoded.first()
        assertFalse(item.acceptSms)
        assertEquals("VF-Cash", item.smsSectionFilter)
        assertEquals(SectionMatchMode.SENDER_OR_BODY, item.smsMatchMode)
        assertEquals(7, item.smsReceiveSubId)
        assertTrue(item.acceptNotifications)
        assertEquals(setOf("com.whatsapp", "com.instapay"), item.notificationPackageFilter)
        assertEquals("إيداع", item.notificationPatternFilter)

        val legacyJson = """
            [{"id":"tg-999-123","kind":"TELEGRAM","label":"قديم","enabled":true,"phone":"","botToken":"999:zzz","chatId":"123","chatTitle":""}]
        """.trimIndent()
        val legacyDecoded = store.decode(legacyJson).single()
        assertEquals(DestinationKind.TELEGRAM, legacyDecoded.kind)
        assertTrue(legacyDecoded.acceptSms)
        assertTrue(legacyDecoded.acceptNotifications)
        assertEquals(DispatchDestination.INHERIT_RECEIVE_SIM, legacyDecoded.smsReceiveSubId)
        assertTrue(legacyDecoded.notificationPackageFilter.isEmpty())
    }

    @Test
    fun healthReporterDetectsIssuesAndThrottlesAlertsProperly() {
        val bot = DispatchDestination.telegram("111:aaa", "1001", label = "رئيسي")
        val okInput = AppHealthReporter.HealthInput(
            config = baseConfig().copy(
                channelSelection = ChannelSelection.TELEGRAM_ONLY,
                destinations = listOf(bot)
            ),
            permissions = healthyPermissions(),
            listenerConnected = true,
            queuedCount = 0,
            droppedCount = 0,
            securityAudit = null,
            licenseActive = true,
            offlineEdition = true,
            offlineExpiresAtMs = 1_000_000L + 30L * 24L * 60L * 60L * 1000L,
            nowMs = 1_000_000L
        )
        val okSnap = AppHealthReporter.buildSnapshot(okInput)
        assertTrue(okSnap.isHealthy)
        assertEquals("OK", okSnap.signature)
        assertFalse(AppHealthReporter.shouldSendAlert("", okSnap.signature, 0L, 1_000_000L))

        val brokenSnap = AppHealthReporter.buildSnapshot(
            okInput.copy(
                permissions = healthyPermissions().copy(receiveSms = false),
                listenerConnected = false,
                droppedCount = 2
            )
        )
        assertFalse(brokenSnap.isHealthy)
        assertTrue(brokenSnap.issues.any { it.contains("استقبال SMS") })
        assertTrue(brokenSnap.issues.any { it.contains("قراءة الإشعارات") })
        assertTrue(brokenSnap.issues.any { it.contains("2 رسالة") })

        assertTrue(AppHealthReporter.shouldSendAlert("", brokenSnap.signature, 0L, 10_000L))
        assertFalse(
            AppHealthReporter.shouldSendAlert(
                brokenSnap.signature,
                brokenSnap.signature,
                10_000L,
                10_000L + 60_000L
            )
        )
        assertTrue(
            AppHealthReporter.shouldSendAlert(
                brokenSnap.signature,
                brokenSnap.signature,
                10_000L,
                10_000L + AppHealthReporter.ERROR_REMINDER_INTERVAL_MS
            )
        )
        // Recovery triggers alert immediately
        assertTrue(
            AppHealthReporter.shouldSendAlert(
                brokenSnap.signature,
                okSnap.signature,
                10_000L,
                20_000L
            )
        )
    }

    @Test
    fun moneyBotRouterAndPollerAnswerStatusWhileProtectingMoneyCommands() = runTest {
        assertEquals(MoneyBotRouter.Action.ShowStatus, MoneyBotRouter.route("/status", null, 0L))
        assertEquals(MoneyBotRouter.Action.ShowStatus, MoneyBotRouter.route("حالة التطبيق", null, 0L))
        assertEquals(MoneyBotRouter.Action.ShowStatus, MoneyBotRouter.route("الحالة", null, 0L))
        assertEquals(MoneyBotRouter.Action.ShowStatus, MoneyBotRouter.route("تقرير", null, 0L))
        assertEquals(MoneyBotRouter.Action.ShowStatus, MoneyBotRouter.route("فحص", null, 0L))

        val payload = JSONArray()
            .put(
                JSONObject()
                    .put("update_id", 1L)
                    .put(
                        "message",
                        JSONObject()
                            .put("text", "/status")
                            .put("chat", JSONObject().put("id", 99999L))
                            .put("from", JSONObject().put("id", 99999L))
                    )
            )
            .put(
                JSONObject()
                    .put("update_id", 2L)
                    .put(
                        "message",
                        JSONObject()
                            .put("text", MoneyBotRouter.LABEL_RECEIVED)
                            .put("chat", JSONObject().put("id", 99999L))
                            .put("from", JSONObject().put("id", 99999L))
                    )
            )

        val sent = mutableListOf<Pair<String, String>>()
        val transport = object : TelegramBotTransport {
            override suspend fun getUpdates(token: String, offset: Long): JSONArray = payload
            override suspend fun sendMessage(
                token: String,
                chatId: String,
                text: String,
                withKeyboard: Boolean
            ): Boolean {
                sent += chatId to text
                return true
            }
        }
        val state = object : TelegramBotStateStore {
            private var lastOffset = 0L
            override fun offset(token: String): Long = lastOffset
            override fun saveOffset(token: String, offset: Long) { lastOffset = offset }
            override fun ownerChat(token: String): OwnerChat = OwnerChat("11111")
            override fun approveOwnerChat(token: String, chatId: String): Boolean = true
            override fun clearOwnerChat(token: String) {}
            override fun pendingReset(token: String, chatId: String, senderId: String): MoneyBotRouter.PendingReset? = null
            override fun savePendingReset(
                token: String,
                chatId: String,
                senderId: String,
                pending: MoneyBotRouter.PendingReset
            ) {}
            override fun clearPendingReset(token: String, chatId: String, senderId: String) {}
        }

        val poller = MoneyBotPoller(
            transport = transport,
            state = state,
            totalsReply = { "SECRET_TOTAL" },
            resetBaseline = {},
            statusReply = { "STATUS_OK_REPORT" }
        )
        poller.pollOnce(MoneyBotPoller.BotDestination("123:tok", setOf("99999")))

        assertEquals(2, sent.size)
        assertEquals("STATUS_OK_REPORT", sent[0].second)
        assertEquals(MoneyBotPoller.REFUSAL, sent[1].second)
        assertFalse(sent[1].second.contains("SECRET_TOTAL"))
    }

    @Test
    fun multipleBotsCanShareOneAppOrIsolateDifferentApps() {
        val sharedBotA = DispatchDestination.telegram("111:aaa", "1001", label = "Bot A").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.whatsapp")
        )
        val sharedBotB = DispatchDestination.telegram("222:bbb", "1002", label = "Bot B").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.whatsapp", "com.instapay")
        )
        val dedicatedBankBot = DispatchDestination.telegram("333:ccc", "1003", label = "Bank Bot").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.bank.egypt")
        )
        val cfg = baseConfig().copy(destinations = listOf(sharedBotA, sharedBotB, dedicatedBankBot))

        // Shared app (WhatsApp) matches BOTH Bot A and Bot B, but NOT Bank Bot.
        val whatsappTargets = cfg.destinations.filter {
            BotRoutingPolicy.allowsNotification(it, cfg, "com.whatsapp", "أحمد", "تحويل 100")
        }
        assertEquals(setOf(sharedBotA.id, sharedBotB.id), whatsappTargets.map { it.id }.toSet())

        // Dedicated app (Bank) matches ONLY Bank Bot.
        val bankTargets = cfg.destinations.filter {
            BotRoutingPolicy.allowsNotification(it, cfg, "com.bank.egypt", "بنك", "إيداع 500")
        }
        assertEquals(listOf(dedicatedBankBot.id), bankTargets.map { it.id })

        // Fast listener snapshot includes the union of all custom bot apps.
        val allowed = BotRoutingPolicy.effectiveAllowedPackages(cfg, cfg.destinations)
        assertTrue(allowed.containsAll(setOf("com.whatsapp", "com.instapay", "com.bank.egypt")))
    }

    @Test
    fun notificationDedupeSurvivesProcessRestartAndKeepAliveArmsCleanly() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        NotificationDedupeTracker.reset(context)
        val now = System.currentTimeMillis()
        val key = "0|com.whatsapp|42|null|100"
        val lines = listOf(MessageLine("علي", "تم تحويل 250"))

        NotificationDedupeTracker.recordForwarded(key, "com.whatsapp", "hashXYZ", now - 500L, now, context)
        NotificationDedupeTracker.recordMessagingLines(key, lines, now, context)
        // Wait briefly for the async single-thread dedupe writer to flush to SharedPreferences.
        Thread.sleep(250L)

        // Simulate process death by clearing memory only (not SharedPreferences).
        NotificationDedupeTracker.reset(context = null)
        NotificationDedupeTracker.warm(context, now + 60_000L)

        assertTrue(
            NotificationDedupeTracker.isDuplicate(key, "com.whatsapp", "hashXYZ", now - 500L, now + 60_000L)
        )
        assertTrue(
            NotificationDedupeTracker.extractNewMessagingLines(key, lines, now + 60_000L).isEmpty()
        )

        // Ensure Doze-aware KeepAliveAlarmReceiver schedules and cancels cleanly.
        KeepAliveAlarmReceiver.schedule(context)
        KeepAliveAlarmReceiver.cancel(context)
        NotificationDedupeTracker.reset(context)
    }

    @Test
    fun securityRepositoryIgnoresStaleTelegramConnectedFlagWhenBotsDisabledOrRemoved() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vault = MemoryVault()
        val repo = com.example.data.SecurityRepository(context = context, vault = vault)

        val bot = DispatchDestination.telegram("123:abc", "999", label = "رئيسي").copy(enabled = true)
        repo.destinationStore.save(listOf(bot))
        vault.putBoolean("cfg_telegram_connected", true)

        assertTrue(repo.getForwardingConfig().telegramConnected)

        // Disabling the only bot must clear telegramConnected immediately despite stale vault flag.
        repo.destinationStore.setEnabled(bot.id, false)
        assertFalse(repo.getForwardingConfig().telegramConnected)

        // Removing the only bot must also keep telegramConnected false despite stale vault flag.
        repo.destinationStore.remove(bot.id)
        assertFalse(repo.getForwardingConfig().telegramConnected)
    }
}
