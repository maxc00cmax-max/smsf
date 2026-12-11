package com.example.security

import android.util.Base64
import com.example.BuildConfig
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec

/**
 * The one public key this build trusts for offline tokens.
 *
 * It comes from the build, not from the phone: a key that could be changed at runtime would make every
 * token forgeable. A build with no key set fails closed, which is the right default for a variant that
 * is only ever opened by a signed token.
 */
object OfflineTokenKeys {

    fun publicKeyOrNull(): PublicKey? {
        val encoded = BuildConfig.OFFLINE_TOKEN_PUBLIC_KEY.trim()
        if (encoded.isEmpty()) return null
        return runCatching {
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
        }.getOrNull()
    }

    const val MISSING_KEY = "النسخة دي مش متظبطة على مفتاح توكين. كلّم اللي عملها."
}
