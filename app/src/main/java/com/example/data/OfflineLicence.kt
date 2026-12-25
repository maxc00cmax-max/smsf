package com.example.data

import com.example.security.OfflineEditionStore
import com.example.security.OfflineExpiryPolicy
import com.example.security.VaultStore

/**
 * The offline edition's licence.
 *
 * There is no licence token on this variant: the signed token she activated with is the authority, so
 * asking for a licence must answer from that token or the forwarding drain would fail every message
 * as unlicensed. The expiry is enforced in one place, OfflineExpiryEnforcer; this only reports the
 * state, and reports nothing at all when this is not the offline edition.
 */
object OfflineLicence {

    fun session(vault: VaultStore, nowMs: Long = System.currentTimeMillis()): LicenseSessionState? {
        val edition = OfflineEditionStore(vault)
        if (!edition.isOfflineEdition()) return null
        val expiresAtMs = edition.expiresAtMs()
        if (expiresAtMs <= 0L) return LicenseSessionState.Locked
        val expired = OfflineExpiryPolicy.state(expiresAtMs, nowMs) == OfflineExpiryPolicy.State.EXPIRED
        if (expired) return LicenseSessionState.Locked
        return LicenseSessionState.ActiveUser(
            token = TOKEN_LABEL,
            issuedAtMs = edition.openedAtMs(),
            expiresAtMs = expiresAtMs,
            isDeviceBound = true,
            // The offline edition has no server to check with, so the heartbeat must not run.
            isUngated = true
        )
    }

    /** Never shown as a token: it only says where the authority came from. */
    const val TOKEN_LABEL = "offline-token"
}
