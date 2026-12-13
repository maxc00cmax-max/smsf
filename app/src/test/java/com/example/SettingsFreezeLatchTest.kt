package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SettingsFreezePolicy
import com.example.data.SettingsLockStore
import com.example.security.KeystoreVault
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Round one: the settings lock in the build that ships.
 *
 * What would have to break for these tests to fail: the latch setting before a destination is ready
 * or before a message has actually gone out (which would ship a shop owner an app she cannot
 * configure), the latch clearing once set (her rule is one-way: no destination change, no new PIN, no
 * admin recovery reopens it), or the no-login build gaining a latch it was never asked for.
 *
 * The offline edition's own rule is unchanged and still covered by SettingsFreezeTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsFreezeLatchTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun store() = SettingsLockStore(KeystoreVault(context))

    @Test
    fun `the latch waits for a live licence, a ready destination and a message that went out`() {
        assertFalse(
            "no latch without a licence",
            SettingsFreezePolicy.shouldLatch(true, false, true, 5, false)
        )
        assertFalse(
            "no latch before a destination is ready",
            SettingsFreezePolicy.shouldLatch(true, true, false, 5, false)
        )
        assertFalse(
            "no latch before a message has gone out",
            SettingsFreezePolicy.shouldLatch(true, true, true, 0, false)
        )
        assertTrue(
            "set up and proven: this is the moment",
            SettingsFreezePolicy.shouldLatch(true, true, true, 1, false)
        )
    }

    @Test
    fun `the no-login build never latches`() {
        assertFalse(SettingsFreezePolicy.shouldLatch(false, true, true, 99, false))
    }

    @Test
    fun `once latched it stays latched`() {
        val lock = store()
        assertFalse("a fresh phone is not locked", lock.locked())
        lock.latch(nowMs = 1_000L)
        assertTrue("the latch sets", lock.locked())
        val first = lock.latchedAtMs()
        lock.latch(nowMs = 2_000L)
        assertTrue("the latch never moves once set", lock.latchedAtMs() == first)
        assertTrue("and it never clears", lock.locked())
    }
}
