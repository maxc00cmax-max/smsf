package com.example

import com.example.data.channel.TelegramBotHttpTransport
import com.example.sms.AppHealthReporter
import com.example.sms.BotWakeController
import com.example.sms.MoneyBotPoller
import com.example.sms.MoneyBotRouter
import com.example.sms.OwnerChat
import com.example.sms.TelegramBotStateStore
import com.example.sms.TelegramBotTransport
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BotWakeAndStatusButtonTest {

    @Test
    fun `router recognises upgraded wake and status label plus arabic aliases`() {
        val phrases = listOf(
            MoneyBotRouter.LABEL_STATUS,
            "حالة التطبيق",
            "حاله التطبيق",
            "حالة التطبيق وتنشيطه",
            "/status",
            "/wake",
            "/ping",
            "تنشيط",
            "نشط",
            "إيقاظ",
            "ايقاظ",
            "صاحي",
            "تقرير",
            "فحص"
        )
        for (phrase in phrases) {
            assertEquals(
                "Expected ShowStatus for '$phrase'",
                MoneyBotRouter.Action.ShowStatus,
                MoneyBotRouter.route(phrase, null, 0L)
            )
        }
    }

    @Test
    fun `statusOnlyKeyboard exposes only wake-status button without any money buttons`() {
        val transport = TelegramBotHttpTransport()
        val statusKb = transport.statusOnlyKeyboard()
        val rows = statusKb.getJSONArray("keyboard")
        assertEquals(1, rows.length())
        val firstRow = rows.getJSONArray(0)
        assertEquals(1, firstRow.length())
        val label = firstRow.getJSONObject(0).getString("text")
        assertEquals(MoneyBotRouter.LABEL_STATUS, label)
        val raw = statusKb.toString()
        assertFalse(raw.contains(MoneyBotRouter.LABEL_RECEIVED))
        assertFalse(raw.contains(MoneyBotRouter.LABEL_SENT))
        assertFalse(raw.contains(MoneyBotRouter.LABEL_RESET_RECEIVED))
        assertFalse(raw.contains(MoneyBotRouter.LABEL_RESET_SENT))
    }

    @Test
    fun `owner keyboard includes money controls and upgraded wake-status button`() {
        val transport = TelegramBotHttpTransport()
        val rows = transport.keyboard().getJSONArray("keyboard")
        val labels = mutableListOf<String>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            for (j in 0 until row.length()) {
                labels += row.getJSONObject(j).getString("text")
            }
        }
        assertTrue(labels.contains(MoneyBotRouter.LABEL_RECEIVED))
        assertTrue(labels.contains(MoneyBotRouter.LABEL_SENT))
        assertTrue(labels.contains(MoneyBotRouter.LABEL_STATUS))
    }

    @Test
    fun `formatWakeReport clearly differentiates woken state awake healthy state and awake with issues`() {
        val healthy = AppHealthReporter.HealthSnapshot(
            isHealthy = true,
            issues = emptyList(),
            signature = "OK",
            reportArabic = "التقرير الحي",
            proven = true
        )
        val wokenReport = BotWakeController.formatWakeReport(
            actionsTaken = listOf("إعادة ربط قارئ الإشعارات"),
            snapshot = healthy
        )
        assertTrue(wokenReport.contains("تم تنشيط البوت والتطبيق"))
        assertTrue(wokenReport.contains("إعادة ربط قارئ الإشعارات"))
        assertTrue(wokenReport.contains("التقرير الحي"))

        val awakeOkReport = BotWakeController.formatWakeReport(emptyList(), healthy)
        assertTrue(awakeOkReport.contains("صاحيان ويعملان"))
        assertTrue(awakeOkReport.contains("التقرير الحي"))

        val withIssues = healthy.copy(isHealthy = false, issues = listOf("خطأ شبكة"), signature = "ERR:net")
        val awakeIssuesReport = BotWakeController.formatWakeReport(emptyList(), withIssues)
        assertTrue(awakeIssuesReport.contains("توجد ملاحظات"))
        assertTrue(awakeIssuesReport.contains("التقرير الحي"))
    }

    @Test
    fun `heartbeat staleness and listener rebind checks work accurately`() {
        assertFalse(BotWakeController.isHeartbeatStale(nowMs = 10_000L, lastHeartbeatMs = 0L))
        assertFalse(BotWakeController.isHeartbeatStale(nowMs = 60_000L, lastHeartbeatMs = 10_000L))
        assertTrue(
            BotWakeController.isHeartbeatStale(
                nowMs = BotWakeController.STALE_HEARTBEAT_MS + 10_000L,
                lastHeartbeatMs = 10_000L
            )
        )
        assertTrue(
            BotWakeController.needsListenerRebind(
                forwardingEnabled = true,
                notificationForwardingEnabled = true,
                notificationAccessGranted = true,
                listenerConnected = false
            )
        )
        assertFalse(
            BotWakeController.needsListenerRebind(
                forwardingEnabled = false,
                notificationForwardingEnabled = true,
                notificationAccessGranted = true,
                listenerConnected = false
            )
        )
        assertFalse(
            BotWakeController.needsListenerRebind(
                forwardingEnabled = true,
                notificationForwardingEnabled = true,
                notificationAccessGranted = true,
                listenerConnected = true
            )
        )
    }

    @Test
    fun `poller routes status press via sendStatusMessage with owner flag per chat`() = runBlocking {
        val statusCalls = mutableListOf<Triple<String, String, Boolean>>()
        val payload = JSONArray(
            """[
                {"update_id":1,"message":{"chat":{"id":"111"},"from":{"id":"111"},"text":"${MoneyBotRouter.LABEL_STATUS}"}},
                {"update_id":2,"message":{"chat":{"id":"-10055"},"from":{"id":"222"},"text":"تنشيط"}}
            ]"""
        )
        val transport = object : TelegramBotTransport {
            override suspend fun getUpdates(token: String, offset: Long): JSONArray = payload
            override suspend fun sendMessage(token: String, chatId: String, text: String, withKeyboard: Boolean) = true
            override suspend fun sendStatusMessage(
                token: String,
                chatId: String,
                text: String,
                ownerKeyboard: Boolean
            ): Boolean {
                statusCalls += Triple(chatId, text, ownerKeyboard)
                return true
            }
        }
        val state = object : TelegramBotStateStore {
            private var off = 0L
            override fun offset(token: String) = off
            override fun saveOffset(token: String, offset: Long) { off = offset }
            override fun ownerChat(token: String) = OwnerChat("111")
            override fun approveOwnerChat(token: String, chatId: String) = true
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
            totalsReply = { "TOTAL" },
            resetBaseline = {},
            statusReply = { "WAKE_REPORT" }
        )
        poller.pollOnce(MoneyBotPoller.BotDestination("tok", setOf("111", "-10055")))

        assertEquals(2, statusCalls.size)
        assertEquals(Triple("111", "WAKE_REPORT", true), statusCalls[0])
        assertEquals(Triple("-10055", "WAKE_REPORT", false), statusCalls[1])
    }
}
