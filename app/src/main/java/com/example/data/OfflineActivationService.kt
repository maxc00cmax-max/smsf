package com.example.data

import com.example.security.OfflineEditionStore
import com.example.security.OfflineToken
import com.example.security.OfflineTokenKeys
import com.example.security.VaultStore
import java.security.PublicKey

/**
 * The offline edition's door. A token signed with the build's key opens this install and nothing else:
 * no server, no account, and a build with no key refuses everything.
 *
 * The PIN is not set here. Activation records the edition, and the first run goes on to the PIN setup,
 * so a phone that dies between the two is still locked rather than open.
 */
class OfflineActivationService(
    private val vault: VaultStore,
    private val offlineKey: () -> PublicKey? = { OfflineTokenKeys.publicKeyOrNull() }
) {

    fun activate(rawInput: String, nowMs: Long = System.currentTimeMillis()): OfflineActivation {
        val trimmed = rawInput.trim()
        if (!trimmed.startsWith("${OfflineToken.PREFIX}.")) return OfflineActivation.NotAnOfflineToken

        val key = offlineKey() ?: return OfflineActivation.Rejected(OfflineTokenKeys.MISSING_KEY)
        return when (val result = OfflineToken.verify(trimmed, key, OfflineToken.KIND_USER, nowMs)) {
            is OfflineToken.Verification.Valid -> {
                OfflineEditionStore(vault).activate(result.claims.deviceId, result.claims.expiresAtMs, nowMs)
                OfflineActivation.Activated(result.claims)
            }

            is OfflineToken.Verification.Rejected -> OfflineActivation.Rejected(result.reason)
        }
    }
}

/** What came of an offline token entry. */
sealed interface OfflineActivation {
    data class Activated(val claims: OfflineToken.Claims) : OfflineActivation

    data class Rejected(val reason: String) : OfflineActivation

    /** Not an offline token at all, so the caller keeps its own activation path. */
    data object NotAnOfflineToken : OfflineActivation
}
