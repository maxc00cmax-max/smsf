package com.example.data

import com.example.security.OfflineEditionStore
import com.example.security.VaultStore

/**
 * The settings lock, in one place: the offline edition's own rule, and the gated build's one-way
 * latch.
 *
 * The latch is set once the shop is set up and proven (see [SettingsFreezePolicy]) and there is no
 * clear on purpose: her rule is that once the app is running nobody changes the settings, so no code
 * path may unlock it again.
 */
class SettingsLockStore(private val vault: VaultStore) {

    /** When the one-way latch was set. Zero means it never was. */
    fun latchedAtMs(): Long = vault.getLong(KEY_SETTINGS_LOCKED_AT, 0L)

    fun latch(nowMs: Long = System.currentTimeMillis()) {
        if (latchedAtMs() > 0L) return
        vault.putLong(KEY_SETTINGS_LOCKED_AT, nowMs)
    }

    /** Whether her own saves are refused right now. */
    fun locked(): Boolean = SettingsFreezePolicy.frozen(
        offlineFrozen = OfflineEditionStore(vault).settingsFrozen(),
        gatedLatched = latchedAtMs() > 0L
    )

    private companion object {
        const val KEY_SETTINGS_LOCKED_AT = "settings_locked_at_ms"
    }
}
