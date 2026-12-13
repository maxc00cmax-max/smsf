package com.example

import com.example.data.ForwardingConfig
import com.example.data.OfflineExpiryEnforcer
import com.example.data.OfflineLaunchGate
import com.example.security.OfflineEditionStore
import com.example.security.VaultStore
import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Round four: the edges and the failures.
 *
 * What would have to break for these tests to fail:
 * - an activated offline install whose stored expiry is zero or missing running for ever, because
 *   zero was read as "no expiry" instead of as a corrupted value (activation refuses a user token
 *   without a date, so zero can only mean the value was lost);
 * - a money message in digits this app does not read being silently dropped instead of counted as
 *   unreadable, which would make a total quietly wrong rather than openly incomplete;
 * - a message whose transaction line is not the first line being read as a different movement.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoundFourEdgeAuditTest {

    private class MemoryVault : VaultStore {
        val values = mutableMapOf<String, String>()
        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getString(key: String): String? = values[key]

        override fun putLong(key: String, value: Long) {
            values[key] = value.toString()
        }

        override fun getLong(key: String, defaultValue: Long): Long =
            values[key]?.toLongOrNull() ?: defaultValue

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

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun `an offline edition with no recorded expiry is treated as run out, not as never ending`() {
        val vault = MemoryVault()
        val edition = OfflineEditionStore(vault)
        // Activate with a zero expiry, which is what a cleared or corrupted value looks like.
        edition.activate(deviceId = "pilot", expiresAtMs = 0L, openedAtMs = now)

        var enabled = true
        val enforcer = OfflineExpiryEnforcer(
            edition = edition,
            currentConfig = { ForwardingConfig(isForwardingEnabled = enabled) },
            saveConfig = { enabled = it.isForwardingEnabled },
            nowMs = { now }
        )
        assertNotNull(enforcer.enforce())
        assertFalse("forwarding must stop when the expiry is unreadable", enabled)
    }

    @Test
    fun `a healthy offline edition with a live token is left alone`() {
        val vault = MemoryVault()
        val edition = OfflineEditionStore(vault)
        edition.activate(deviceId = "pilot", expiresAtMs = now + 30 * day, openedAtMs = now)

        var enabled = true
        val enforcer = OfflineExpiryEnforcer(
            edition = edition,
            currentConfig = { ForwardingConfig(isForwardingEnabled = enabled) },
            saveConfig = { enabled = it.isForwardingEnabled },
            nowMs = { now }
        )
        assertEquals(null, enforcer.enforce())
        assertTrue(enabled)
    }

    @Test
    fun `the renewal screen comes up for a lost expiry as well as a lapsed one`() {
        assertTrue(OfflineLaunchGate.renewalDueForEdition(expiresAtMs = 0L, nowMs = now))
        assertTrue(OfflineLaunchGate.renewalDueForEdition(expiresAtMs = now - 8 * day, nowMs = now))
        assertFalse(OfflineLaunchGate.renewalDueForEdition(expiresAtMs = now + day, nowMs = now))
    }

    @Test
    fun `a money message in digits this app does not read is counted, not guessed and not dropped`() {
        // Arabic-Indic digits: the formats it reads use ASCII digits, so this must be unreadable.
        val body = "تم تحويل ٥٩٠ جنيه لرقم ٠١٠١٢٣٤٥٦٧٨ مصاريف الخدمة ١ جنيه"
        val result = VfCashParser.parse(body)
        assertTrue(result is VfCashParser.Result.Unknown)
    }

    @Test
    fun `a message whose transaction line is not the first line is not read as a different movement`() {
        val body = "فودافون كاش\nتم تحويل 590 جنيه لرقم 01012345678 مصاريف الخدمة 1 جنيه"
        val result = VfCashParser.parse(body)
        // Either it reads the same movement or it refuses; what must never happen is a different amount.
        if (result is VfCashParser.Result.Money) {
            assertEquals(59_000L, result.movement.amountMinor)
        } else {
            assertTrue(result is VfCashParser.Result.Unknown)
        }
    }

    @Test
    fun `an empty body and a body of spaces are both unreadable rather than money`() {
        assertTrue(VfCashParser.parse("") is VfCashParser.Result.Unknown)
        assertTrue(VfCashParser.parse("   \n\t  ") is VfCashParser.Result.Unknown)
    }
}
