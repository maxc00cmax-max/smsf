package com.example

import com.example.data.VaultBotStateStore
import com.example.security.OfflineEditionStore
import com.example.security.VaultStore
import com.example.sms.MoneyBotRouter
import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round three: the edges and the failure paths.
 *
 * What would have to break for these tests to fail: a PIN typed in Arabic-Indic digits not opening
 * when the same number is typed in ASCII, a corrupted stored state throwing instead of failing
 * closed, a corrupted offset turning into a wrong offset, or a malformed PIN being accepted.
 */
class Round3EdgeCaseAuditTest {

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

    @Test
    fun `a pin typed in arabic-indic digits opens with the same number in ascii`() {
        val edition = OfflineEditionStore(vault)
        assertTrue(edition.setPin("١٢٣٤٥٦"))
        assertTrue("the same number, typed the other way", edition.verifyPin("123456"))
        assertTrue("and the other way round", edition.verifyPin("١٢٣٤٥٦"))
        assertFalse(edition.verifyPin("123457"))
    }

    @Test
    fun `a corrupted armed reset fails closed instead of throwing`() {
        val store = VaultBotStateStore(vault)
        store.savePendingReset("tok", "555", "42", MoneyBotRouter.PendingReset(VfCashParser.Direction.SENT, 1L))
        for (key in vault.values.keys.toList()) {
            vault.values[key] = "not-a-real-value"
        }
        assertNull(store.pendingReset("tok", "555", "42"))
    }

    @Test
    fun `a corrupted offset becomes zero, not a wrong offset`() {
        val store = VaultBotStateStore(vault)
        store.saveOffset("tok", 500L)
        for (key in vault.values.keys.toList()) {
            vault.values[key] = "not-a-real-value"
        }
        assertEquals(0L, store.offset("tok"))
    }

    @Test
    fun `a pin of the wrong length is refused before anything is stored`() {
        val edition = OfflineEditionStore(vault)
        assertFalse(edition.setPin("12345"))
        assertFalse(edition.setPin("1234567"))
        assertFalse(edition.hasPin())
        assertTrue(vault.values.isEmpty())
    }
}
