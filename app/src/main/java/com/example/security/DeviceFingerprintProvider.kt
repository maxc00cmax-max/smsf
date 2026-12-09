package com.example.security

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.Locale

object DeviceFingerprintProvider {

    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    @SuppressLint("HardwareIds")
    fun getDeviceId(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "unknown-aid" }

        val hardwareSeed = buildString {
            append(androidId)
            append('|')
            append(Build.BOARD.orEmpty())
            append('|')
            append(Build.BRAND.orEmpty())
            append('|')
            append(Build.DEVICE.orEmpty())
            append('|')
            append(Build.HARDWARE.orEmpty())
            append('|')
            append(Build.MODEL.orEmpty())
        }
        return computeFromRaw(hardwareSeed)
    }

    fun computeFromRaw(rawSeed: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(rawSeed.toByteArray(Charsets.UTF_8))

        // Encode 11 Crockford Base32 characters + 1 Mod-32 check character = 12 chars
        val body = StringBuilder(11)
        var bitBuffer = 0
        var bitCount = 0
        var byteIdx = 0
        while (body.length < 11 && byteIdx < digest.size) {
            bitBuffer = (bitBuffer shl 8) or (digest[byteIdx].toInt() and 0xFF)
            bitCount += 8
            byteIdx++
            while (bitCount >= 5 && body.length < 11) {
                bitCount -= 5
                val idx = (bitBuffer ushr bitCount) and 0x1F
                body.append(ALPHABET[idx])
            }
        }
        val checkChar = computeCheckChar(body.toString())
        val full12 = body.toString() + checkChar
        return "DEV-${full12.substring(0, 4)}-${full12.substring(4, 8)}-${full12.substring(8, 12)}"
    }

    fun normalizeDeviceId(input: String): String {
        val cleaned = input.trim().uppercase(Locale.ROOT)
            .removePrefix("DEV-")
            .replace("-", "")
            .replace(" ", "")
            .replace('O', '0')
            .replace('I', '1')
            .replace('L', '1')
        return if (cleaned.length == 12) {
            "DEV-${cleaned.substring(0, 4)}-${cleaned.substring(4, 8)}-${cleaned.substring(8, 12)}"
        } else {
            input.trim().uppercase(Locale.ROOT)
        }
    }

    fun isValidDeviceIdFormat(input: String): Boolean {
        val raw = input.trim().uppercase(Locale.ROOT)
            .removePrefix("DEV-")
            .replace("-", "")
            .replace(" ", "")
        if (raw.length != 12) return false
        if (raw.any { it !in ALPHABET }) return false
        val body = raw.substring(0, 11)
        return raw[11] == computeCheckChar(body)
    }

    fun deviceIdHash8Bytes(deviceId: String): ByteArray {
        val normalized = normalizeDeviceId(deviceId)
        val fullHash = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        return fullHash.copyOf(8)
    }

    private fun computeCheckChar(body11: String): Char {
        var acc = 7
        body11.forEachIndexed { index, ch ->
            val v = ALPHABET.indexOf(ch).coerceAtLeast(0)
            acc = (acc + v * (index + 3)) % 32
        }
        return ALPHABET[acc]
    }
}
