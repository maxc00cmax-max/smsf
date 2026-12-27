package com.example.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.provider.Settings
import com.example.BuildConfig
import com.example.data.channel.TelegramCredentialStore
import com.example.security.AdminSessionPolicy
import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.DeviceFingerprintProvider
import com.example.security.KeystoreVault
import com.example.security.LicenseHeartbeatState
import com.example.security.OfflineEditionStore
import com.example.security.OfflineTokenEngine
import com.example.security.PendingLicenseRequest
import com.example.security.PinLockoutPolicy
import com.example.security.SecurityAuditReport
import com.example.security.TamperIntegrityMonitor
import com.example.security.TokenInspection
import com.example.security.TokenVerificationResult
import com.example.security.VaultStore
import com.example.sms.BotRoutingPolicy
import java.net.URI

sealed interface ActivationOutcome {
    data class UserActivated(val state: LicenseSessionState.ActiveUser) : ActivationOutcome

    /**
     * The typed value is not a licence token, so it is an admin login. The server checks it and
     * hands back a session; nothing about the admin lives on the phone any more.
     */
    data class AdminLoginRequired(val normalizedToken: String) : ActivationOutcome
    data class RateLimited(val remainingSeconds: Long) : ActivationOutcome
    data class Rejected(val reasonArabic: String) : ActivationOutcome
}

class SecurityRepository(
    private val context: Context,
    private val vault: VaultStore = KeystoreVault(context),
    private val tokenEngine: OfflineTokenEngine = OfflineTokenEngine(),
    private val clockGuard: ClockGuard = ClockGuard(vault)
) {
    val deviceId: String by lazy { DeviceFingerprintProvider.getDeviceId(context) }

    /** The destination list, in the vault next to the rest of the settings. */
    val destinationStore: DispatchDestinationStore by lazy { DispatchDestinationStore(vault) }

    private val legacyTelegramCredentials: TelegramCredentialStore by lazy { TelegramCredentialStore(vault) }

    fun evaluateActiveLicense(): LicenseSessionState {
        // The ungated build: no token, no clock anchor, no server. The licence code below is
        // untouched and still runs in every other build; this is the one switch.
        if (!BuildConfig.LICENSE_GATE_ENABLED) {
            return LicenseSessionState.ActiveUser(
                token = "",
                issuedAtMs = 0L,
                expiresAtMs = Long.MAX_VALUE,
                isDeviceBound = false,
                isUngated = true
            )
        }
        val clockStatus = clockGuard.checkAndAdvanceClock(bootCount = currentBootCount())
        if (clockStatus is ClockStatus.Tampered) {
            return LicenseSessionState.ClockTampered
        }
        val trustedNowMs = (clockStatus as ClockStatus.Valid).trustedNowMs
        // The offline edition is its own authority: the signed token she activated with is the
        // licence, and its expiry is enforced by OfflineExpiryEnforcer. Checking ClockGuard first
        // ensures rolling the clock backward cannot keep an expired offline token alive.
        OfflineLicence.session(vault, trustedNowMs)?.let { return it }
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

        // 1. Anything that is not a licence token is an admin login, checked by the server.
        if (!trimmed.startsWith(OfflineTokenEngine.TOKEN_PREFIX)) {
            return if (AdminSessionPolicy.isTokenShaped(trimmed)) {
                ActivationOutcome.AdminLoginRequired(AdminSessionPolicy.normalizeToken(trimmed))
            } else {
                ActivationOutcome.Rejected("صيغة التوكين غير صحيحة")
            }
        }

        // 2. Verify User License Token (HF1....)
        return when (val result = tokenEngine.verifyUserToken(trimmed, deviceId, nowMs)) {
            is TokenVerificationResult.Valid -> {
                resetFailureCounter()
                clockGuard.resetAnchorOnFreshActivation(nowMs, bootCount = currentBootCount())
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

    fun inspectToken(rawToken: String, targetDeviceId: String?): TokenInspection? =
        tokenEngine.inspectToken(rawToken, targetDeviceId)

    fun saveAdminSession(session: String, expiresAtMs: Long) {
        vault.putString(KEY_ADMIN_SESSION, session)
        vault.putLong(KEY_ADMIN_SESSION_EXPIRES, expiresAtMs)
    }

    fun adminSession(): String? = vault.getString(KEY_ADMIN_SESSION)

    fun adminSessionExpiresAtMs(): Long = vault.getLong(KEY_ADMIN_SESSION_EXPIRES, 0L)

    fun isAdminSessionUsable(nowMs: Long = System.currentTimeMillis()): Boolean =
        AdminSessionPolicy.isUsableSession(adminSession(), adminSessionExpiresAtMs(), nowMs)

    fun clearAdminSession() {
        vault.remove(KEY_ADMIN_SESSION)
        vault.remove(KEY_ADMIN_SESSION_EXPIRES)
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
        // The session lives with the cloud repository, which clears it alongside the token; this
        // removes the licence itself.
        vault.remove(KEY_ACTIVE_TOKEN)
    }

    fun runSecurityAudit(): SecurityAuditReport {
        val clockStatus = clockGuard.checkAndAdvanceClock(bootCount = currentBootCount())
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
        val notifCaptureAll = vault.getBoolean(KEY_CFG_NOTIF_ALL, false)
        val notifCaptureOngoing = vault.getBoolean(KEY_CFG_NOTIF_ONGOING, true)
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

        // An upgraded phone has one bot and one number and no list yet: the migration copies them
        // in, token and all, so nothing has to be entered a second time.
        val destinations = destinationStore.migrateLegacyIfEmpty(phone, legacyTelegramCredentials.load())
        val telegramReady = destinations.any { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }

        return ForwardingConfig(
            smsForwardingEnabled = smsEnabled,
            sectionName = section,
            matchMode = mode,
            verifiedSectionMatchesCount = verifiedCount,
            smsRuleVerified = smsVerified,
            notificationForwardingEnabled = notifEnabled,
            notificationPackages = notifPkgs,
            notificationCaptureAll = notifCaptureAll,
            notificationCaptureOngoing = notifCaptureOngoing,
            notificationFormatMode = notifMode,
            notificationPattern = notifPattern,
            notificationRuleVerified = notifVerified,
            targetPhoneNumber = phone,
            preferredSubscriptionId = subId,
            receiveSubscriptionId = vault.getInt(KEY_CFG_RECEIVE_SUB_ID, -1),
            includeSenderHeader = includeHeader,
            targetVerified = targetVerified,
            channelSelection = ChannelSelection.fromName(vault.getString(KEY_CFG_CHANNEL_SELECTION)),
            destinations = destinations,
            hasDestinationStore = true,
            telegramConnected = telegramReady,
            bodyRetentionDays = RetentionPolicy.normalizedDays(
                vault.getInt(KEY_CFG_RETENTION_DAYS, RetentionPolicy.DEFAULT_RETENTION_DAYS)
            ),
            isForwardingEnabled = enabled
        )
    }

    /** Frozen with the rest of the settings once locked by offline activation or the one-way latch. */
    fun saveReceiveSubscriptionId(subscriptionId: Int): Boolean {
        if (SettingsLockStore(vault).locked()) return false
        vault.putInt(KEY_CFG_RECEIVE_SUB_ID, subscriptionId)
        vault.flushWrites()
        return true
    }

    /** Returns an Arabic rejection reason if clock tampering or environment threats block offline activation. */
    fun offlineActivationSecurityRejection(): String? {
        val audit = runSecurityAudit()
        if (!audit.hasCriticalThreat) return null
        return when {
            audit.isClockTampered -> "تم رصد تغيير في وقت الجهاز — أعد ضبط الساعة تلقائياً أولاً"
            audit.isSignatureMismatch -> "توقيع ملف التطبيق غير مطابق للنسخة الرسمية"
            else -> "بيئة غير آمنة: أوقف المتتبع أو التطبيق المستنسخ"
        }
    }

    /**
     * @param origin who is saving. Her own changes are refused once the offline edition is activated
     * and has been opened, because she asked that nobody changes the settings after that. The app's
     * own safety writes (switching forwarding off when there is nowhere to deliver) still go through,
     * or a frozen install could end up running with no destination.
     * @return false when the settings are frozen and nothing was written.
     */
    fun saveForwardingConfig(config: ForwardingConfig, origin: SaveOrigin = SaveOrigin.USER): Boolean {
        if (SettingsFreezePolicy.refuses(origin, SettingsLockStore(vault).locked())) return false
        vault.putBoolean(KEY_CFG_SMS_ENABLED, config.smsForwardingEnabled)
        vault.putString(KEY_CFG_SECTION, config.sectionName.trim())
        vault.putString(KEY_CFG_MODE, config.matchMode.name)
        vault.putInt(KEY_CFG_VERIFIED_COUNT, config.verifiedSectionMatchesCount)
        vault.putBoolean(KEY_CFG_SMS_VERIFIED, config.smsRuleVerified)

        vault.putBoolean(KEY_CFG_NOTIF_ENABLED, config.notificationForwardingEnabled)
        vault.putString(KEY_CFG_NOTIF_PKGS, config.notificationPackages.joinToString(","))
        vault.putBoolean(KEY_CFG_NOTIF_ALL, config.notificationCaptureAll)
        vault.putBoolean(KEY_CFG_NOTIF_ONGOING, config.notificationCaptureOngoing)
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
        vault.flushWrites()

        // The notification listener cannot open the vault on every notification, so it reads this
        // plain snapshot instead. Writing it here, in the one place the configuration is saved,
        // keeps the two from drifting apart.
        val packages = BotRoutingPolicy.effectiveAllowedPackages(config, destinationStore.load())
        NotificationCapturePolicy.save(
            context = context,
            enabled = config.notificationForwardingEnabled,
            packages = packages,
            // Capture everything unless she narrowed it: a source that silently skips apps is the
            // reason a notification never arrived and nothing said why.
            captureAll = config.notificationCaptureAll ||
                (config.notificationForwardingEnabled && packages.isEmpty()),
            captureOngoing = config.notificationCaptureOngoing
        )
        return true
    }

    /** Rewrites the plain capture snapshot from the encrypted configuration. Run at startup. */
    fun refreshNotificationCapturePolicy() {
        val config = getForwardingConfig()
        val packages = BotRoutingPolicy.effectiveAllowedPackages(config, destinationStore.load())
        NotificationCapturePolicy.save(
            context = context,
            enabled = config.notificationForwardingEnabled,
            packages = packages,
            captureAll = config.notificationCaptureAll ||
                (config.notificationForwardingEnabled && packages.isEmpty()),
            captureOngoing = config.notificationCaptureOngoing
        )
    }

    /**
     * Restarts the clock anchor after the device clock was set wrong. Only reachable from an admin
     * session: it is the one way out of a forward clock jump, which the automatic recovery cannot
     * undo.
     */
    fun resetClockAnchor() {
        clockGuard.resetAnchor(bootCount = currentBootCount())
    }

    /** A single encrypted value keeps both cursor fields together across process restarts. */
    fun inboxWatermarkMs(): Long = vault.getString(INBOX_POSITION_PREF)?.substringBefore(':')?.toLongOrNull()
        ?: vault.getLong(KEY_INBOX_WATERMARK_MS, 0L)

    fun inboxWatermarkId(): Long = vault.getString(INBOX_POSITION_PREF)?.substringAfter(':')?.toLongOrNull()
        ?: Long.MAX_VALUE

    /**
     * The PIN lockout state, written on every wrong try. It lives in the vault, not in memory, so
     * force-quitting the app resumes the same count instead of clearing it.
     */
    fun pinLockoutState(): PinLockoutPolicy.State {
        val raw = vault.getString(KEY_PIN_LOCKOUT) ?: return PinLockoutPolicy.State()
        val attempts = raw.substringBefore(':').toIntOrNull() ?: return PinLockoutPolicy.State()
        val lockedUntil = raw.substringAfter(':', "").toLongOrNull() ?: 0L
        return PinLockoutPolicy.State(attempts, lockedUntil)
    }

    fun savePinLockoutState(state: PinLockoutPolicy.State) {
        vault.putString(KEY_PIN_LOCKOUT, "${state.wrongAttempts}:${state.lockedUntilMs}")
        vault.flushWrites()
    }

    fun saveInboxPosition(date: Long, id: Long) {
        vault.putString(INBOX_POSITION_PREF, "$date:$id")
        vault.flushWrites()
    }

    /** The licence issue the admin asked for and has not had answered yet, if any. */
    fun pendingLicenseRequest(): PendingLicenseRequest? =
        PendingLicenseRequest.decode(vault.getString(KEY_PENDING_LICENSE_REQUEST))

    fun rememberPendingLicenseRequest(request: PendingLicenseRequest) {
        vault.putString(KEY_PENDING_LICENSE_REQUEST, request.encode())
    }

    fun clearPendingLicenseRequest() {
        vault.remove(KEY_PENDING_LICENSE_REQUEST)
    }

    /** True when a backend URL is saved and it passes the public-HTTPS check. */
    fun isCloudBackendConfigured(): Boolean =
        isSafePublicHttpsBaseUrl(getCloudBackendUrl().trim().trimEnd('/'))

    /**
     * True only when this install actually relies on the cloud license server for heartbeats.
     * Offline-token activations and ungated (-PlicenseGate=false) builds must never be paused or
     * flagged as unverified even if a build-time CLOUD_BACKEND_URL is baked in.
     */
    fun isServerHeartbeatRequired(): Boolean =
        BuildConfig.LICENSE_GATE_ENABLED &&
            !OfflineEditionStore(vault).isOfflineEdition() &&
            isCloudBackendConfigured()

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
        clockGuard.checkAndAdvanceClock(bootCount = currentBootCount())
    }

    private fun currentBootCount(): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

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

    companion object {
        private const val KEY_ACTIVE_TOKEN = "lic_active_token"
        private const val KEY_FAIL_COUNT = "lic_fail_count"
        private const val KEY_LOCKOUT_UNTIL_MS = "lic_lockout_until"
        private const val KEY_ADMIN_SESSION = "adm_session"
        private const val KEY_ADMIN_SESSION_EXPIRES = "adm_session_expires"
        private const val KEY_CLOUD_BACKEND_URL = "cfg_cloud_backend_url"

        private val IPV4_REGEX = Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$")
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
        private const val KEY_CFG_NOTIF_ALL = "cfg_notif_all"
        private const val KEY_CFG_NOTIF_ONGOING = "cfg_notif_ongoing"
        private const val KEY_CFG_NOTIF_MODE = "cfg_notif_mode"
        private const val KEY_CFG_NOTIF_PATTERN = "cfg_notif_pattern"
        private const val KEY_CFG_NOTIF_VERIFIED = "cfg_notif_verified"

        private const val KEY_CFG_PHONE = "cfg_target_phone"
        private const val KEY_CFG_SUB_ID = "cfg_sub_id"
        private const val KEY_CFG_RECEIVE_SUB_ID = "cfg_receive_sub_id"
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
        private const val KEY_PENDING_LICENSE_REQUEST = "pending_license_request"
        private const val INBOX_POSITION_PREF = "sms_inbox_pos"
        private const val KEY_INBOX_WATERMARK_MS = "inbox_catch_up_watermark_ms"
        private const val KEY_PIN_LOCKOUT = "pin_lockout_state"
    }
}
