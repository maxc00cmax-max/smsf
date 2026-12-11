package com.example

import com.example.data.ForwardingConfig
import com.example.data.OfflineExpiryEnforcer
import com.example.security.OfflineEditionStore
import com.example.security.OfflineExpiryPolicy
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round two, security: the expiry applied to a running app.
 *
 * What would have to break for these tests to fail: forwarding surviving a week past the token's
 * expiry, the warning being shown more than once a day, a stop being blocked by the settings freeze,
 * or a normal (non offline) install being affected at all.
 */
class OfflineExpiryEnforcerTest {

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

    private val day = 24L * 60L * 60L * 1000L
    private val vault = MemoryVault()
    private val edition = OfflineEditionStore(vault)
    private var now = 1_700_000_000_000L
    private var saved: ForwardingConfig? = null

    private fun enforcer() = OfflineExpiryEnforcer(
        edition = edition,
        currentConfig = { ForwardingConfig(isForwardingEnabled = true) },
        saveConfig = { saved = it },
        nowMs = { now }
    )

    @Test
    fun `a normal install is left alone`() {
        assertNull(enforcer().enforce())
        assertNull(saved)
    }

    @Test
    fun `a live token says nothing`() {
        edition.activate("device-1", now + 30 * day, now)
        assertNull(enforcer().enforce())
        assertNull(saved)
    }

    @Test
    fun `the grace window warns once a day and keeps forwarding`() {
        edition.activate("device-1", now, now)
        assertEquals(OfflineExpiryPolicy.WARNING, enforcer().enforce())
        assertNull("not again the same day", enforcer().enforce())
        assertNull(saved)

        now += day
        assertEquals(OfflineExpiryPolicy.WARNING, enforcer().enforce())
        assertNull("still forwarding inside the grace window", saved)
    }

    @Test
    fun `a week past expiry stops forwarding and keeps everything else`() {
        edition.activate("device-1", now, now)
        now += 8 * day
        assertEquals(OfflineExpiryPolicy.STOPPED, enforcer().enforce())
        assertFalse(saved?.isForwardingEnabled ?: true)
    }

    @Test
    fun `the stop goes through even though the settings are frozen`() {
        edition.activate("device-1", now, now)
        assertTrue("the settings are frozen in this edition", edition.settingsFrozen())
        now += 8 * day
        assertEquals(OfflineExpiryPolicy.STOPPED, enforcer().enforce())
        assertFalse(saved?.isForwardingEnabled ?: true)
    }
}
