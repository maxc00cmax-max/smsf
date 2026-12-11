package com.example

import com.example.data.OfflineActivation
import com.example.data.OfflineActivationService
import com.example.data.OfflineRecovery
import com.example.security.OfflineEditionStore
import com.example.security.OfflineToken
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey

/**
 * The door into the offline edition.
 *
 * What would have to break for these tests to fail: an unsigned or foreign token opening the app, an
 * admin token opening the user app, activation not recording the edition (which is what freezes the
 * settings), or a build with no key accepting anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineActivationServiceTest {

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
    private val now = 1_700_000_000_000L
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

    private fun service(key: PublicKey? = keys.public) = OfflineActivationService(vault) { key }

    private fun token(kind: String = OfflineToken.KIND_USER, expiresAtMs: Long = now + 1_000_000L) =
        OfflineToken.encode(
            OfflineToken.Claims(
                kind = kind,
                deviceId = "device-1",
                issuedAtMs = now - 1_000L,
                expiresAtMs = expiresAtMs
            ),
            keys.private
        )

    @Test
    fun `a signed user token opens the edition and records it`() {
        val outcome = service().activate(token(), now)
        assertTrue(outcome.toString(), outcome is OfflineActivation.Activated)
        assertTrue(OfflineEditionStore(vault).isOfflineEdition())
        assertTrue(OfflineEditionStore(vault).settingsFrozen())
    }

    @Test
    fun `an admin token does not open the app`() {
        val outcome = service().activate(token(kind = OfflineToken.KIND_ADMIN), now)
        assertTrue(outcome.toString(), outcome is OfflineActivation.Rejected)
        assertFalse(OfflineEditionStore(vault).isOfflineEdition())
    }

    @Test
    fun `a build with no key opens nothing`() {
        val outcome = service(key = null).activate(token(), now)
        assertTrue(outcome.toString(), outcome is OfflineActivation.Rejected)
        assertFalse(OfflineEditionStore(vault).isOfflineEdition())
    }

    @Test
    fun `another key's token opens nothing`() {
        val foreign = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val outcome = service(key = foreign.public).activate(token(), now)
        assertTrue(outcome.toString(), outcome is OfflineActivation.Rejected)
    }

    @Test
    fun `something that is not an offline token is left to the other activation path`() {
        assertEquals(OfflineActivation.NotAnOfflineToken, service().activate("HF1.something", now))
        assertEquals(OfflineActivation.NotAnOfflineToken, service().activate("", now))
    }

    @Test
    fun `an admin token is the only thing that recovers a forgotten pin`() {
        val admin = service().recoverWithAdmin(token(kind = OfflineToken.KIND_ADMIN), now)
        assertTrue(admin.toString(), admin is OfflineRecovery.Accepted)

        val userToken = service().recoverWithAdmin(token(kind = OfflineToken.KIND_USER), now)
        assertTrue("a user token must not open the lock screen", userToken is OfflineRecovery.Rejected)

        val foreignKey = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val foreign = service(key = foreignKey.public)
            .recoverWithAdmin(token(kind = OfflineToken.KIND_ADMIN), now)
        assertTrue(foreign.toString(), foreign is OfflineRecovery.Rejected)
    }
}
