package com.example

import com.example.sms.DiagnosticsReporter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsReporterTest {

    @Test
    fun thePayloadCarriesStageClassAndVersionAndNothingElse() {
        val text = DiagnosticsReporter.buildText(
            stage = "keep_alive",
            error = IllegalStateException("alarm not delivered"),
            versionCode = 12,
            versionName = "1.1-offline",
            nowMs = 1_700_000_000_000L
        )
        assertTrue(text, text.contains("stage: keep_alive"))
        assertTrue(text, text.contains("error: java.lang.IllegalStateException"))
        assertTrue(text, text.contains("detail: alarm not delivered"))
        assertTrue(text, text.contains("version: 1.1-offline (12)"))
        // The builder has no parameter that can carry a message body, a sender or an amount.
        assertFalse(text, text.contains("body"))
        assertFalse(text, text.contains("sender"))
    }

    @Test
    fun aMissingThrowableStillProducesAReadableReport() {
        val text = DiagnosticsReporter.buildText("sms_receiver", null, 12, "1.1-offline", 5L)
        assertTrue(text, text.contains("error: none"))
        assertFalse(text, text.contains("detail:"))
    }

    @Test
    fun theRateLimitAllowsOneAMinuteAndFiveAnHour() {
        val t0 = 1_700_000_000_000L
        assertTrue(DiagnosticsReporter.shouldSend(t0, emptyList()))
        assertFalse(DiagnosticsReporter.shouldSend(t0 + 30_000L, listOf(t0)))
        assertTrue(DiagnosticsReporter.shouldSend(t0 + 61_000L, listOf(t0)))
        val five = listOf(t0, t0 + 60_000L, t0 + 120_000L, t0 + 180_000L, t0 + 240_000L)
        assertFalse(DiagnosticsReporter.shouldSend(t0 + 600_000L, five))
        assertTrue(DiagnosticsReporter.shouldSend(t0 + 3_600_001L, five))
    }

    @Test
    fun anEmptyCredentialDisablesTheChannel() {
        assertFalse(DiagnosticsReporter.isEnabled("", "12345"))
        assertFalse(DiagnosticsReporter.isEnabled("123:abc", ""))
    }
}
