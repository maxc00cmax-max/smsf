package com.example

import com.example.security.PinLockoutPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PIN gate is the only thing between a stranger holding the phone and a shop's settings, and the
 * only thing between the shop and a device that will not open. Both directions matter.
 */
class PinLockoutPolicyTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `the first four wrong tries cost nothing but the count`() {
        var state = PinLockoutPolicy.State()
        repeat(4) { state = PinLockoutPolicy.onWrongPin(state, now) }
        assertEquals(4, state.wrongAttempts)
        assertFalse(state.isLocked(now))
        assertEquals(0L, state.remainingLockMs(now))
    }

    @Test
    fun `the fifth wrong try starts a thirty second wait`() {
        var state = PinLockoutPolicy.State()
        repeat(5) { state = PinLockoutPolicy.onWrongPin(state, now) }
        assertTrue(state.isLocked(now))
        assertEquals(30_000L, state.remainingLockMs(now))
        assertEquals(0L, state.remainingLockMs(now + 30_000L))
        assertFalse(state.isLocked(now + 30_000L))
    }

    @Test
    fun `the wait doubles and stops at five minutes`() {
        assertEquals(30_000L, PinLockoutPolicy.cooldownFor(5))
        assertEquals(60_000L, PinLockoutPolicy.cooldownFor(6))
        assertEquals(120_000L, PinLockoutPolicy.cooldownFor(7))
        assertEquals(240_000L, PinLockoutPolicy.cooldownFor(8))
        assertEquals(300_000L, PinLockoutPolicy.cooldownFor(9))
        assertEquals(PinLockoutPolicy.MAX_COOLDOWN_MS, PinLockoutPolicy.cooldownFor(50))
        assertEquals(0L, PinLockoutPolicy.cooldownFor(3))
    }

    @Test
    fun `after ten wrong tries only the admin token gets back in`() {
        var state = PinLockoutPolicy.State()
        repeat(9) { state = PinLockoutPolicy.onWrongPin(state, now) }
        assertFalse(state.needsAdminToken())
        state = PinLockoutPolicy.onWrongPin(state, now)
        assertTrue(state.needsAdminToken())
    }

    @Test
    fun `a correct pin clears the count, and so does the admin token`() {
        var state = PinLockoutPolicy.State()
        repeat(6) { state = PinLockoutPolicy.onWrongPin(state, now) }
        val cleared = PinLockoutPolicy.onCorrectPin()
        assertEquals(0, cleared.wrongAttempts)
        assertFalse(cleared.isLocked(now))

        val recovered = PinLockoutPolicy.onAdminRecovery()
        assertEquals(0, recovered.wrongAttempts)
        assertFalse(recovered.isLocked(now))
        assertFalse(recovered.needsAdminToken())
    }

    @Test
    fun `the state survives a restart because it is plain data`() {
        // The caller writes these two numbers down; nothing about the lock lives only in memory.
        var state = PinLockoutPolicy.State()
        repeat(7) { state = PinLockoutPolicy.onWrongPin(state, now) }
        val restored = PinLockoutPolicy.State(wrongAttempts = state.wrongAttempts, lockedUntilMs = state.lockedUntilMs)
        assertEquals(state, restored)
        assertTrue(restored.isLocked(now))
        assertEquals(PinLockoutPolicy.cooldownFor(7), restored.remainingLockMs(now))
    }
}
