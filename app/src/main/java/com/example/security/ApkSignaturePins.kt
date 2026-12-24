package com.example.security

import java.util.Locale

/**
 * Which signing certificates this build accepts as its own.
 *
 * The old check trusted the first certificate it ever saw and remembered it in the app's own
 * vault. That protects nobody (whoever can re-sign the APK can also write that value) and it
 * bricks every installed phone the day the app is legitimately signed with a new key. So the
 * expected hashes are compiled in instead, and the release build ships exactly one.
 *
 * Rotating the signing key is a two-step release: ship a build that trusts both the old and the
 * new certificate, then a later build that trusts only the new one.
 */
object ApkSignaturePins {

    /**
     * SHA-256 of the release signing certificate, uppercase and colon separated, in the same
     * shape [TamperIntegrityMonitor.readApkSignatureSha256] reports.
     */
    private val RELEASE_CERT_SHA256: Set<String> = setOf(
        "AB:25:A7:36:E1:F8:73:59:71:44:AE:B3:1A:65:8A:CE:4D:91:DE:E8:F9:36:3B:77:6F:27:DA:BC:EA:38:43:C4",
        "69:E0:72:23:9F:8F:7D:D9:58:BE:CE:2A:3E:64:2D:4A:DB:EA:69:80:54:1A:65:0F:3A:4D:E4:1C:A3:AF:25:3B"
    )

    /**
     * Debug builds are signed with a throwaway key that differs on every machine, so pinning
     * is off there. An empty set means "no pinning", never "reject everything".
     */
    fun expectedHashes(isDebugBuild: Boolean): Set<String> =
        if (isDebugBuild) emptySet() else RELEASE_CERT_SHA256

    /** True only when a pin exists and the installed certificate is not one of them. */
    fun isMismatch(expectedHashes: Set<String>, currentHash: String): Boolean {
        if (expectedHashes.isEmpty()) return false
        if (currentHash.isBlank() || currentHash == UNAVAILABLE) return false
        val normalized = currentHash.trim().uppercase(Locale.ROOT)
        return expectedHashes.none { it.trim().uppercase(Locale.ROOT) == normalized }
    }

    const val UNAVAILABLE = "UNAVAILABLE"
}
