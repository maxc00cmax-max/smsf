package com.example

import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.sms.BotRoutingPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The empty per-destination filter is not "no apps": it means "inherit the global selection". These
 * tests hold that, and hold the refusal text to naming the destination and what it actually allows.
 */
class DestinationFilterSemanticsTest {

    private val telegram = DispatchDestination.telegram(botToken = "123:abc", chatId = "42", label = "بوت المحل")

    private fun config(
        captureAll: Boolean = true,
        packages: Set<String> = emptySet(),
        mode: NotificationFormatMode = NotificationFormatMode.ALL_FROM_APP,
        pattern: String = ""
    ) = ForwardingConfig(
        notificationForwardingEnabled = true,
        notificationCaptureAll = captureAll,
        notificationPackages = packages,
        notificationFormatMode = mode,
        notificationPattern = pattern,
        destinations = listOf(telegram),
        hasDestinationStore = true,
        isForwardingEnabled = true
    )

    @Test
    fun `an empty per-destination filter inherits the global selection and allows every app`() {
        val cfg = config()

        assertTrue(telegram.notificationPackageFilter.isEmpty())
        assertTrue(BotRoutingPolicy.allowsNotification(telegram, cfg, "com.whatsapp", "أحمد", "رسالة"))
        assertNull(BotRoutingPolicy.refusalReason(telegram, cfg, "com.whatsapp", "أحمد", "رسالة"))
        assertNull(BotRoutingPolicy.refusalReason(telegram, cfg, "org.telegram.messenger", "قناة", "خبر"))
    }

    @Test
    fun `an empty pattern in keyword mode refuses everything and the reason says so`() {
        val cfg = config(mode = NotificationFormatMode.CONTAINS_KEYWORD, pattern = "")

        assertFalse(BotRoutingPolicy.allowsNotification(telegram, cfg, "com.whatsapp", "أحمد", "رسالة"))
        val why = BotRoutingPolicy.refusalReason(telegram, cfg, "com.whatsapp", "أحمد", "رسالة")
        assertNotNull(why)
        assertTrue("the reason names the empty keyword", why!!.contains("فاضية"))
    }

    @Test
    fun `a non-empty per-destination filter allows only its apps and names them in the refusal`() {
        val filtered = telegram.copy(notificationPackageFilter = setOf("com.whatsapp"))
        val cfg = config().copy(destinations = listOf(filtered))

        assertTrue(BotRoutingPolicy.allowsNotification(filtered, cfg, "com.whatsapp", "أحمد", "رسالة"))
        assertFalse(BotRoutingPolicy.allowsNotification(filtered, cfg, "org.telegram.messenger", "قناة", "خبر"))
        val why = BotRoutingPolicy.refusalReason(filtered, cfg, "org.telegram.messenger", "قناة", "خبر")
        assertNotNull(why)
        assertTrue("the refusal lists what the filter allows", why!!.contains("com.whatsapp"))
    }

    @Test
    fun `all-apps switched off in the global setting is named as the global setting`() {
        val cfg = config(captureAll = false, packages = emptySet())

        assertFalse(BotRoutingPolicy.allowsNotification(telegram, cfg, "com.whatsapp", "أحمد", "رسالة"))
        val why = BotRoutingPolicy.refusalReason(telegram, cfg, "com.whatsapp", "أحمد", "رسالة")
        assertNotNull(why)
        assertTrue(why!!.contains("الإعداد العام"))
    }

    @Test
    fun `two bots are independent - the filtered one refuses while the open one still takes it`() {
        val open = telegram.copy(id = "open", label = "بوت مفتوح")
        val filtered = telegram.copy(
            id = "filtered",
            label = "بوت مقيّد",
            notificationPackageFilter = setOf("com.whatsapp")
        )
        val cfg = config().copy(destinations = listOf(open, filtered))

        assertTrue(BotRoutingPolicy.allowsNotification(open, cfg, "org.telegram.messenger", "قناة", "خبر"))
        assertFalse(BotRoutingPolicy.allowsNotification(filtered, cfg, "org.telegram.messenger", "قناة", "خبر"))
        assertTrue(BotRoutingPolicy.allowsNotification(filtered, cfg, "com.whatsapp", "أحمد", "رسالة"))
    }

    @Test
    fun `adding an open bot later does not change the filtered bot's verdict`() {
        val filtered = telegram.copy(id = "filtered", notificationPackageFilter = setOf("com.whatsapp"))
        val before = config().copy(destinations = listOf(filtered))
        val open = telegram.copy(id = "open")
        val after = config().copy(destinations = listOf(filtered, open))

        assertFalse(BotRoutingPolicy.allowsNotification(filtered, before, "org.telegram.messenger", "قناة", "خبر"))
        assertFalse(BotRoutingPolicy.allowsNotification(filtered, after, "org.telegram.messenger", "قناة", "خبر"))
        assertTrue(BotRoutingPolicy.allowsNotification(open, after, "org.telegram.messenger", "قناة", "خبر"))
    }

    @Test
    fun `a message no bot matched is held and freed by saving a destination`() {
        org.junit.Assert.assertEquals(
            com.example.core.BlockedReasonRelease.Event.CONFIG_SAVED,
            com.example.core.BlockedReasonRelease.eventFor("no_matching_destination")
        )
        assertTrue(
            com.example.core.BlockedReasonRelease.clears(
                com.example.core.BlockedReasonRelease.Event.CONFIG_SAVED,
                "no_matching_destination"
            )
        )
    }

    @Test
    fun `a muted destination is named as muted`() {
        val muted = telegram.copy(acceptNotifications = false)
        val cfg = config().copy(destinations = listOf(muted))

        val why = BotRoutingPolicy.refusalReason(muted, cfg, "com.whatsapp", "أحمد", "رسالة")
        assertNotNull(why)
        assertTrue(why!!.contains("مقفول"))
    }
}
