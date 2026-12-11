package com.example

import com.example.sms.LedgerWriteHealth
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The ledger write must never cost a forward, so its failure is easy to lose. Three in a row is
 * reported once; a later success re-arms it; the warning is handed over exactly once.
 */
class LedgerWriteHealthTest {

    @After
    fun clean() {
        LedgerWriteHealth.resetForTest()
    }

    @Test
    fun `two failures are a blip and three are reported`() {
        LedgerWriteHealth.recordFailure()
        LedgerWriteHealth.recordFailure()
        assertNull(LedgerWriteHealth.takeWarning())

        LedgerWriteHealth.recordFailure()
        assertEquals(LedgerWriteHealth.WARNING, LedgerWriteHealth.takeWarning())
        assertNull("the warning is shown once, not on every message", LedgerWriteHealth.takeWarning())
    }

    @Test
    fun `a success clears the count`() {
        LedgerWriteHealth.recordFailure()
        LedgerWriteHealth.recordFailure()
        LedgerWriteHealth.recordSuccess()
        LedgerWriteHealth.recordFailure()
        LedgerWriteHealth.recordFailure()
        assertNull(LedgerWriteHealth.takeWarning())
    }

    @Test
    fun `a recovery and a second break is reported again`() {
        repeat(LedgerWriteHealth.FAILURES_BEFORE_WARNING) { LedgerWriteHealth.recordFailure() }
        assertEquals(LedgerWriteHealth.WARNING, LedgerWriteHealth.takeWarning())

        LedgerWriteHealth.recordSuccess()
        repeat(LedgerWriteHealth.FAILURES_BEFORE_WARNING) { LedgerWriteHealth.recordFailure() }
        assertEquals(LedgerWriteHealth.WARNING, LedgerWriteHealth.takeWarning())
    }
}
