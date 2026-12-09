package com.example

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Builds licence tokens the way the backend does, so the verifier can be tested without a
 * server. Nothing in the app can sign any more; this lives in the test source set on purpose.
 */
object TokenTestFactory {

    fun newKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        return generator.generateKeyPair()
    }

    fun deviceHash8(deviceId: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(com.example.security.DeviceFingerprintProvider.normalizeDeviceId(deviceId).toByteArray(Charsets.UTF_8))
        return digest.copyOf(8)
    }

    fun sign(
        keyPair: KeyPair,
        deviceBound: Boolean,
        targetDeviceId: String,
        issuedAtMs: Long,
        expiresAtMs: Long,
        nonce: ByteArray = ByteArray(4).also { SecureRandom().nextBytes(it) }
    ): String {
        val issuedSec = issuedAtMs / 1000L
        val expiresSec = expiresAtMs / 1000L
        val deviceHash = if (deviceBound) deviceHash8(targetDeviceId) else ByteArray(8)
        val payload = ByteBuffer.allocate(30).apply {
            put(1)
            put(if (deviceBound) 0x01 else 0x00)
            put(deviceHash)
            putLong(issuedSec)
            putLong(expiresSec)
            put(nonce)
        }.array()

        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyPair.private.encoded)))
        signer.update(payload)
        val signature = signer.sign()

        val packet = ByteBuffer.allocate(2 + payload.size + signature.size).apply {
            putShort(signature.size.toShort())
            put(payload)
            put(signature)
        }.array()
        return "HF1." + base64Url(packet)
    }

    private fun base64Url(data: ByteArray): String {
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
}
