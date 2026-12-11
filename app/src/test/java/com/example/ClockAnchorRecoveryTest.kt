package com.example

import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How a device gets out of a clock-tamper flag.
 *
 * The flag stops forwarding, so it must not be a one-way door. A clock set backwards recovers by
 * itself once wall time passes the highest reading ever seen. A clock set forward does not: that
 * reading became the ceiling, so the real clock can never catch up. An admin session can reset the
 * anchor, and this is the behaviour that makes that reset the only way out.
 */
class ClockAnchorRecoveryTest {

    private class InMemoryVaultStore : VaultStore {
        val map = HashMap<String, String>()
        override fun putString(key: String, value: String) { map[key] = value }
        override fun getString(key: String): String? = map[key]
        override fun putLong(key: String, value: Long) { map[key] = value.toString() }
        override fun getLong(key: String, defaultValue: Long): Long = map[key]?.toLongOrNull() ?: defaultValue
        override fun putInt(key: String, value: Int) { map[key] = value.toString() }
        override fun getInt(key: String, defaultValue: Int): Int = map[key]?.toIntOrNull() ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { map[key] = if (value) "1" else "0" }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key]?.let { it == "1" } ?: defaultValue
        override fun remove(key: String) { map.remove(key) }
        override fun flushWrites(): Boolean = true
    }

    private val hour = 3_600_000L
    private val base = 1_700_000_000_000L

    @Test
    fun aNormalClockIsAcceptedAndAdvancesTheAnchor() {
        val guard = ClockGuard(InMemoryVaultStore())
        val first = guard.checkAndAdvanceClock(nowWallMs = base, elapsedRealtimeMs = 1_000L)
        assertEquals(base, (first as ClockStatus.Valid).trustedNowMs)

        val second = guard.checkAndAdvanceClock(nowWallMs = base + 60_000L, elapsedRealtimeMs = 61_000L)
        assertEquals(base + 60_000L, (second as ClockStatus.Valid).trustedNowMs)
    }

    @Test
    fun aClockSetBackwardsRecoversOnItsOwnOnceTimeCatchesUp() {
        val guard = ClockGuard(InMemoryVaultStore())
        guard.checkAndAdvanceClock(nowWallMs = base, elapsedRealtimeMs = 1_000L)

        val jumpedBack = guard.checkAndAdvanceClock(nowWallMs = base - hour, elapsedRealtimeMs = 2_000L)
        assertTrue(jumpedBack is ClockStatus.Tampered)
        assertTrue(guard.isTampered())

        // Still behind the ceiling: stays flagged.
        assertTrue(guard.checkAndAdvanceClock(nowWallMs = base - hour + 60_000L, elapsedRealtimeMs = 3_000L) is ClockStatus.Tampered)

        // Past the ceiling: the automatic path clears it.
        val caughtUp = guard.checkAndAdvanceClock(nowWallMs = base + 1_000L, elapsedRealtimeMs = 4_000L)
        assertTrue(caughtUp is ClockStatus.Valid)
        assertFalse(guard.isTampered())
    }

    @Test
    fun aClockSetForwardLeavesNoAutomaticWayBack() {
        val guard = ClockGuard(InMemoryVaultStore())
        guard.checkAndAdvanceClock(nowWallMs = base, elapsedRealtimeMs = 1_000L)
        // One reading a year ahead becomes the ceiling.
        guard.checkAndAdvanceClock(nowWallMs = base + 365L * 24L * hour, elapsedRealtimeMs = 2_000L)

        val realClockAgain = guard.checkAndAdvanceClock(nowWallMs = base + 60_000L, elapsedRealtimeMs = 3_000L)
        assertTrue(realClockAgain is ClockStatus.Tampered)
        assertTrue(guard.isTampered())
    }

    @Test
    fun anAdminResetClearsTheForwardJump() {
        val guard = ClockGuard(InMemoryVaultStore())
        guard.checkAndAdvanceClock(nowWallMs = base, elapsedRealtimeMs = 1_000L)
        guard.checkAndAdvanceClock(nowWallMs = base + 365L * 24L * hour, elapsedRealtimeMs = 2_000L)
        assertTrue(guard.checkAndAdvanceClock(nowWallMs = base + 60_000L, elapsedRealtimeMs = 3_000L) is ClockStatus.Tampered)

        guard.resetAnchor(nowWallMs = base + 60_000L, elapsedRealtimeMs = 3_000L)

        assertFalse(guard.isTampered())
        val afterReset = guard.checkAndAdvanceClock(nowWallMs = base + 120_000L, elapsedRealtimeMs = 4_000L)
        assertEquals(base + 120_000L, (afterReset as ClockStatus.Valid).trustedNowMs)
    }

    @Test
    fun aFreshActivationResetsTheAnchorToo() {
        val guard = ClockGuard(InMemoryVaultStore())
        guard.checkAndAdvanceClock(nowWallMs = base + 365L * 24L * hour, elapsedRealtimeMs = 1_000L)
        guard.checkAndAdvanceClock(nowWallMs = base, elapsedRealtimeMs = 2_000L)
        assertTrue(guard.isTampered())

        guard.resetAnchorOnFreshActivation(nowWallMs = base, elapsedRealtimeMs = 2_000L)

        assertFalse(guard.isTampered())
        assertTrue(guard.checkAndAdvanceClock(nowWallMs = base + 1_000L, elapsedRealtimeMs = 3_000L) is ClockStatus.Valid)
    }
}
