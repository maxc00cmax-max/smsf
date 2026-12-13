package com.example.data

import com.example.security.OfflineEditionStore
import com.example.security.OfflineExpiryPolicy

/**
 * Applies the token's expiry to a running app, not only to a screen.
 *
 * The licence path already stops a shop's queue when it lapses; the offline edition had an expiry in
 * its token that nothing read, so a thirty-day token was a forever token. This is the one place that
 * decides what the expiry means, and it is called from the forwarding loop as well as from the app, so
 * a phone that is never opened still stops forwarding a week after the date.
 */
class OfflineExpiryEnforcer(
    private val edition: OfflineEditionStore,
    private val currentConfig: () -> ForwardingConfig,
    private val saveConfig: (ForwardingConfig) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    /**
     * @return the message worth showing, or null when there is nothing to say. Stopping forwarding
     * happens here, through an internal save, so the frozen settings cannot block it.
     */
    fun enforce(): String? {
        if (!edition.isOfflineEdition()) return null
        val now = nowMs()
        val expiresAtMs = edition.expiresAtMs()
        // Zero means no expiry was ever recorded, which cannot happen for a user token: activation
        // refuses one without a date. So it is a corrupted or cleared value, and the safe reading is
        // the strict one: treat it as run out rather than as a licence that never ends.
        if (expiresAtMs <= 0L) {
            val config = currentConfig()
            if (config.isForwardingEnabled) {
                saveConfig(config.copy(isForwardingEnabled = false))
            }
            return OfflineExpiryPolicy.STOPPED
        }
        return when (OfflineExpiryPolicy.state(expiresAtMs, now)) {
            OfflineExpiryPolicy.State.ACTIVE -> null

            OfflineExpiryPolicy.State.GRACE -> {
                if (!OfflineExpiryPolicy.warningDue(edition.lastExpiryWarningAtMs(), now)) return null
                edition.markExpiryWarned(now)
                OfflineExpiryPolicy.WARNING
            }

            OfflineExpiryPolicy.State.EXPIRED -> {
                val config = currentConfig()
                if (config.isForwardingEnabled) {
                    saveConfig(config.copy(isForwardingEnabled = false))
                }
                OfflineExpiryPolicy.STOPPED
            }
        }
    }
}
