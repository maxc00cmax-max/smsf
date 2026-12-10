package com.example

import android.provider.Telephony
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.ChannelSelection
import com.example.data.DispatchDestination
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.SectionMatchMode
import com.example.data.channel.TelegramCredentials
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Called by the emulator-only smoke script between real radio-injected messages. */
@RunWith(AndroidJUnit4::class)
class SmsIngressSmokeTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as HisnApplication
    private val arguments = InstrumentationRegistry.getArguments()

    @Test
    fun arm() {
        assumeTrue(arguments.getString("smsIngress") == "arm")
        assertTrue("Use the ungated debug build for this smoke test", BuildConfig.DEBUG && !BuildConfig.LICENSE_GATE_ENABLED)
        // A fake legacy destination exercises migration. The emulator has neither Wi-Fi nor data,
        // and this is not a valid token or a subscriber number.
        app.telegramCredentials.save(TelegramCredentials("emulator-fixture", "0", chatTitle = "emulator"))
        val config = ForwardingConfig(
            smsForwardingEnabled = true,
            smsRuleVerified = true,
            matchMode = SectionMatchMode.ALL_SMS,
            channelSelection = ChannelSelection.TELEGRAM_ONLY,
            isForwardingEnabled = true
        )
        app.securityRepository.saveInboxPosition(System.currentTimeMillis(), Long.MAX_VALUE)
        app.securityRepository.saveForwardingConfig(config)
        assertEquals(listOf(fixtureDestination.id), app.securityRepository.getForwardingConfig().enabledDestinations().map { it.id })
        assertTrue("Settings could not be flushed to disk", app.vault.flushWrites())
    }

    @Test
    fun checkArmedAfterRelaunch() {
        assumeTrue(arguments.getString("smsIngress") == "verify")
        val config = app.securityRepository.getForwardingConfig()
        assertTrue("Forwarding settings did not survive the process restart", config.isForwardingEnabled && config.isReadyToForward)
        assertTrue("The initial inbox cursor did not survive the process restart", app.securityRepository.inboxWatermarkMs() > 0)
        assertEquals(listOf(fixtureDestination.id), config.enabledDestinations().map { it.id })
    }

    @Test
    fun checkQueue() = runBlocking {
        val expected = arguments.getString("expectedSms").orEmpty().split(',').filter { it.isNotEmpty() }
        assumeTrue(expected.isNotEmpty())
        val rows = app.database.smsDispatchDao().observeRecentDispatches().first()
        if (expected.sorted() != rows.map { it.messageBody }.sorted()) {
            val config = app.securityRepository.getForwardingConfig()
            val missed = app.database.missedInboundDao().observeRecent().first().map { it.reason }
            val inbox = app.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI, arrayOf("_id", "date", "sub_id", "body"), null, null, null
            )?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add("id=${cursor.getLong(0)},date=${cursor.getLong(1)},sub=${cursor.getInt(2)},expected=${cursor.getString(3) in expected}")
                    }
                }
            }
            val audit = app.securityRepository.runSecurityAudit()
            System.out.println("Ingress diagnostics: inbox=$inbox missed=$missed flags=$audit ready=${config.isReadyToForward} " +
                "enabled=${config.isForwardingEnabled} cursor=${app.securityRepository.inboxWatermarkMs()}:${app.securityRepository.inboxWatermarkId()}")
        }
        assertEquals(expected.sorted(), rows.map { it.messageBody }.sorted())
        assertTrue(rows.all { it.destinationId == fixtureDestination.id })
        assertTrue(rows.all { it.status in setOf(DispatchStatus.PENDING, DispatchStatus.DEFERRED) })
        assertEquals(rows.size, rows.map { it.dedupeHash }.distinct().size)
        assertTrue(rows.all { it.dedupeHash.startsWith("inbox:") })
    }

    private val fixtureDestination = DispatchDestination.telegram("emulator-fixture", "0")
}
