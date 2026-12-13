package com.example

import com.example.data.DestinationLockPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round one: the destination list locks with the rest of the settings.
 *
 * What would have to break for these tests to fail: a locked phone still accepting a destination
 * change from whoever is holding it, or the admin token stopping being the way through, which is the
 * only door she named for changing a shop's number after it is running.
 */
class DestinationLockPolicyTest {

    @Test
    fun `an unlocked phone accepts destination changes`() {
        assertTrue(DestinationLockPolicy.canChange(settingsLocked = false, adminSessionActive = false))
    }

    @Test
    fun `a locked phone refuses them from anyone holding it`() {
        assertFalse(DestinationLockPolicy.canChange(settingsLocked = true, adminSessionActive = false))
    }

    @Test
    fun `the admin token stays the way through`() {
        assertTrue(DestinationLockPolicy.canChange(settingsLocked = true, adminSessionActive = true))
    }
}
