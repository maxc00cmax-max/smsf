package com.example.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.ConcurrentHashMap

interface VaultStore {
    fun putString(key: String, value: String)
    fun getString(key: String): String?
    fun putLong(key: String, value: Long)
    fun getLong(key: String, defaultValue: Long = 0L): Long
    fun putInt(key: String, value: Int)
    fun getInt(key: String, defaultValue: Int = 0): Int
    fun putBoolean(key: String, value: Boolean)
    fun getBoolean(key: String, defaultValue: Boolean = false): Boolean
    fun remove(key: String)

    /** Commits pending writes. Returns false when the platform refused to persist them. */
    fun flushWrites(): Boolean

    /** True when the store's key lives in the device keystore rather than in software. */
    fun isHardwareKeystoreAvailable(): Boolean = false
}

class KeystoreVault(context: Context) : VaultStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val valueCache: ConcurrentHashMap<String, String>
        get() = valueCacheFor(prefs)

    override fun isHardwareKeystoreAvailable(): Boolean {
        return synchronized(keyInitLock) {
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
                ks.load(null)
                getOrCreateSecretKey(ks) != null
            }.getOrDefault(false)
        }
    }

    override fun putString(key: String, value: String) {
        synchronized(lock) {
            runCatching {
                val encrypted = encryptBytes(value.toByteArray(Charsets.UTF_8), key)
                prefs.edit().putString(obfuscateKey(key), encrypted).apply()
                valueCache[key] = value
            }
        }
    }

    /** Commit queued preference writes before declaring a persisted settings change complete. */
    override fun flushWrites(): Boolean = synchronized(lock) { prefs.edit().commit() }

    override fun getString(key: String): String? {
        val cached = valueCache[key]
        if (cached != null) return if (cached === ABSENT_SENTINEL) null else cached
        synchronized(lock) {
            val rechecked = valueCache[key]
            if (rechecked != null) return if (rechecked === ABSENT_SENTINEL) null else rechecked
            val stored = prefs.getString(obfuscateKey(key), null)
            if (stored == null) {
                valueCache[key] = ABSENT_SENTINEL
                return null
            }
            val decrypted = runCatching {
                String(decryptBytes(stored, key), Charsets.UTF_8)
            }.getOrNull()
            valueCache[key] = decrypted ?: ABSENT_SENTINEL
            return decrypted
        }
    }

    override fun putLong(key: String, value: Long) = putString(key, value.toString())

    override fun getLong(key: String, defaultValue: Long): Long =
        getString(key)?.toLongOrNull() ?: defaultValue

    override fun putInt(key: String, value: Int) = putString(key, value.toString())

    override fun getInt(key: String, defaultValue: Int): Int =
        getString(key)?.toIntOrNull() ?: defaultValue

    override fun putBoolean(key: String, value: Boolean) = putString(key, if (value) "1" else "0")

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        val v = getString(key) ?: return defaultValue
        return v == "1"
    }

    override fun remove(key: String) {
        synchronized(lock) {
            prefs.edit().remove(obfuscateKey(key)).apply()
            valueCache[key] = ABSENT_SENTINEL
        }
    }

    private fun obfuscateKey(key: String): String {
        obfuscatedKeyCache[key]?.let { return it }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(("vault_k_$key").toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(hash.copyOf(16), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        obfuscatedKeyCache[key] = encoded
        return encoded
    }

    private fun resolveSecretKey(): SecretKey {
        cachedKey?.let { return it }
        synchronized(keyInitLock) {
            cachedKey?.let { return it }
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
                ks.load(null)
                getOrCreateSecretKey(ks)?.let {
                    cachedKey = it
                    return it
                }
            }
            // High-entropy random per-install fallback strictly if Keystore HAL is unavailable
            val existingB64 = prefs.getString(KEY_EMERGENCY_FALLBACK, null)
            val rawBytes = if (!existingB64.isNullOrBlank()) {
                Base64.decode(existingB64, Base64.NO_WRAP)
            } else {
                ByteArray(32).also {
                    SecureRandom().nextBytes(it)
                    prefs.edit().putString(KEY_EMERGENCY_FALLBACK, Base64.encodeToString(it, Base64.NO_WRAP)).commit()
                }
            }
            return SecretKeySpec(rawBytes, "AES").also { cachedKey = it }
        }
    }

    private fun getOrCreateSecretKey(keyStore: KeyStore): SecretKey? {
        val existing = runCatching { keyStore.getKey(KEY_ALIAS, null) as? SecretKey }.getOrNull()
        if (existing != null) return existing
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encryptBytes(plain: ByteArray, aadKey: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, resolveSecretKey())
        cipher.updateAAD(aadKey.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        val packed = ByteArray(1 + iv.size + ct.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ct, 0, packed, 1 + iv.size, ct.size)
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decryptBytes(encoded: String, aadKey: String): ByteArray {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = packed[0].toInt() and 0xFF
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ct = packed.copyOfRange(1 + ivLen, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, resolveSecretKey(), GCMParameterSpec(128, iv))
        cipher.updateAAD(aadKey.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ct)
    }

    companion object {
        private const val PREFS_NAME = "hisn_secure_vault_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "hisn_master_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_EMERGENCY_FALLBACK = "_vault_ek_v2"
        private const val ABSENT_SENTINEL = "\u0000__HISN_ABSENT__\u0000"

        @Volatile private var cachedKey: SecretKey? = null
        private val keyInitLock = Any()
        private val obfuscatedKeyCache = ConcurrentHashMap<String, String>()
        private val valueCaches = java.util.WeakHashMap<SharedPreferences, ConcurrentHashMap<String, String>>()

        private fun valueCacheFor(prefs: SharedPreferences): ConcurrentHashMap<String, String> =
            synchronized(valueCaches) {
                valueCaches.getOrPut(prefs) { ConcurrentHashMap() }
            }
    }
}
