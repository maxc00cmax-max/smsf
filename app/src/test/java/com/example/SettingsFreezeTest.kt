package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChannelSelection
import com.example.data.SaveOrigin
import com.example.data.SecurityRepository
import com.example.security.KeystoreVault
import com.example.security.OfflineEditionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The freeze she asked for: after the offline edition is activated and opened, nobody changes the
 * settings.
 *
 * What would have to break for these tests to fail: her own save being accepted after activation, the
 * app's own safety write being blocked (which would leave a frozen install forwarding with nowhere to
 * deliver), or a save being refused before the edition was ever activated.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsFreezeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    // One vault instance shared by the repository and the edition store, the way the app wires them.
    private val vault = KeystoreVault(context)

    private fun repo() = SecurityRepository(context, vault = vault)

    @Test
    fun `settings save normally before the offline edition exists`() {
        val repository = repo()
        assertTrue(repository.saveForwardingConfig(repository.getForwardingConfig().copy(sectionName = "بنك")))
        assertEquals("بنك", repository.getForwardingConfig().sectionName)
    }

    @Test
    fun `her own change is refused once the edition is activated and opened`() {
        val repository = repo()
        repository.saveForwardingConfig(repository.getForwardingConfig().copy(sectionName = "قبل"))
        OfflineEditionStore(vault).activate("device-1", 0L, 1_000L)

        assertFalse(repository.saveForwardingConfig(repository.getForwardingConfig().copy(sectionName = "بعد")))
        assertEquals("قبل", repository.getForwardingConfig().sectionName)
    }

    @Test
    fun `the app's own safety write still goes through when the settings are frozen`() {
        val repository = repo()
        OfflineEditionStore(vault).activate("device-1", 0L, 1_000L)
        repository.saveForwardingConfig(
            repository.getForwardingConfig().copy(isForwardingEnabled = true),
            SaveOrigin.INTERNAL
        )

        val stopped = repository.getForwardingConfig().copy(isForwardingEnabled = false)
        assertTrue(repository.saveForwardingConfig(stopped, SaveOrigin.INTERNAL))
        assertFalse(repository.getForwardingConfig().isForwardingEnabled)
    }

    @Test
    fun `the retention window cannot be shortened from a locked phone`() {
        // Round seven: a locked phone must not be able to change how long bodies are kept. The save is
        // refused and the stored window stays what it was, so the chip on screen cannot show a value
        // the app never accepted.
        val repository = repo()
        repository.saveForwardingConfig(repository.getForwardingConfig().copy(bodyRetentionDays = 30))
        OfflineEditionStore(vault).activate("device-1", 0L, 1_000L)

        assertFalse(
            repository.saveForwardingConfig(repository.getForwardingConfig().copy(bodyRetentionDays = 1))
        )
        assertEquals(30, repository.getForwardingConfig().bodyRetentionDays)
    }

    @Test
    fun `the channel choice cannot be changed from a locked phone`() {
        // Round eight: the same rule as the retention window. A refused save leaves the stored choice
        // alone, and the screen reads the stored choice, so a locked phone never shows a channel the
        // app did not accept.
        val repository = repo()
        repository.saveForwardingConfig(
            repository.getForwardingConfig().copy(channelSelection = ChannelSelection.SMS_ONLY)
        )
        OfflineEditionStore(vault).activate("device-1", 0L, 1_000L)

        assertFalse(
            repository.saveForwardingConfig(
                repository.getForwardingConfig().copy(channelSelection = ChannelSelection.BOTH)
            )
        )
        assertEquals(ChannelSelection.SMS_ONLY, repository.getForwardingConfig().channelSelection)
    }
}
