package com.example

import com.example.security.HeartbeatDecision
import com.example.security.LicenseHeartbeatPolicy
import com.example.security.LicenseHeartbeatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that decides whether a paying shop keeps forwarding.
 *
 * Both mistakes are expensive: blocking a shop that lost internet stops its payments, and
 * letting a revoked licence keep forwarding is the hole this whole heartbeat exists to close.
 */
class LicenseHeartbeatPolicyTest {

    private val hour = 60L * 60L * 1000L
    private val now = 1_000L * hour

    private fun state(
        lastStatus: String = LicenseHeartbeatState.STATUS_ACTIVE,
        successAgeHours: Long = 1L,
        lastAttemptAgeHours: Long = 1L
    ) = LicenseHeartbeatState(
        lastAttemptAtMs = now - lastAttemptAgeHours * hour,
        lastSuccessAtMs = if (successAgeHours < 0) 0L else now - successAgeHours * hour,
        lastStatus = lastStatus
    )

    @Test
    fun `a confirmed active licence proceeds`() {
        assertEquals(
            HeartbeatDecision.PROCEED,
            LicenseHeartbeatPolicy.decide(state(), now, serverConfigured = true)
        )
    }

    @Test
    fun `a revoked licence stops forwarding immediately`() {
        assertEquals(
            HeartbeatDecision.BLOCK_REVOKED,
            LicenseHeartbeatPolicy.decide(
                state(lastStatus = LicenseHeartbeatState.STATUS_REVOKED),
                now,
                serverConfigured = true
            )
        )
    }

    @Test
    fun `an unknown token on the server counts as revoked`() {
        assertEquals(
            HeartbeatDecision.BLOCK_REVOKED,
            LicenseHeartbeatPolicy.decide(
                state(lastStatus = LicenseHeartbeatState.STATUS_LOCKED),
                now,
                serverConfigured = true
            )
        )
    }

    @Test
    fun `an expired licence stops forwarding`() {
        assertEquals(
            HeartbeatDecision.BLOCK_EXPIRED,
            LicenseHeartbeatPolicy.decide(
                state(lastStatus = LicenseHeartbeatState.STATUS_EXPIRED),
                now,
                serverConfigured = true
            )
        )
    }

    @Test
    fun `a lost connection is tolerated inside the grace window`() {
        // The last answer was "active" and it is 40 hours old: the shop keeps forwarding.
        assertEquals(
            HeartbeatDecision.PROCEED,
            LicenseHeartbeatPolicy.decide(
                state(successAgeHours = 40L, lastAttemptAgeHours = 1L),
                now,
                serverConfigured = true
            )
        )
        // Same age, but the last answer was never a clean active: still allowed, visibly offline.
        assertEquals(
            HeartbeatDecision.PROCEED_OFFLINE,
            LicenseHeartbeatPolicy.decide(
                state(lastStatus = LicenseHeartbeatState.STATUS_UNKNOWN, successAgeHours = 40L),
                now,
                serverConfigured = true
            )
        )
    }

    @Test
    fun `staying unreachable past seventy two hours stops forwarding`() {
        val justInside = state(successAgeHours = 71L)
        val justOutside = state(successAgeHours = 73L)
        assertEquals(HeartbeatDecision.PROCEED, LicenseHeartbeatPolicy.decide(justInside, now, true))
        assertEquals(HeartbeatDecision.BLOCK_UNVERIFIED, LicenseHeartbeatPolicy.decide(justOutside, now, true))
    }

    @Test
    fun `a licence that never reached the server is not blocked`() {
        assertEquals(
            HeartbeatDecision.PROCEED_OFFLINE,
            LicenseHeartbeatPolicy.decide(
                LicenseHeartbeatState(lastStatus = LicenseHeartbeatState.STATUS_UNKNOWN),
                now,
                serverConfigured = true
            )
        )
    }

    @Test
    fun `a phone with no backend configured keeps working`() {
        val revoked = state(lastStatus = LicenseHeartbeatState.STATUS_REVOKED)
        assertEquals(
            HeartbeatDecision.PROCEED,
            LicenseHeartbeatPolicy.decide(revoked, now, serverConfigured = false)
        )
    }

    @Test
    fun `the next check is due after the interval and not before`() {
        val fresh = state(lastAttemptAgeHours = 0L)
        assertFalse(LicenseHeartbeatPolicy.isDue(fresh, now))
        assertTrue(LicenseHeartbeatPolicy.isDue(state(lastAttemptAgeHours = 7L), now))
        assertTrue("a licence that was never checked is due", LicenseHeartbeatPolicy.isDue(LicenseHeartbeatState(), now))
    }

    @Test
    fun `the interval carries a bounded jitter`() {
        val shortest = LicenseHeartbeatPolicy.nextDelayMs(0.0)
        val middle = LicenseHeartbeatPolicy.nextDelayMs(0.5)
        val longest = LicenseHeartbeatPolicy.nextDelayMs(0.999)

        assertEquals(LicenseHeartbeatPolicy.INTERVAL_MS - LicenseHeartbeatPolicy.MAX_JITTER_MS, shortest)
        assertEquals(LicenseHeartbeatPolicy.INTERVAL_MS, middle)
        assertTrue(longest < LicenseHeartbeatPolicy.INTERVAL_MS + LicenseHeartbeatPolicy.MAX_JITTER_MS)
        assertTrue(longest > middle)
        assertEquals("out of range input is clamped", shortest, LicenseHeartbeatPolicy.nextDelayMs(-5.0))
    }

    @Test
    fun `only the blocking verdicts stop the queue`() {
        assertFalse(LicenseHeartbeatPolicy.stopsForwarding(HeartbeatDecision.PROCEED))
        assertFalse(LicenseHeartbeatPolicy.stopsForwarding(HeartbeatDecision.PROCEED_OFFLINE))
        assertTrue(LicenseHeartbeatPolicy.stopsForwarding(HeartbeatDecision.BLOCK_REVOKED))
        assertTrue(LicenseHeartbeatPolicy.stopsForwarding(HeartbeatDecision.BLOCK_EXPIRED))
        assertTrue(LicenseHeartbeatPolicy.stopsForwarding(HeartbeatDecision.BLOCK_UNVERIFIED))
    }

    @Test
    fun `every verdict has its own arabic sentence`() {
        val messages = HeartbeatDecision.entries.map { LicenseHeartbeatPolicy.reasonArabic(it) }
        messages.forEach { assertTrue(it.isNotBlank()) }
        assertEquals(HeartbeatDecision.entries.size, messages.toSet().size)
    }
}
