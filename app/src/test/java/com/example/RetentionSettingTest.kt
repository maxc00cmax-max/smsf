package com.example

import com.example.data.RetentionPolicy
import com.example.data.SecurityRepository
import com.example.security.PinLockoutPolicy
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The retention window is a real setting now, so it has to survive the round trip through the
 * encrypted configuration. A value that is stored but never read back would look set in the app and
 * keep the default on the phone, which is the worst of both.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RetentionSettingTest {

    /** The same surface the encrypted vault exposes, without the keystore. */
    private class MemoryVault : VaultStore {
        private val values = mutableMapOf<String, Any>()

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getString(key: String): String? = values[key] as? String

        override fun putLong(key: String, value: Long) {
            values[key] = value
        }

        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue

        override fun putInt(key: String, value: Int) {
            values[key] = value
        }

        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue

        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key] as? Boolean ?: defaultValue

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun flushWrites(): Boolean = true
    }

    private fun repository() = SecurityRepository(RuntimeEnvironment.getApplication(), MemoryVault())

    @Test
    fun `the chosen window is what the config reads back`() {
        val repo = repository()
        repo.saveForwardingConfig(repo.getForwardingConfig().copy(bodyRetentionDays = 3))
        assertEquals(3, repo.getForwardingConfig().bodyRetentionDays)
    }

    @Test
    fun `the default is the policy default until something sets it`() {
        assertEquals(RetentionPolicy.DEFAULT_RETENTION_DAYS, repository().getForwardingConfig().bodyRetentionDays)
    }

    @Test
    fun `a value outside the policy is clamped before it is stored`() {
        val repo = repository()
        repo.saveForwardingConfig(repo.getForwardingConfig().copy(bodyRetentionDays = 0))
        assertEquals(RetentionPolicy.MIN_RETENTION_DAYS, repo.getForwardingConfig().bodyRetentionDays)
        repo.saveForwardingConfig(repo.getForwardingConfig().copy(bodyRetentionDays = 5_000))
        assertEquals(RetentionPolicy.MAX_RETENTION_DAYS, repo.getForwardingConfig().bodyRetentionDays)
    }

    @Test
    fun `the pin lockout state is written down, so a restart does not clear it`() {
        val repo = repository()
        val now = 1_700_000_000_000L
        var state = PinLockoutPolicy.State()
        repeat(6) { state = PinLockoutPolicy.onWrongPin(state, now) }
        repo.savePinLockoutState(state)

        val restored = repo.pinLockoutState()
        assertEquals(6, restored.wrongAttempts)
        assertEquals(state.lockedUntilMs, restored.lockedUntilMs)
        assertTrue(restored.isLocked(now))
        assertEquals(PinLockoutPolicy.cooldownFor(6), restored.remainingLockMs(now))
    }

    @Test
    fun `a fresh install has no lockout to resume`() {
        val state = repository().pinLockoutState()
        assertEquals(0, state.wrongAttempts)
        assertEquals(0L, state.lockedUntilMs)
    }

    @Test
    fun `the pruner cutoff moves with the stored window`() {
        val now = 100L * RetentionPolicy.DAY_MS
        assertEquals(99L * RetentionPolicy.DAY_MS, RetentionPolicy.cutoffMs(now, 1))
        assertEquals(97L * RetentionPolicy.DAY_MS, RetentionPolicy.cutoffMs(now, 3))
        assertEquals(93L * RetentionPolicy.DAY_MS, RetentionPolicy.cutoffMs(now, 7))
        assertEquals(70L * RetentionPolicy.DAY_MS, RetentionPolicy.cutoffMs(now, 30))
    }
}
