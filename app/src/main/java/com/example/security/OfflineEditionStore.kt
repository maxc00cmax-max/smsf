package com.example.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The offline edition's own state: that this install was opened with an offline token, and the six
 * digit PIN she set at first run.
 *
 * The edition is a fact stored once, at activation, and the settings freeze follows from it: once the
 * app has been activated and is running, the shop's configuration is fixed. The PIN is never stored,
 * only a salted, stretched hash of it, so a copied preferences file does not hand anyone the PIN.
 */
class OfflineEditionStore(private val vault: VaultStore) {

    fun isOfflineEdition(): Boolean = vault.getString(KEY_EDITION) == EDITION_OFFLINE_TOKEN

    /** Called once, after a token has been verified. Records the edition and when it was opened. */
    fun activate(deviceId: String, expiresAtMs: Long, openedAtMs: Long) {
        vault.putString(KEY_EDITION, EDITION_OFFLINE_TOKEN)
        vault.putString(KEY_DEVICE_ID, deviceId)
        vault.putLong(KEY_EXPIRES_AT, expiresAtMs)
        vault.putLong(KEY_OPENED_AT, openedAtMs)
        vault.remove(KEY_EXPIRY_WARNED)
        vault.flushWrites()
    }

    fun deviceId(): String = vault.getString(KEY_DEVICE_ID).orEmpty()

    fun expiresAtMs(): Long = vault.getLong(KEY_EXPIRES_AT, 0L)

    fun openedAtMs(): Long = vault.getLong(KEY_OPENED_AT, 0L)

    /**
     * Settings are fixed once the offline edition is activated and has been opened.
     *
     * This is the shop's own words: after activation nobody changes the settings. A PIN reset does not
     * unlock them either; the admin token is the only door, and that is a separate decision.
     */
    fun settingsFrozen(): Boolean = isOfflineEdition() && openedAtMs() > 0L

    /** When the last expiry warning was shown, so it is said once a day and not on every tick. */
    fun lastExpiryWarningAtMs(): Long = vault.getLong(KEY_EXPIRY_WARNED, 0L)

    fun markExpiryWarned(nowMs: Long) {
        vault.putLong(KEY_EXPIRY_WARNED, nowMs)
        vault.flushWrites()
    }

    fun hasPin(): Boolean = vault.getString(KEY_PIN_SALT) != null && vault.getString(KEY_PIN_HASH) != null

    /** Six digits, nothing else. Returns false and stores nothing when the shape is wrong. */
    fun setPin(pin: String): Boolean {
        if (!isSixDigits(pin)) return false
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        vault.putString(KEY_PIN_SALT, salt.toHex())
        vault.putString(KEY_PIN_HASH, hash(asciiDigits(pin), salt))
        vault.flushWrites()
        return true
    }

    fun verifyPin(pin: String): Boolean {
        if (!isSixDigits(pin)) return false
        val salt = vault.getString(KEY_PIN_SALT)?.hexToBytes() ?: return false
        val stored = vault.getString(KEY_PIN_HASH) ?: return false
        return MessageDigest.isEqual(
            stored.toByteArray(Charsets.UTF_8),
            hash(asciiDigits(pin), salt).toByteArray(Charsets.UTF_8)
        )
    }

    fun clearPin() {
        vault.remove(KEY_PIN_SALT)
        vault.remove(KEY_PIN_HASH)
        vault.flushWrites()
    }

    private fun hash(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val derived = SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        spec.clearPassword()
        return derived.toHex()
    }

    /**
     * The keyboard can produce Arabic-Indic digits and Kotlin's isDigit accepts them, so a PIN typed
     * in one form and entered in the other would lock her out of a number she knows. Both are folded
     * to the same six ASCII digits before anything is hashed or compared.
     */
    private fun asciiDigits(pin: String): String = pin.map { character ->
        when (character) {
            in '\u0660'..'\u0669' -> '0' + (character - '\u0660')
            in '\u06F0'..'\u06F9' -> '0' + (character - '\u06F0')
            else -> character
        }
    }.joinToString("")

    private fun isSixDigits(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it.isDigit() }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray? {
        if (length % 2 != 0) return null
        return runCatching {
            ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    companion object {
        const val EDITION_OFFLINE_TOKEN = "offline_token"
        const val PIN_LENGTH = 6

        private const val KEY_EDITION = "offline_edition"
        private const val KEY_DEVICE_ID = "offline_device_id"
        private const val KEY_EXPIRES_AT = "offline_expires_at"
        private const val KEY_OPENED_AT = "offline_opened_at"
        private const val KEY_EXPIRY_WARNED = "offline_expiry_warned_at"
        private const val KEY_PIN_SALT = "offline_pin_salt"
        private const val KEY_PIN_HASH = "offline_pin_hash"

        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val SALT_BYTES = 16
    }
}
