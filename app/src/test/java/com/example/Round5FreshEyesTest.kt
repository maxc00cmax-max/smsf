package com.example

import com.example.data.LicenseSessionState
import com.example.data.OfflineLicence
import com.example.security.OfflineEditionStore
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round five, fresh eyes: the offline edition is its own authority.
 *
 * What would have to break for these tests to fail: a normal install suddenly reporting an offline
 * licence, an activated offline edition reporting no licence at all (which would make the forwarding
 * drain fail every message as unlicensed), an expired offline token still reporting a live licence,
 * or the offline session asking for a server heartbeat it has no way to answer.
 */
class Round5FreshEyesTest {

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
    private val now = 1_700_000_000_000L
    private val vault = MemoryVault()

    @Test
    fun `a normal install has no offline licence`() {
        assertNull(OfflineLicence.session(vault, now))
    }

    @Test
    fun `an activated offline edition is licensed without a licence token`() {
        OfflineEditionStore(vault).activate("device-1", now + 30 * day, now)
        val session = OfflineLicence.session(vault, now)
        assertTrue(session.toString(), session is LicenseSessionState.ActiveUser)
        val active = session as LicenseSessionState.ActiveUser
        assertEquals(now + 30 * day, active.expiresAtMs)
        assertTrue("no server to check with", active.isUngated)
        assertFalse("the session names where it came from", active.token.isEmpty())
    }

    @Test
    fun `an expired offline token is not a licence any more`() {
        OfflineEditionStore(vault).activate("device-1", now, now)
        assertEquals(LicenseSessionState.Locked, OfflineLicence.session(vault, now + 8 * day))
    }

    @Test
    fun `a token issued without an expiry is licensed indefinitely`() {
        OfflineEditionStore(vault).activate("device-1", 0L, now)
        val session = OfflineLicence.session(vault, now + 900 * day)
        assertTrue(session.toString(), session is LicenseSessionState.ActiveUser)
        assertEquals(Long.MAX_VALUE, (session as LicenseSessionState.ActiveUser).expiresAtMs)
    }
}
