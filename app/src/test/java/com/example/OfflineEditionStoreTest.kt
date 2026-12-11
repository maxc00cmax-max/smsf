package com.example

import com.example.security.OfflineEditionStore
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The offline edition's state: the edition itself, the PIN, and the freeze that follows from them.
 *
 * What would have to break for these tests to fail: the PIN being stored in a form anyone can read, a
 * wrong or badly shaped PIN being accepted, the freeze being reported before the app was activated and
 * opened, or a copied vault handing over the PIN without the PIN.
 */
class OfflineEditionStoreTest {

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
    private val store = OfflineEditionStore(vault)

    @Test
    fun `nothing is frozen before the edition is activated`() {
        assertFalse(store.isOfflineEdition())
        assertFalse(store.settingsFrozen())
        assertFalse(store.hasPin())
    }

    @Test
    fun `activation records the edition and freezes the settings`() {
        store.activate(deviceId = "device-1", expiresAtMs = 5_000L, openedAtMs = 1_000L)
        assertTrue(store.isOfflineEdition())
        assertTrue(store.settingsFrozen())
        assertEquals("device-1", store.deviceId())
        assertEquals(5_000L, store.expiresAtMs())
        assertEquals(1_000L, store.openedAtMs())
    }

    @Test
    fun `the pin is checked by value and never stored as typed`() {
        assertTrue(store.setPin("123456"))
        assertTrue(store.hasPin())
        assertTrue(store.verifyPin("123456"))
        assertFalse(store.verifyPin("123457"))
        for (value in vault.values.values) {
            assertFalse("the PIN must not appear in the vault as typed", value.contains("123456"))
        }
    }

    @Test
    fun `only six digits can become a pin`() {
        assertFalse(store.setPin("12345"))
        assertFalse(store.setPin("1234567"))
        assertFalse(store.setPin("12a456"))
        assertFalse(store.setPin(""))
        assertFalse(store.hasPin())

        assertFalse(store.verifyPin("12345"))
        assertFalse(store.verifyPin("abcdef"))
    }

    @Test
    fun `a pin set once is not replaced by a malformed attempt`() {
        assertTrue(store.setPin("111222"))
        assertFalse(store.setPin("12345"))
        assertTrue(store.verifyPin("111222"))
        assertFalse(store.verifyPin("12345"))
    }

    @Test
    fun `clearing the pin leaves the edition frozen`() {
        store.activate("device-1", 5_000L, 1_000L)
        assertTrue(store.setPin("654321"))
        store.clearPin()
        assertFalse(store.hasPin())
        assertFalse(store.verifyPin("654321"))
        assertTrue(store.settingsFrozen())
        assertNull(vault.getString("offline_pin_hash"))
    }
}
