package com.example.security

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Pure RFC 2898 PBKDF2-HMAC-SHA256 implementation using JCA Mac("HmacSHA256").
 * Guaranteed compatibility across Android API 24+ (unlike SecretKeyFactory PBKDF2WithHmacSHA256
 * which requires API 26+).
 */
object Pbkdf2Helper {

    fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
        keyLengthBits: Int = 256
    ): ByteArray {
        val passwordBytes = String(password).toByteArray(Charsets.UTF_8)
        return try {
            deriveKeyBytes(passwordBytes, salt, iterations, keyLengthBits / 8)
        } finally {
            passwordBytes.fill(0)
        }
    }

    private fun deriveKeyBytes(
        passwordBytes: ByteArray,
        salt: ByteArray,
        iterations: Int,
        dkLenBytes: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
        val hLen = mac.macLength
        val blocks = (dkLenBytes + hLen - 1) / hLen
        val derived = ByteArray(blocks * hLen)
        val intBlock = ByteArray(4)

        for (blockIndex in 1..blocks) {
            intBlock[0] = (blockIndex ushr 24).toByte()
            intBlock[1] = (blockIndex ushr 16).toByte()
            intBlock[2] = (blockIndex ushr 8).toByte()
            intBlock[3] = blockIndex.toByte()

            mac.reset()
            mac.update(salt)
            mac.update(intBlock)
            var u = mac.doFinal()
            val t = u.copyOf()

            // PBKDF2 needs iterations - 1 additional rounds after the first block hash.
            repeat((iterations - 1).coerceAtLeast(0)) {
                mac.reset()
                u = mac.doFinal(u)
                for (j in t.indices) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            System.arraycopy(t, 0, derived, (blockIndex - 1) * hLen, hLen)
        }
        return derived.copyOf(dkLenBytes)
    }
}
