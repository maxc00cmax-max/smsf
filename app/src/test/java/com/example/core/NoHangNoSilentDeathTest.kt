package com.example.core

import com.example.data.channel.TelegramBotHttpTransport
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramDirectConnector
import com.example.sms.DiagnosticsReporter
import com.example.sms.TelegramProbe
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "No hang" has to be provable, not promised: every HTTP client the app builds carries a connect,
 * read and write timeout, and a whole-call bound above the longest wait it legitimately does.
 */
class NoHangNoSilentDeathTest {

    private fun check(name: String, connect: Int, read: Int, write: Int, call: Int) {
        assertTrue("$name: no connect timeout", connect > 0)
        assertTrue("$name: no read timeout", read > 0)
        assertTrue("$name: no write timeout", write > 0)
        assertTrue("$name: no whole-call timeout", call > 0)
        assertTrue(
            "$name: the whole-call bound ($call) must sit above its read wait ($read)",
            call > read
        )
    }

    @Test
    fun everyHttpClientTheAppBuildsHasABoundedCall() {
        val channel = TelegramChannel.defaultClient()
        check(
            "telegram send",
            channel.connectTimeoutMillis, channel.readTimeoutMillis,
            channel.writeTimeoutMillis, channel.callTimeoutMillis
        )

        val probe = TelegramProbe.client
        check(
            "telegram probe",
            probe.connectTimeoutMillis, probe.readTimeoutMillis,
            probe.writeTimeoutMillis, probe.callTimeoutMillis
        )

        val diagnostics = DiagnosticsReporter.client
        check(
            "diagnostics",
            diagnostics.connectTimeoutMillis, diagnostics.readTimeoutMillis,
            diagnostics.writeTimeoutMillis, diagnostics.callTimeoutMillis
        )

        val poller = TelegramBotHttpTransport.defaultClient()
        check(
            "telegram long poll",
            poller.connectTimeoutMillis, poller.readTimeoutMillis,
            poller.writeTimeoutMillis, poller.callTimeoutMillis
        )

        val connector = TelegramDirectConnector.defaultClient()
        check(
            "telegram connect",
            connector.connectTimeoutMillis, connector.readTimeoutMillis,
            connector.writeTimeoutMillis, connector.callTimeoutMillis
        )
    }
}
