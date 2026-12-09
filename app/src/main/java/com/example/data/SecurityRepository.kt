package com.example.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Base64
import com.example.BuildConfig
import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.DeviceFingerprintProvider
import com.example.security.KeystoreVault
import com.example.security.LicenseHeartbeatState
import com.example.security.OfflineTokenEngine
import com.example.security.Pbkdf2Helper
import com.example.security.SecurityAuditReport
import com.example.security.TamperIntegrityMonitor
import com.example.security.TokenInspection
import com.example.security.TokenVerificationResult
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

sealed interface ActivationOutcome {
    data class UserActivated(val state: LicenseSessionState.ActiveUser) : ActivationOutcome
    data class AdminUnlocked(val privateKeyPkcs8: ByteArray) : ActivationOutcome
    data class RateLimited(val remainingSeconds: Long) : ActivationOutcome
    data class Rejected(val reasonArabic: String) : ActivationOutcome
}

class SecurityRepository(
    private val context: Context,
    private val vault: KeystoreVault = KeystoreVault(context),
    private val tokenEngine: OfflineTokenEngine = OfflineTokenEngine(),
    private val clockGuard: ClockGuard = ClockGuard(vault)
) {
    val deviceId: String by lazy { DeviceFingerprintProvider.getDeviceId(context) }

    fun evaluateActiveLicense(): LicenseSessionState {
        val clockStatus = clockGuard.checkAndAdvanceClock()
        if (clockStatus is ClockStatus.Tampered) {
            return LicenseSessionState.ClockTampered
        }
        val trustedNowMs = (clockStatus as ClockStatus.Valid).trustedNowMs
        val savedToken = vault.getString(KEY_ACTIVE_TOKEN) ?: return LicenseSessionState.Locked
        return when (val result = tokenEngine.verifyUserToken(savedToken, deviceId, trustedNowMs)) {
            is TokenVerificationResult.Valid -> LicenseSessionState.ActiveUser(
                token = savedToken,
                issuedAtMs = result.issuedAtMs,
                expiresAtMs = result.expiresAtMs,
                isDeviceBound = result.isDeviceBound
            )
            is TokenVerificationResult.Expired,
            TokenVerificationResult.WrongDevice,
            TokenVerificationResult.InvalidFormat,
            TokenVerificationResult.InvalidSignature -> LicenseSessionState.Locked
        }
    }

    fun getCooldownRemainingSeconds(nowMs: Long = System.currentTimeMillis()): Long {
        val unlockAt = vault.getLong(KEY_LOCKOUT_UNTIL_MS, 0L)
        if (unlockAt <= nowMs) return 0L
        return ((unlockAt - nowMs) + 999L) / 1000L
    }

    fun attemptActivation(rawInput: String, nowMs: Long = System.currentTimeMillis()): ActivationOutcome {
        val remaining = getCooldownRemainingSeconds(nowMs)
        if (remaining > 0L) {
            return ActivationOutcome.RateLimited(remaining)
        }

        val audit = runSecurityAudit()
        if (audit.hasCriticalThreat) {
            return ActivationOutcome.Rejected("بيئة غير آمنة: أوقف المتتبع أو التطبيق المستنسخ")
        }

        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ActivationOutcome.Rejected("أدخل التوكين أولاً")
        }

        // 1. Master Admin Token (PBKDF2 + AES-GCM decrypt of ECDSA Private Key in volatile RAM)
        val masterPrivKey = tokenEngine.unlockAdminPrivateKey(trimmed)
        if (masterPrivKey != null) {
            resetFailureCounter()
            return ActivationOutcome.AdminUnlocked(masterPrivKey)
        }

        // 2. Device-local quick Admin PIN alias (Keystore encrypted)
        val aliasPrivKey = tryUnlockLocalAdminAlias(trimmed)
        if (aliasPrivKey != null) {
            resetFailureCounter()
            return ActivationOutcome.AdminUnlocked(aliasPrivKey)
        }

        // 3. Verify User License Token (HF1....)
        return when (val result = tokenEngine.verifyUserToken(trimmed, deviceId, nowMs)) {
            is TokenVerificationResult.Valid -> {
                resetFailureCounter()
                clockGuard.resetAnchorOnFreshActivation(nowMs)
                vault.putString(KEY_ACTIVE_TOKEN, trimmed)
                ActivationOutcome.UserActivated(
                    LicenseSessionState.ActiveUser(
                        token = trimmed,
                        issuedAtMs = result.issuedAtMs,
                        expiresAtMs = result.expiresAtMs,
                        isDeviceBound = result.isDeviceBound
                    )
                )
            }
            is TokenVerificationResult.Expired -> {
                recordFailure(nowMs)
                ActivationOutcome.Rejected("التوكين منتهي الصلاحية")
            }
            TokenVerificationResult.WrongDevice -> {
                recordFailure(nowMs)
                ActivationOutcome.Rejected("التوكين مخصص لجهاز آخر")
            }
            TokenVerificationResult.InvalidSignature -> {
                recordFailure(nowMs)
                ActivationOutcome.Rejected("توقيع التوكين غير صالح")
            }
            TokenVerificationResult.InvalidFormat -> {
                recordFailure(nowMs)
                ActivationOutcome.Rejected("صيغة التوكين غير صحيحة")
            }
        }
    }

    fun generateUserToken(
        adminPrivateKeyPkcs8: ByteArray,
        targetDeviceId: String,
        deviceBound: Boolean,
        durationMillis: Long
    ): String {
        val normalizedId = if (deviceBound) {
            DeviceFingerprintProvider.normalizeDeviceId(targetDeviceId)
        } else {
            ""
        }
        return tokenEngine.signUserToken(
            privateKeyPkcs8 = adminPrivateKeyPkcs8,
            targetDeviceId = normalizedId,
            deviceBound = deviceBound,
            durationMillis = durationMillis
        )
    }

    fun signAdminRequestPayload(
        adminPrivateKeyPkcs8: ByteArray,
        canonicalPayload: ByteArray
    ): String = tokenEngine.signAdminPayloadBase64Url(adminPrivateKeyPkcs8, canonicalPayload)

    fun inspectToken(rawToken: String, targetDeviceId: String?): TokenInspection? =
        tokenEngine.inspectToken(rawToken, targetDeviceId)

    fun saveLocalAdminAlias(
        customAliasToken: String,
        adminPrivateKeyPkcs8: ByteArray
    ): Boolean {
        val clean = customAliasToken.trim()
        if (clean.length < 6) return false
        val saltAuth = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltEnc = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        var authHash: ByteArray? = null
        var encKey: ByteArray? = null
        return try {
            authHash = deriveAliasBytes(clean, saltAuth)
            encKey = deriveAliasBytes(clean, saltEnc)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(ALIAS_AAD.toByteArray(Charsets.UTF_8))
            val sealedPriv = cipher.doFinal(adminPrivateKeyPkcs8)

            vault.putString(KEY_ALIAS_SALT, Base64.encodeToString(saltAuth, Base64.NO_WRAP))
            vault.putString(KEY_ALIAS_HASH, Base64.encodeToString(authHash, Base64.NO_WRAP))
            vault.putString(KEY_ALIAS_ENC_SALT, Base64.encodeToString(saltEnc, Base64.NO_WRAP))
            vault.putString(KEY_ALIAS_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            vault.putString(KEY_ALIAS_PRIV, Base64.encodeToString(sealedPriv, Base64.NO_WRAP))
            true
        } catch (_: Throwable) {
            false
        } finally {
            authHash?.let { Arrays.fill(it, 0.toByte()) }
            encKey?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    fun hasLocalAdminAlias(): Boolean =
        vault.getString(KEY_ALIAS_HASH) != null && vault.getString(KEY_ALIAS_PRIV) != null

    fun clearLocalAdminAlias() {
        vault.remove(KEY_ALIAS_SALT)
        vault.remove(KEY_ALIAS_HASH)
        vault.remove(KEY_ALIAS_ENC_SALT)
        vault.remove(KEY_ALIAS_IV)
        vault.remove(KEY_ALIAS_PRIV)
    }

    private fun tryUnlockLocalAdminAlias(candidate: String): ByteArray? {
        val saltB64 = vault.getString(KEY_ALIAS_SALT) ?: return null
        val hashB64 = vault.getString(KEY_ALIAS_HASH) ?: return null
        val encSaltB64 = vault.getString(KEY_ALIAS_ENC_SALT) ?: return null
        val ivB64 = vault.getString(KEY_ALIAS_IV) ?: return null
        val privB64 = vault.getString(KEY_ALIAS_PRIV) ?: return null
        var actualHash: ByteArray? = null
        var encKey: ByteArray? = null
        return try {
            val salt = Base64.decode(saltB64, Base64.NO_WRAP)
            val expectedHash = Base64.decode(hashB64, Base64.NO_WRAP)
            actualHash = deriveAliasBytes(candidate.trim(), salt)
            if (!MessageDigest.isEqual(expectedHash, actualHash)) return null

            val encSalt = Base64.decode(encSaltB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val sealedPriv = Base64.decode(privB64, Base64.NO_WRAP)
            encKey = deriveAliasBytes(candidate.trim(), encSalt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(ALIAS_AAD.toByteArray(Charsets.UTF_8))
            cipher.doFinal(sealedPriv)
        } catch (_: Throwable) {
            null
        } finally {
            actualHash?.let { Arrays.fill(it, 0.toByte()) }
            encKey?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    private fun deriveAliasBytes(pin: String, salt: ByteArray): ByteArray {
        return Pbkdf2Helper.deriveKey(
            password = pin.toCharArray(),
            salt = salt,
            iterations = OfflineTokenEngine.PBKDF2_ITERATIONS,
            keyLengthBits = 256
        )
    }

    fun getCloudBackendUrl(): String {
        val saved = vault.getString(KEY_CLOUD_BACKEND_URL)?.trim().orEmpty()
        if (saved.isNotBlank() && isSafePublicHttpsBaseUrl(saved)) return saved
        val buildUrl = BuildConfig.CLOUD_BACKEND_URL.trim().trimEnd('/')
        return if (isSafePublicHttpsBaseUrl(buildUrl)) buildUrl else ""
    }

    fun saveCloudBackendUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            vault.remove(KEY_CLOUD_BACKEND_URL)
            return true
        }
        if (!isSafePublicHttpsBaseUrl(trimmed)) {
            return false
        }
        vault.putString(KEY_CLOUD_BACKEND_URL, trimmed)
        return true
    }

    fun isScreenCaptureProtectionEnabled(): Boolean {
        val explicit = vault.getString(KEY_SCREEN_SECURE_OVERRIDE)
        if (explicit != null) return explicit == "1"
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val isEmulator = Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
            Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.MODEL.contains("Android SDK built for", ignoreCase = true) ||
            Build.HARDWARE.contains("goldfish", ignoreCase = true) ||
            Build.HARDWARE.contains("ranchu", ignoreCase = true)
        return !isDebuggable && !isEmulator
    }

    fun setScreenCaptureProtectionOverride(enabled: Boolean) {
        vault.putString(KEY_SCREEN_SECURE_OVERRIDE, if (enabled) "1" else "0")
    }

    fun revokeCurrentDeviceLicense() {
        vault.remove(KEY_ACTIVE_TOKEN)
    }

    fun runSecurityAudit(): SecurityAuditReport {
        val clockStatus = clockGuard.checkAndAdvanceClock()
        return TamperIntegrityMonitor.audit(
            context = context,
            vault = vault,
            clockTampered = clockStatus is ClockStatus.Tampered
        )
    }

    fun getForwardingConfig(): ForwardingConfig {
        val smsEnabled = vault.getBoolean(KEY_CFG_SMS_ENABLED, true)
        val section = vault.getString(KEY_CFG_SECTION).orEmpty()
        val modeName = vault.getString(KEY_CFG_MODE)
        val mode = runCatching {
            if (modeName != null) SectionMatchMode.valueOf(modeName) else SectionMatchMode.SENDER_ONLY
        }.getOrDefault(SectionMatchMode.SENDER_ONLY)
        val verifiedCount = vault.getInt(KEY_CFG_VERIFIED_COUNT, 0)
        val smsVerified = vault.getBoolean(KEY_CFG_SMS_VERIFIED, false)

        val notifEnabled = vault.getBoolean(KEY_CFG_NOTIF_ENABLED, false)
        val notifPkgs = vault.getString(KEY_CFG_NOTIF_PKGS)
            .orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val notifModeName = vault.getString(KEY_CFG_NOTIF_MODE)
        val notifMode = runCatching {
            if (notifModeName != null) NotificationFormatMode.valueOf(notifModeName)
            else NotificationFormatMode.CONTAINS_KEYWORD
        }.getOrDefault(NotificationFormatMode.CONTAINS_KEYWORD)
        val notifPattern = vault.getString(KEY_CFG_NOTIF_PATTERN).orEmpty()
        val notifVerified = vault.getBoolean(KEY_CFG_NOTIF_VERIFIED, false)

        val phone = vault.getString(KEY_CFG_PHONE).orEmpty()
        val subId = vault.getInt(KEY_CFG_SUB_ID, -1)
        val includeHeader = vault.getBoolean(KEY_CFG_HEADER, true)
        val targetVerified = vault.getBoolean(KEY_CFG_TARGET_VERIFIED, false)
        val enabled = vault.getBoolean(KEY_CFG_ENABLED, false)

        return ForwardingConfig(
            smsForwardingEnabled = smsEnabled,
            sectionName = section,
            matchMode = mode,
            verifiedSectionMatchesCount = verifiedCount,
            smsRuleVerified = smsVerified,
            notificationForwardingEnabled = notifEnabled,
            notificationPackages = notifPkgs,
            notificationFormatMode = notifMode,
            notificationPattern = notifPattern,
            notificationRuleVerified = notifVerified,
            targetPhoneNumber = phone,
            preferredSubscriptionId = subId,
            includeSenderHeader = includeHeader,
            targetVerified = targetVerified,
            channelSelection = ChannelSelection.fromName(vault.getString(KEY_CFG_CHANNEL_SELECTION)),
            telegramConnected = vault.getBoolean(KEY_CFG_TELEGRAM_CONNECTED, false),
            bodyRetentionDays = RetentionPolicy.normalizedDays(
                vault.getInt(KEY_CFG_RETENTION_DAYS, RetentionPolicy.DEFAULT_RETENTION_DAYS)
            ),
            isForwardingEnabled = enabled
        )
    }

    fun saveForwardingConfig(config: ForwardingConfig) {
        vault.putBoolean(KEY_CFG_SMS_ENABLED, config.smsForwardingEnabled)
        vault.putString(KEY_CFG_SECTION, config.sectionName.trim())
        vault.putString(KEY_CFG_MODE, config.matchMode.name)
        vault.putInt(KEY_CFG_VERIFIED_COUNT, config.verifiedSectionMatchesCount)
        vault.putBoolean(KEY_CFG_SMS_VERIFIED, config.smsRuleVerified)

        vault.putBoolean(KEY_CFG_NOTIF_ENABLED, config.notificationForwardingEnabled)
        vault.putString(KEY_CFG_NOTIF_PKGS, config.notificationPackages.joinToString(","))
        vault.putString(KEY_CFG_NOTIF_MODE, config.notificationFormatMode.name)
        vault.putString(KEY_CFG_NOTIF_PATTERN, config.notificationPattern.trim())
        vault.putBoolean(KEY_CFG_NOTIF_VERIFIED, config.notificationRuleVerified)

        vault.putString(KEY_CFG_PHONE, config.targetPhoneNumber.trim())
        vault.putInt(KEY_CFG_SUB_ID, config.preferredSubscriptionId)
        vault.putBoolean(KEY_CFG_HEADER, config.includeSenderHeader)
        vault.putBoolean(KEY_CFG_TARGET_VERIFIED, config.targetVerified)
        vault.putString(KEY_CFG_CHANNEL_SELECTION, config.channelSelection.name)
        vault.putBoolean(KEY_CFG_TELEGRAM_CONNECTED, config.telegramConnected)
        vault.putInt(KEY_CFG_RETENTION_DAYS, RetentionPolicy.normalizedDays(config.bodyRetentionDays))
        vault.putBoolean(KEY_CFG_ENABLED, config.isForwardingEnabled)
    }

    /** True when a backend URL is saved and it passes the public-HTTPS check. */
    fun isCloudBackendConfigured(): Boolean =
        isSafePublicHttpsBaseUrl(getCloudBackendUrl().trim().trimEnd('/'))

    fun getHeartbeatState(): LicenseHeartbeatState = LicenseHeartbeatState(
        lastAttemptAtMs = vault.getLong(KEY_HB_LAST_ATTEMPT_MS, 0L),
        lastSuccessAtMs = vault.getLong(KEY_HB_LAST_SUCCESS_MS, 0L),
        lastStatus = vault.getString(KEY_HB_LAST_STATUS).orEmpty()
            .ifBlank { LicenseHeartbeatState.STATUS_UNKNOWN },
        consecutiveFailures = vault.getInt(KEY_HB_FAILURES, 0)
    )

    fun saveHeartbeatState(state: LicenseHeartbeatState) {
        vault.putLong(KEY_HB_LAST_ATTEMPT_MS, state.lastAttemptAtMs)
        vault.putLong(KEY_HB_LAST_SUCCESS_MS, state.lastSuccessAtMs)
        vault.putString(KEY_HB_LAST_STATUS, state.lastStatus)
        vault.putInt(KEY_HB_FAILURES, state.consecutiveFailures)
    }

    fun onSystemTimeChanged() {
        clockGuard.checkAndAdvanceClock()
    }

    private fun recordFailure(nowMs: Long) {
        val count = vault.getInt(KEY_FAIL_COUNT, 0) + 1
        vault.putInt(KEY_FAIL_COUNT, count)
        val cooldownSec = when {
            count < 3 -> 0L
            count == 3 -> 5L
            count == 4 -> 15L
            count == 5 -> 60L
            else -> 300L
        }
        if (cooldownSec > 0L) {
            vault.putLong(KEY_LOCKOUT_UNTIL_MS, nowMs + cooldownSec * 1000L)
        }
    }

    private fun resetFailureCounter() {
        vault.putInt(KEY_FAIL_COUNT, 0)
        vault.remove(KEY_LOCKOUT_UNTIL_MS)
    }

    fun wipePrivateKey(bytes: ByteArray?) {
        bytes?.let { Arrays.fill(it, 0.toByte()) }
    }

    companion object {
        private const val KEY_ACTIVE_TOKEN = "lic_active_token"
        private const val KEY_FAIL_COUNT = "lic_fail_count"
        private const val KEY_LOCKOUT_UNTIL_MS = "lic_lockout_until"
        private const val KEY_ALIAS_SALT = "adm_alias_salt"
        private const val KEY_ALIAS_HASH = "adm_alias_hash"
        private const val KEY_ALIAS_ENC_SALT = "adm_alias_enc_salt"
        private const val KEY_ALIAS_IV = "adm_alias_iv"
        private const val KEY_ALIAS_PRIV = "adm_alias_priv"
        private const val ALIAS_AAD = "HSN-LOCAL-ALIAS-V2"
        private const val KEY_CLOUD_BACKEND_URL = "cfg_cloud_backend_url"

        private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        private val BLOCKED_SUFFIXES = listOf(".local", ".localhost", ".internal", ".arpa", ".lan", ".home", ".corp", ".localdomain")

        // Each rejected host shape returns early on purpose; collapsing them would hide which
        // rule refused a URL, and the security tests assert on those outcomes.
        @Suppress("ReturnCount")
        fun isSafePublicHttpsBaseUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isEmpty() || trimmed.length > 220) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return false
            if (uri.port != -1 && uri.port != 443) return false
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
            if (host.isBlank() || !host.contains('.') || host.contains('[') || host.contains(']') || host.contains(':')) {
                return false
            }
            if (IPV4_REGEX.matches(host)) return false
            if (host.substringAfterLast('.').all { it.isDigit() }) return false
            if (BLOCKED_SUFFIXES.any { host == it.removePrefix(".") || host.endsWith(it) }) return false
            return true
        }

        private const val KEY_CFG_SMS_ENABLED = "cfg_sms_enabled"
        private const val KEY_CFG_SECTION = "cfg_section_name"
        private const val KEY_CFG_MODE = "cfg_match_mode"
        private const val KEY_CFG_VERIFIED_COUNT = "cfg_verified_count"
        private const val KEY_CFG_SMS_VERIFIED = "cfg_sms_verified"

        private const val KEY_CFG_NOTIF_ENABLED = "cfg_notif_enabled"
        private const val KEY_CFG_NOTIF_PKGS = "cfg_notif_pkgs"
        private const val KEY_CFG_NOTIF_MODE = "cfg_notif_mode"
        private const val KEY_CFG_NOTIF_PATTERN = "cfg_notif_pattern"
        private const val KEY_CFG_NOTIF_VERIFIED = "cfg_notif_verified"

        private const val KEY_CFG_PHONE = "cfg_target_phone"
        private const val KEY_CFG_SUB_ID = "cfg_sub_id"
        private const val KEY_CFG_ENABLED = "cfg_enabled"
        private const val KEY_CFG_HEADER = "cfg_header"
        private const val KEY_CFG_TARGET_VERIFIED = "cfg_target_verified"
        private const val KEY_CFG_CHANNEL_SELECTION = "cfg_channel_selection"
        private const val KEY_CFG_TELEGRAM_CONNECTED = "cfg_telegram_connected"
        private const val KEY_SCREEN_SECURE_OVERRIDE = "sec_flag_secure_override"
        private const val KEY_CFG_RETENTION_DAYS = "cfg_body_retention_days"
        private const val KEY_HB_LAST_ATTEMPT_MS = "hb_last_attempt_ms"
        private const val KEY_HB_LAST_SUCCESS_MS = "hb_last_success_ms"
        private const val KEY_HB_LAST_STATUS = "hb_last_status"
        private const val KEY_HB_FAILURES = "hb_failures"
    }
}
