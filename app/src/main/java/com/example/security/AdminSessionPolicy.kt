package com.example.security

import java.security.SecureRandom
import java.util.Locale

/**
 * The admin phone no longer holds a signing key. It proves who it is with a short-lived server
 * session, and the licence itself is signed on the server. Everything that decision depends on
 * that is pure lives here, so it can be tested without a device or a network.
 */
object AdminSessionPolicy {

    const val MIN_TOKEN_LENGTH = 8
    private const val MAX_TOKEN_LENGTH = 256
    private const val EXPIRY_SKEW_MS = 2 * 60_000L
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /**
     * The typed token is compared on the server in this shape: uppercase A-Z0-9, Arabic-Indic
     * digits mapped to ASCII, and every dash, space or invisible mark dropped. The server's
     * verifier is built the same way, so pasting the token with or without dashes works.
     */
    fun normalizeToken(raw: String): String {
        val out = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in '\u0660'..'\u0669' -> out.append(('0'.code + (ch.code - 0x0660)).toChar())
                ch in '\u06F0'..'\u06F9' -> out.append(('0'.code + (ch.code - 0x06F0)).toChar())
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ->
                    out.append(ch.uppercaseChar())
            }
        }
        return out.toString()
    }

    fun isTokenShaped(raw: String): Boolean {
        val normalized = normalizeToken(raw)
        return normalized.length in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH
    }

    /** A session is usable while it has more than a couple of minutes left on it. */
    fun isUsableSession(session: String?, expiresAtMs: Long, nowMs: Long): Boolean {
        if (session.isNullOrBlank()) return false
        if (expiresAtMs <= 0L) return false
        return expiresAtMs - nowMs > EXPIRY_SKEW_MS
    }

    fun remainingSeconds(expiresAtMs: Long, nowMs: Long): Long {
        val left = expiresAtMs - nowMs
        return if (left <= 0L) 0L else (left + 999L) / 1000L
    }

    /**
     * One id per issue attempt. A retry reuses it, so a response lost on the way back cannot
     * leave the shop with two licences for one order: the server answers with the same token.
     */
    fun newRequestId(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(18)
        random.nextBytes(bytes)
        val out = StringBuilder(24)
        var acc = 0
        var bits = 0
        for (byte in bytes) {
            acc = (acc shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 6) {
                bits -= 6
                out.append(ALPHABET[(acc ushr bits) and 0x3F])
            }
        }
        if (bits > 0) out.append(ALPHABET[(acc shl (6 - bits)) and 0x3F])
        return out.toString()
    }

    fun isRequestIdShaped(id: String): Boolean = id.length in 8..64 && id.all { it in ALPHABET }

    fun sessionLabel(expiresAtMs: Long, nowMs: Long): String {
        val seconds = remainingSeconds(expiresAtMs, nowMs)
        if (seconds <= 0L) return "انتهت الجلسة"
        val minutes = seconds / 60L
        return if (minutes >= 1L) "الجلسة صالحة $minutes دقيقة" else "الجلسة تنتهي بعد $seconds ثانية"
    }

    fun normalizeForDisplay(raw: String): String = raw.trim().uppercase(Locale.ROOT)
}
