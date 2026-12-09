package com.example.security

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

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
 * ECDSA P-256 licence token verification.
 *
 * This engine only verifies. Signing happens on the server, where the private key lives in
 * Secret Manager, so a copy of this APK cannot mint a licence no matter what it is fed.
 */
class OfflineTokenEngine(
    private val publicKeyBytesOverride: ByteArray? = null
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

        // XOR-split ECDSA P-256 X.509 Public Key (91 bytes)
        private const val PUB_MASK_HEX =
            "ad26b3f73472119053abe1cd7fcee8c6f4eee1b47fb7b0c04f66ec47373df72684681ca14966b6b0584b0c0e0744045944ab4f3d392b8c8aa4c162b796c03a0ebfcaf5dc5f88202326c24bd48c2709d0ed1973deb6ee08f9256d40"
        private const val PUB_XOR_HEX =
            "9d7f83e432753b161b65dccf7ec8e0ec72a62f897cb6b7c30d66e876453d7424bacdb6241e46f61daadac8fb163bff192fe369536e22c4859693b61fdba5e5b67a25a6fd406426cd305a783fbcb5c31d373795e530779d5ec3fba9"
    }
}
