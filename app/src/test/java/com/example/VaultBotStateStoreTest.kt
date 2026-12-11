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
 * The poll loop's memory: the offset, the approved money chat and an armed reset survive a restart,
 * one bot never reads another's, the armed reset belongs to one chat and one sender, and the raw bot
 * token never becomes a storage key.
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
    fun `two bots do not share an offset, an owner chat or a pending reset`() {
        store.saveOffset("token-a", 10L)
        store.saveOffset("token-b", 99L)
        assertEquals(10L, store.offset("token-a"))
        assertEquals(99L, store.offset("token-b"))

        assertTrue(store.approveOwnerChat("token-a", "555"))
        assertNull(store.ownerChat("token-b"))

        store.savePendingReset(
            "token-a",
            "555",
            "42",
            MoneyBotRouter.PendingReset(VfCashParser.Direction.SENT, 5_000L)
        )
        assertNull(store.pendingReset("token-b", "555", "42"))
        assertEquals(VfCashParser.Direction.SENT, store.pendingReset("token-a", "555", "42")?.direction)
    }

    @Test
    fun `an armed reset belongs to one chat and one sender`() {
        store.savePendingReset(
            "token-a",
            "555",
            "42",
            MoneyBotRouter.PendingReset(VfCashParser.Direction.RECEIVED, 1_234L)
        )
        val restored = VaultBotStateStore(vault).pendingReset("token-a", "555", "42")!!
        assertEquals(VfCashParser.Direction.RECEIVED, restored.direction)
        assertEquals(1_234L, restored.askedAtMs)

        assertNull("another chat must not see it", store.pendingReset("token-a", "-100777", "42"))
        assertNull("another sender must not see it", store.pendingReset("token-a", "555", "99"))

        store.clearPendingReset("token-a", "555", "42")
        assertNull(store.pendingReset("token-a", "555", "42"))
    }

    @Test
    fun `only a private chat can be approved for money`() {
        assertFalse("a group id must be refused", store.approveOwnerChat("token-a", "-100777"))
        assertNull(store.ownerChat("token-a"))

        assertFalse("nonsense must be refused", store.approveOwnerChat("token-a", "not-a-chat"))
        assertNull(store.ownerChat("token-a"))

        assertTrue(store.approveOwnerChat("token-a", "555"))
        assertEquals("555", store.ownerChat("token-a")?.chatId)
    }

    @Test
    fun `the raw bot token is never used as a storage key`() {
        store.saveOffset("123456789:AAsecretTokenValue", 7L)
        store.approveOwnerChat("123456789:AAsecretTokenValue", "555")
        val keys = vault.values.keys
        assertTrue(keys.isNotEmpty())
        for (key in keys) {
            assertFalse(key, key.contains("123456789"))
            assertFalse(key, key.contains("secretTokenValue"))
        }
        assertTrue(keys.any { it.startsWith("bot_offset_") })
        assertTrue(keys.any { it.startsWith("bot_owner_") })
    }
}
