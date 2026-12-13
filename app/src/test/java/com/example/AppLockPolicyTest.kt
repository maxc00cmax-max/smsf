package com.example

import com.example.data.AppLockPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round three: the lock button locks.
 *
 * What would have to break for these tests to fail: a tap on the lock icon on a phone with a PIN
 * ending the session instead of showing the PIN screen, which would cost a shop owner a trip to the
 * admin for a new token every time she locked her own phone.
 */
class AppLockPolicyTest {

    @Test
    fun `with a PIN the button locks to the PIN and keeps the licence`() {
        assertEquals(AppLockPolicy.Action.LOCK_TO_PIN, AppLockPolicy.action(hasPin = true))
    }

    @Test
    fun `without a PIN the button keeps its older meaning and ends the session`() {
        assertEquals(AppLockPolicy.Action.END_SESSION, AppLockPolicy.action(hasPin = false))
    }
}
