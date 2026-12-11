package com.example

import com.example.data.VaultBotStateStore
import com.example.security.VaultStore
import com.example.sms.MoneyBotRouter
import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The poll loop's memory: the offset and an armed reset survive a restart, two bots never share
 * either, and the raw token never becomes a storage key.
 */
class VaultBotStateStoreTest {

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
    private val store = VaultBotStateStore(vault)

    @Test
    fun `the offset survives a restart and starts at zero`() {
        assertEquals(0L, store.offset("token-a"))
        store.saveOffset("token-a", 42L)
        assertEquals(42L, VaultBotStateStore(vault).offset("token-a"))
    }

    @Test
    fun `two bots do not share an offset or a pending reset`() {
        store.saveOffset("token-a", 10L)
        store.saveOffset("token-b", 99L)
        assertEquals(10L, store.offset("token-a"))
        assertEquals(99L, store.offset("token-b"))

        store.savePendingReset("token-a", MoneyBotRouter.PendingReset(VfCashParser.Direction.SENT, 5_000L))
        assertNull(store.pendingReset("token-b"))
        assertEquals(VfCashParser.Direction.SENT, store.pendingReset("token-a")?.direction)
    }

    @Test
    fun `an armed reset is remembered with the direction and the time it was asked`() {
        store.savePendingReset("token-a", MoneyBotRouter.PendingReset(VfCashParser.Direction.RECEIVED, 1_234L))
        val restored = VaultBotStateStore(vault).pendingReset("token-a")!!
        assertEquals(VfCashParser.Direction.RECEIVED, restored.direction)
        assertEquals(1_234L, restored.askedAtMs)

        store.clearPendingReset("token-a")
        assertNull(store.pendingReset("token-a"))
    }

    @Test
    fun `the raw bot token is never used as a storage key`() {
        store.saveOffset("123456789:AAsecretTokenValue", 7L)
        assertEquals(1, vault.values.size)
        val key = vault.values.keys.first()
        assertFalse(key, key.contains("123456789"))
        assertFalse(key, key.contains("secretTokenValue"))
        assertTrue(key.startsWith("bot_offset_"))
    }
}
