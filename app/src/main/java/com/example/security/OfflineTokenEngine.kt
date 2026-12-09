package com.example.security

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Arrays
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

sealed interface TokenVerificationResult {
    data class Valid(
        val issuedAtMs: Long,
        val expiresAtMs: Long,
        val isDeviceBound: Boolean,
        val deviceHashHex: String
    ) : TokenVerificationResult

    data class Expired(val expiresAtMs: Long) : TokenVerificationResult
    data object WrongDevice : TokenVerificationResult
    data object InvalidFormat : TokenVerificationResult
    data object InvalidSignature : TokenVerificationResult
}

data class TokenInspection(
    val signatureValid: Boolean,
    val isDeviceBound: Boolean,
    val deviceHashHex: String,
    val matchesGivenDevice: Boolean?,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val isExpiredNow: Boolean
)

/**
 * Asymmetric ECDSA P-256 Offline License Engine.
 * - Verification uses ONLY the XOR-split public key (cannot forge tokens).
 * - Admin signing decrypts the ECDSA private key in memory using PBKDF2-HMAC-SHA256 + AES-256-GCM
 *   derived from the Admin Token, never storing plaintext admin credentials in code.
 */
class OfflineTokenEngine(
    private val publicKeyBytesOverride: ByteArray? = null,
    private val adminSaltOverride: ByteArray? = null,
    private val adminIvOverride: ByteArray? = null,
    private val adminCiphertextOverride: ByteArray? = null
) {

    fun verifyUserToken(
        rawToken: String,
        currentDeviceId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): TokenVerificationResult {
        val parsed = parseSignedToken(rawToken) ?: return TokenVerificationResult.InvalidFormat
        val pubKey = reconstructPublicKey() ?: return TokenVerificationResult.InvalidSignature

        val sigOk = runCatching {
            val sig = Signature.getInstance(SIG_ALGO)
            sig.initVerify(pubKey)
            sig.update(parsed.payload)
            sig.verify(parsed.signature)
        }.getOrDefault(false)

        if (!sigOk) return TokenVerificationResult.InvalidSignature

        val buf = ByteBuffer.wrap(parsed.payload)
        val version = buf.get().toInt() and 0xFF
        if (version != PROTOCOL_VERSION) return TokenVerificationResult.InvalidFormat

        val flags = buf.get().toInt() and 0xFF
        val isDeviceBound = (flags and 0x01) != 0

        val tokenDeviceHash = ByteArray(8)
        buf.get(tokenDeviceHash)

        val issuedSec = buf.long
        val expiresSec = buf.long
        // 4-byte nonce at end
        buf.int

        if (isDeviceBound) {
            val currentHash = DeviceFingerprintProvider.deviceIdHash8Bytes(currentDeviceId)
            if (!currentHash.contentEquals(tokenDeviceHash)) {
                return TokenVerificationResult.WrongDevice
            }
        }

        val nowSec = nowMillis / 1000L
        if (issuedSec > nowSec + 300L) {
            return TokenVerificationResult.InvalidFormat
        }
        if (nowSec >= expiresSec) {
            return TokenVerificationResult.Expired(expiresSec * 1000L)
        }

        return TokenVerificationResult.Valid(
            issuedAtMs = issuedSec * 1000L,
            expiresAtMs = expiresSec * 1000L,
            isDeviceBound = isDeviceBound,
            deviceHashHex = tokenDeviceHash.joinToString("") { "%02X".format(it) }
        )
    }

    fun inspectToken(
        rawToken: String,
        targetDeviceIdToCheck: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): TokenInspection? {
        val parsed = parseSignedToken(rawToken) ?: return null
        val pubKey = reconstructPublicKey() ?: return null
        val sigOk = runCatching {
            val sig = Signature.getInstance(SIG_ALGO)
            sig.initVerify(pubKey)
            sig.update(parsed.payload)
            sig.verify(parsed.signature)
        }.getOrDefault(false)

        val buf = ByteBuffer.wrap(parsed.payload)
        val version = buf.get().toInt() and 0xFF
        if (version != PROTOCOL_VERSION) return null
        val flags = buf.get().toInt() and 0xFF
        val isDeviceBound = (flags and 0x01) != 0
        val hashBytes = ByteArray(8)
        buf.get(hashBytes)
        val issuedMs = buf.long * 1000L
        val expiresMs = buf.long * 1000L

        val matchesDevice = targetDeviceIdToCheck
            ?.takeIf { it.isNotBlank() }
            ?.let {
                if (!isDeviceBound) true
                else DeviceFingerprintProvider.deviceIdHash8Bytes(it).contentEquals(hashBytes)
            }

        return TokenInspection(
            signatureValid = sigOk,
            isDeviceBound = isDeviceBound,
            deviceHashHex = hashBytes.joinToString("") { "%02X".format(it) },
            matchesGivenDevice = matchesDevice,
            issuedAtMs = issuedMs,
            expiresAtMs = expiresMs,
            isExpiredNow = nowMillis >= expiresMs
        )
    }

    /**
     * Attempts to unlock the encrypted ECDSA Private Key using the candidate Admin Token.
     * Normalizes common mobile copy/paste artifacts (bidi marks, spaces, lowercase, Arabic digits,
     * Unicode dashes, or pasted surrounding text) before failing.
     * Returns decrypted PKCS8 bytes on success, or null if the token is wrong.
     */
    fun unlockAdminPrivateKey(candidateAdminToken: String): ByteArray? {
        val exact = candidateAdminToken.trim()
        if (exact.length < 8) return null
        val salt = adminSaltOverride ?: hexToBytes(ADMIN_SALT_HEX)
        val iv = adminIvOverride ?: hexToBytes(ADMIN_IV_HEX)
        val ct = adminCiphertextOverride ?: hexToBytes(ADMIN_CT_HEX)

        tryDecryptAdminKey(exact, salt, iv, ct)?.let { return it }

        val normalized = normalizeAdminCandidate(candidateAdminToken)
        if (normalized != exact && normalized.length >= 8) {
            tryDecryptAdminKey(normalized, salt, iv, ct)?.let { return it }
        }
        return null
    }

    private fun tryDecryptAdminKey(
        passcode: String,
        salt: ByteArray,
        iv: ByteArray,
        ct: ByteArray
    ): ByteArray? {
        var derivedKey: ByteArray? = null
        return try {
            derivedKey = Pbkdf2Helper.deriveKey(
                password = passcode.toCharArray(),
                salt = salt,
                iterations = PBKDF2_ITERATIONS,
                keyLengthBits = 256
            )

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(derivedKey, "AES"),
                GCMParameterSpec(128, iv)
            )
            cipher.updateAAD(ADMIN_AAD.toByteArray(Charsets.UTF_8))
            cipher.doFinal(ct)
        } catch (_: Throwable) {
            null
        } finally {
            derivedKey?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    private fun normalizeAdminCandidate(raw: String): String {
        val asciiDigitsAndDashes = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch in '\u0660'..'\u0669' -> append(('0'.code + (ch.code - 0x0660)).toChar())
                    ch in '\u06F0'..'\u06F9' -> append(('0'.code + (ch.code - 0x06F0)).toChar())
                    ch == '\u2010' || ch == '\u2011' || ch == '\u2012' || ch == '\u2013' ||
                        ch == '\u2014' || ch == '\u2015' || ch == '\u2212' || ch == '\uFE58' ||
                        ch == '\uFE63' || ch == '\uFF0D' || ch == '\u0640' -> append('-')
                    ch.isWhitespace() -> Unit
                    Character.getType(ch) == Character.FORMAT.toInt() ||
                        Character.getType(ch) == Character.CONTROL.toInt() -> Unit
                    else -> append(ch.uppercaseChar())
                }
            }
        }
        val alnumOnly = asciiDigitsAndDashes.filter { it in 'A'..'Z' || it in '0'..'9' }
        val admIdx = alnumOnly.indexOf("ADMSHIELD")
        if (admIdx >= 0 && alnumOnly.length >= admIdx + 21) {
            val core = alnumOnly.substring(admIdx, admIdx + 21)
            return "${core.substring(0, 3)}-${core.substring(3, 9)}-${core.substring(9, 13)}-${core.substring(13, 17)}-${core.substring(17, 21)}"
        }
        return asciiDigitsAndDashes.uppercase(Locale.ROOT)
    }

    fun signUserToken(
        privateKeyPkcs8: ByteArray,
        targetDeviceId: String,
        deviceBound: Boolean,
        durationMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val keySpec = PKCS8EncodedKeySpec(privateKeyPkcs8)
        val privateKey: PrivateKey = KeyFactory.getInstance("EC").generatePrivate(keySpec)

        val issuedSec = nowMillis / 1000L
        val durationSec = (durationMillis / 1000L).coerceAtLeast(60L)
        val expiresSec = issuedSec + durationSec

        val deviceHash = if (deviceBound) {
            DeviceFingerprintProvider.deviceIdHash8Bytes(targetDeviceId)
        } else {
            ByteArray(8)
        }

        val nonce = ByteArray(4)
        SecureRandom().nextBytes(nonce)

        val payload = ByteBuffer.allocate(PAYLOAD_SIZE).apply {
            put(PROTOCOL_VERSION.toByte())
            put(if (deviceBound) 0x01.toByte() else 0x00.toByte())
            put(deviceHash)
            putLong(issuedSec)
            putLong(expiresSec)
            put(nonce)
        }.array()

        val signer = Signature.getInstance(SIG_ALGO)
        signer.initSign(privateKey, SecureRandom())
        signer.update(payload)
        val sigBytes = signer.sign()

        val packet = ByteBuffer.allocate(2 + payload.size + sigBytes.size).apply {
            putShort(sigBytes.size.toShort())
            put(payload)
            put(sigBytes)
        }.array()

        val encoded = base64UrlEncode(packet)
        return "$TOKEN_PREFIX$encoded"
    }

    fun signAdminPayloadBase64Url(
        privateKeyPkcs8: ByteArray,
        canonicalPayload: ByteArray
    ): String {
        val keySpec = PKCS8EncodedKeySpec(privateKeyPkcs8)
        val privateKey: PrivateKey = KeyFactory.getInstance("EC").generatePrivate(keySpec)
        val signer = Signature.getInstance(SIG_ALGO)
        signer.initSign(privateKey, SecureRandom())
        signer.update(canonicalPayload)
        return base64UrlEncode(signer.sign())
    }

    private fun reconstructPublicKey(): PublicKey? {
        return runCatching {
            val derBytes = publicKeyBytesOverride ?: run {
                val mask = hexToBytes(PUB_MASK_HEX)
                val xored = hexToBytes(PUB_XOR_HEX)
                ByteArray(mask.size) { i -> (mask[i].toInt() xor xored[i].toInt()).toByte() }
            }
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(derBytes))
        }.getOrNull()
    }

    private data class ParsedPacket(val payload: ByteArray, val signature: ByteArray)

    private fun parseSignedToken(raw: String): ParsedPacket? {
        val sanitized = buildString(raw.length) {
            for (ch in raw) {
                if (!ch.isWhitespace() && Character.getType(ch) != Character.FORMAT.toInt()) {
                    append(ch)
                }
            }
        }
        val prefixIdx = sanitized.indexOf(TOKEN_PREFIX)
        if (prefixIdx < 0) return null
        val bodyB64 = sanitized.substring(prefixIdx + TOKEN_PREFIX.length)
            .takeWhile { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' || it == '=' }
        if (bodyB64.length < 32) return null

        val packet = runCatching {
            base64UrlDecode(bodyB64)
        }.getOrNull() ?: return null

        if (packet.size < 2 + PAYLOAD_SIZE + 8) return null
        val buf = ByteBuffer.wrap(packet)
        val sigLen = buf.short.toInt() and 0xFFFF
        if (packet.size != 2 + PAYLOAD_SIZE + sigLen) return null

        val payload = ByteArray(PAYLOAD_SIZE)
        buf.get(payload)
        val sig = ByteArray(sigLen)
        buf.get(sig)
        return ParsedPacket(payload, sig)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun base64UrlEncode(data: ByteArray): String {
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val out = StringBuilder((data.size * 4 + 2) / 3)
        var i = 0
        while (i < data.size) {
            val b0 = data[i++].toInt() and 0xFF
            val hasB1 = i < data.size
            val b1 = if (hasB1) data[i++].toInt() and 0xFF else 0
            val hasB2 = i < data.size
            val b2 = if (hasB2) data[i++].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(table[(triple ushr 18) and 0x3F])
            out.append(table[(triple ushr 12) and 0x3F])
            if (hasB1) out.append(table[(triple ushr 6) and 0x3F])
            if (hasB2) out.append(table[triple and 0x3F])
        }
        return out.toString()
    }

    private fun base64UrlDecode(input: String): ByteArray {
        val clean = input.trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        val out = ArrayList<Byte>((clean.length * 3) / 4)
        var acc = 0
        var bits = 0
        for (ch in clean) {
            val v = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in 'a'..'z' -> ch - 'a' + 26
                in '0'..'9' -> ch - '0' + 52
                '-', '+' -> 62
                '_', '/' -> 63
                else -> throw IllegalArgumentException("Invalid Base64Url char")
            }
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((acc ushr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    companion object {
        const val TOKEN_PREFIX = "HF1."
        private const val PROTOCOL_VERSION = 1
        private const val PAYLOAD_SIZE = 30
        private const val SIG_ALGO = "SHA256withECDSA"
        internal const val PBKDF2_ITERATIONS = 65000
        internal const val ADMIN_AAD = "HSN-ADMIN-ECDSA-P256-V1"

        // XOR-split ECDSA P-256 X.509 Public Key (91 bytes)
        private const val PUB_MASK_HEX =
            "ad26b3f73472119053abe1cd7fcee8c6f4eee1b47fb7b0c04f66ec47373df72684681ca14966b6b0584b0c0e0744045944ab4f3d392b8c8aa4c162b796c03a0ebfcaf5dc5f88202326c24bd48c2709d0ed1973deb6ee08f9256d40"
        private const val PUB_XOR_HEX =
            "9d7f83e432753b161b65dccf7ec8e0ec72a62f897cb6b7c30d66e876453d7424bacdb6241e46f61daadac8fb163bff192fe369536e22c4859693b61fdba5e5b67a25a6fd406426cd305a783fbcb5c31d373795e530779d5ec3fba9"

        // PBKDF2-HMAC-SHA256 + AES-256-GCM Encrypted ECDSA P-256 PKCS8 Private Key
        private const val ADMIN_SALT_HEX = "d2bad0646e7c23ca99133dc95793c458"
        private const val ADMIN_IV_HEX = "b0db8fbcd396069b3d98172b"
        private const val ADMIN_CT_HEX =
            "054e9f809828b5ac6dd763cac4e18bcb3353f368efdfdd0c9186959a4813696b28fa37abcf419575d5f0415a9a60cc276cadec4f0c7677bf5205a802544c08e4c68db1b7d7f6dbaab4193711908ad268b4b9a8"
    }
}
