package com.example

import com.example.security.OfflineEditionStore
import com.example.security.OfflinePinGate
import com.example.security.PinLockoutPolicy
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PIN gate in front of the app.
 *
 * What would have to break for these tests to fail: a wrong PIN being accepted, the cooldown not
 * starting at the fifth try or not surviving a restart, the tenth try not demanding the admin token,
 * or a correct PIN getting past the admin threshold.
 */
class OfflinePinGateTest {

    private class MemoryVault : VaultStore {
        val values = mutableMapOf<String, String>()

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getString(key: String): String? = values[key]

        override fun putLong(key: String, value: Long) {
            values[key] = value.toString()
        }

        override fun getLong(key: String, defaultValue: Long): Long = values[key]?.toLongOrNull() ?: defaultValue

        override fun putInt(key: String, value: Int) {
            values[key] = value.toString()
        }

        override fun getInt(key: String, defaultValue: Int): Int = values[key]?.toIntOrNull() ?: defaultValue

        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value.toString()
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key]?.toBooleanStrictOrNull() ?: defaultValue

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun flushWrites(): Boolean = true
    }

    private val vault = MemoryVault()
    private val edition = OfflineEditionStore(vault)
    private var state = PinLockoutPolicy.State()
    private var now = 1_700_000_000_000L

    private fun gate() = OfflinePinGate(
        edition = edition,
        readLockout = { state },
        saveLockout = { state = it },
        nowMs = { now }
    )

    @Test
    fun `the pin is set only when both entries match and are six digits`() {
        assertTrue(gate().setPin("12345", "12345") is OfflinePinGate.Result.PinRejected)
        assertTrue(gate().setPin("123456", "123457") is OfflinePinGate.Result.PinRejected)
        assertTrue(gate().setPin("123456", "123456") is OfflinePinGate.Result.Accepted)
        assertTrue(edition.verifyPin("123456"))
    }

    @Test
    fun `a correct pin is accepted and clears the count`() {
        gate().setPin("123456", "123456")
        state = PinLockoutPolicy.State(wrongAttempts = 2)
        assertTrue(gate().submit("123456") is OfflinePinGate.Result.Accepted)
        assertEquals(0, state.wrongAttempts)
    }

    @Test
    fun `the fifth wrong try starts a thirty second wait`() {
        gate().setPin("123456", "123456")
        val gate = gate()
        repeat(4) {
            val result = gate.submit("000000")
            assertTrue(result.toString(), result is OfflinePinGate.Result.Wrong)
            assertEquals(0L, (result as OfflinePinGate.Result.Wrong).lockedForSeconds)
        }
        val fifth = gate.submit("000000") as OfflinePinGate.Result.Wrong
        assertEquals(30L, fifth.lockedForSeconds)
        assertEquals(5, fifth.attemptsBeforeAdmin)
    }

    @Test
    fun `the wait is written down, so a restart does not clear it`() {
        gate().setPin("123456", "123456")
        repeat(5) { gate().submit("000000") }
        assertTrue("the state must have been persisted by the caller", state.isLocked(now))

        val afterRestart = gate().submit("123456")
        assertTrue(afterRestart.toString(), afterRestart is OfflinePinGate.Result.Locked)
    }

    @Test
    fun `the wait passes and the right pin gets in`() {
        gate().setPin("123456", "123456")
        repeat(5) { gate().submit("000000") }
        now += 31_000L
        assertTrue(gate().submit("123456") is OfflinePinGate.Result.Accepted)
    }

    @Test
    fun `the tenth wrong try needs the admin token, not patience`() {
        gate().setPin("123456", "123456")
        var last: OfflinePinGate.Result? = null
        repeat(10) {
            now += 10 * 60_000L
            last = gate().submit("000000")
        }
        assertEquals(OfflinePinGate.Result.NeedsAdminToken, last)
        assertEquals(OfflinePinGate.Result.NeedsAdminToken, gate().submit("123456"))
    }
}
