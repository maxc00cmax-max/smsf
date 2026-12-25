package com.example

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.NotificationFormatMode
import com.example.data.OfflineActivation
import com.example.data.OfflineActivationService
import com.example.data.OfflineExpiryEnforcer
import com.example.data.OfflineLicence
import com.example.data.OfflineRecovery
import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.DeviceFingerprintProvider
import com.example.security.OfflineEditionStore
import com.example.security.OfflineExpiryPolicy
import com.example.security.OfflineToken
import com.example.security.OfflineTokenEngine
import com.example.security.TokenVerificationResult
import com.example.security.VaultStore
import com.example.sms.AppHealthReporter
import com.example.sms.NotificationDedupeTracker
import com.example.sms.PermissionsSnapshot
import com.example.ui.AppScreen
import com.example.ui.LaunchDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineEditionAuditTest {

    private class MemoryVault : VaultStore {
        val values = mutableMapOf<String, String>()
        var flushCount = 0

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getString(key: String): String? = values[key]
        override fun putLong(key: String, value: Long) {
            values[key] = value.toString()
        }

        override fun getLong(key: String, defaultValue: Long): Long = values[key]?.toLongOrNull() ?: defaultValue
        override fun putInt(key: String, value: Int) {
            values[key] = value.toString()
        }

        override fun getInt(key: String, defaultValue: Int): Int = values[key]?.toIntOrNull() ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value.toString()
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key]?.toBooleanStrictOrNull() ?: defaultValue

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun flushWrites(): Boolean {
            flushCount++
            return true
        }
    }

    private val now = 1_750_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun `offline token rejects unsupported version, blank user deviceId, and invalid timestamps`() {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

        fun signRaw(json: String): String {
            val payload = json.toByteArray(Charsets.UTF_8)
            val sig = Signature.getInstance("SHA256withECDSA").run {
                initSign(keys.private)
                update(payload)
                sign()
            }
            val enc = Base64.getUrlEncoder().withoutPadding()
            return "${OfflineToken.PREFIX}.${enc.encodeToString(payload)}.${enc.encodeToString(sig)}"
        }

        val badVersion = signRaw(
            """{"v":2,"kind":"user","deviceId":"pilot","issuedAtMs":${now - day},"expiresAtMs":${now + day}}"""
        )
        assertTrue(OfflineToken.verify(badVersion, keys.public, OfflineToken.KIND_USER, now) is OfflineToken.Verification.Rejected)

        val missingVersion = signRaw(
            """{"kind":"user","deviceId":"pilot","issuedAtMs":${now - day},"expiresAtMs":${now + day}}"""
        )
        assertTrue(OfflineToken.verify(missingVersion, keys.public, OfflineToken.KIND_USER, now) is OfflineToken.Verification.Rejected)

        val blankDevice = OfflineToken.encode(
            OfflineToken.Claims(OfflineToken.KIND_USER, "", now - day, now + day),
            keys.private
        )
        assertTrue(OfflineToken.verify(blankDevice, keys.public, OfflineToken.KIND_USER, now) is OfflineToken.Verification.Rejected)

        val negativeExpiry = OfflineToken.encode(
            OfflineToken.Claims(OfflineToken.KIND_USER, "pilot", now - day, -1L),
            keys.private
        )
        assertTrue(OfflineToken.verify(negativeExpiry, keys.public, OfflineToken.KIND_USER, now) is OfflineToken.Verification.Rejected)

        val expiresBeforeIssue = OfflineToken.encode(
            OfflineToken.Claims(OfflineToken.KIND_USER, "pilot", now - day, now - 2 * day),
            keys.private
        )
        assertTrue(OfflineToken.verify(expiresBeforeIssue, keys.public, OfflineToken.KIND_USER, now) is OfflineToken.Verification.Rejected)

        val nonPositiveIssued = OfflineToken.encode(
            OfflineToken.Claims(OfflineToken.KIND_USER, "pilot", 0L, now + day),
            keys.private
        )
        assertTrue(OfflineToken.verify(nonPositiveIssued, keys.public, OfflineToken.KIND_USER, now) is OfflineToken.Verification.Rejected)
    }

    @Test
    fun `offline activation enforces expectedDeviceId when provided`() {
        val vault = MemoryVault()
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val token = OfflineToken.encode(
            OfflineToken.Claims(OfflineToken.KIND_USER, "device-A", now - 1000L, now + day),
            keys.private
        )
        val adminToken = OfflineToken.encode(
            OfflineToken.Claims(OfflineToken.KIND_ADMIN, "device-A", now - 1000L, OfflineToken.NO_EXPIRY),
            keys.private
        )

        val boundToB = OfflineActivationService(
            vault = vault,
            offlineKey = { keys.public },
            expectedDeviceId = { "device-B" }
        )
        assertTrue(boundToB.activate(token, now) is OfflineActivation.Rejected)
        assertTrue(boundToB.recoverWithAdmin(adminToken, now) is OfflineRecovery.Rejected)

        val boundToA = OfflineActivationService(
            vault = vault,
            offlineKey = { keys.public },
            expectedDeviceId = { "device-A" }
        )
        assertTrue(boundToA.activate(token, now) is OfflineActivation.Activated)
        assertTrue(boundToA.recoverWithAdmin(adminToken, now) is OfflineRecovery.Accepted)
    }

    @Test
    fun `offline licence fails closed when expiry is missing or zero`() {
        val vault = MemoryVault()
        OfflineEditionStore(vault).activate("pilot", 0L, now)
        assertEquals(LicenseSessionState.Locked, OfflineLicence.session(vault, now))
    }

    @Test
    fun `offline token renewal clears stale grace warning marker`() {
        val vault = MemoryVault()
        val edition = OfflineEditionStore(vault)
        edition.activate("pilot", now, now - day)
        val enforcer = OfflineExpiryEnforcer(
            edition = edition,
            currentConfig = { ForwardingConfig(isForwardingEnabled = true) },
            saveConfig = {},
            nowMs = { now }
        )
        assertEquals(OfflineExpiryPolicy.WARNING, enforcer.enforce())
        assertTrue(edition.lastExpiryWarningAtMs() > 0L)

        edition.activate("pilot", now + 30 * day, now)
        assertEquals(0L, edition.lastExpiryWarningAtMs())
    }

    @Test
    fun `clock guard skips cross-boot elapsed comparison and flushes tamper writes`() {
        val vault = MemoryVault()
        val guard = ClockGuard(vault)
        assertTrue(guard.checkAndAdvanceClock(nowWallMs = now, elapsedRealtimeMs = 5_000L, bootCount = 1) is ClockStatus.Valid)
        // New boot with higher elapsedRealtimeMs but only 10s wall progress must NOT false-trigger tamper
        assertTrue(guard.checkAndAdvanceClock(nowWallMs = now + 10_000L, elapsedRealtimeMs = 600_000L, bootCount = 2) is ClockStatus.Valid)
        // Backward wall-clock jump DOES trigger tamper and flushes immediately
        val flushesBefore = vault.flushCount
        assertEquals(ClockStatus.Tampered, guard.checkAndAdvanceClock(nowWallMs = now - 10 * 60_000L, elapsedRealtimeMs = 610_000L, bootCount = 2))
        assertTrue(vault.flushCount > flushesBefore)
    }

    @Test
    fun `offline token engine rejects blank deviceId and inverted timestamps`() {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val engine = OfflineTokenEngine(publicKeyBytesOverride = keys.public.encoded)
        val nowSec = now / 1000L

        fun mint(privateKey: PrivateKey, issuedSec: Long, expiresSec: Long, devId: String): String {
            val payload = ByteBuffer.allocate(30)
                .put(1.toByte())
                .put(1.toByte()) // device bound
                .put(DeviceFingerprintProvider.deviceIdHash8Bytes(devId))
                .putLong(issuedSec)
                .putLong(expiresSec)
                .putInt(42)
                .array()
            val sig = Signature.getInstance("SHA256withECDSA").run {
                initSign(privateKey)
                update(payload)
                sign()
            }
            val packet = ByteBuffer.allocate(2 + payload.size + sig.size)
                .putShort(sig.size.toShort())
                .put(payload)
                .put(sig)
                .array()
            return OfflineTokenEngine.TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(packet)
        }

        val validToken = mint(keys.private, nowSec - 60, nowSec + 3600, "dev-1")
        assertEquals(TokenVerificationResult.WrongDevice, engine.verifyUserToken(validToken, "", now))

        val invertedToken = mint(keys.private, nowSec + 60, nowSec - 60, "dev-1")
        assertEquals(TokenVerificationResult.InvalidFormat, engine.verifyUserToken(invertedToken, "dev-1", now))
    }

    @Test
    fun `health reporter flags corrupted offline expiry and grace remaining days`() {
        val basePerms = PermissionsSnapshot(
            receiveSms = true,
            readSms = true,
            sendSms = true,
            readPhoneState = true,
            postNotifications = true,
            notificationAccessGranted = true,
            batteryOptimizationIgnored = true,
            backgroundUnrestricted = true,
            backgroundDataAllowed = true,
            autoRevokeWhitelisted = true
        )
        val cfg = ForwardingConfig(
            smsForwardingEnabled = true,
            sectionName = "Bank",
            smsRuleVerified = true,
            isForwardingEnabled = true,
            hasDestinationStore = true,
            destinations = listOf(DispatchDestination.telegram("123:abc", "111", "Bot"))
        )

        val corrupted = AppHealthReporter.buildSnapshot(
            AppHealthReporter.HealthInput(
                config = cfg,
                permissions = basePerms,
                listenerConnected = true,
                queuedCount = 0,
                droppedCount = 0,
                securityAudit = null,
                licenseActive = true,
                offlineEdition = true,
                offlineExpiresAtMs = 0L,
                nowMs = now
            )
        )
        assertFalse(corrupted.isHealthy)
        assertTrue(corrupted.issues.any { it.contains("مفقودة أو تالفة") })

        val grace = AppHealthReporter.buildSnapshot(
            AppHealthReporter.HealthInput(
                config = cfg,
                permissions = basePerms,
                listenerConnected = true,
                queuedCount = 0,
                droppedCount = 0,
                securityAudit = null,
                licenseActive = true,
                offlineEdition = true,
                offlineExpiresAtMs = now - day,
                nowMs = now
            )
        )
        assertFalse(grace.isHealthy)
        assertTrue(grace.issues.any { it.contains("مهلة متبقية: 6 يوم") })
    }

    @Test
    fun `per-bot notification filter makes notification source ready and reports effective package count`() {
        val bot = DispatchDestination.telegram("123:abc", "111", "WA Bot").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.whatsapp", "com.whatsapp.w4b")
        )
        val cfg = ForwardingConfig(
            smsForwardingEnabled = false,
            notificationForwardingEnabled = true,
            notificationRuleVerified = true,
            notificationPackages = emptySet(),
            notificationFormatMode = NotificationFormatMode.CONTAINS_KEYWORD,
            notificationPattern = "",
            channelSelection = com.example.data.ChannelSelection.TELEGRAM_ONLY,
            hasDestinationStore = true,
            destinations = listOf(bot)
        )
        assertTrue(cfg.isNotificationSourceReady)
        assertTrue(cfg.isReadyToForward)
        assertEquals(2, cfg.effectiveNotificationPackages().size)
        assertEquals("2 تطبيق", cfg.notificationScopeLabel())
    }

    @Test
    fun `notification dedupe survives tiny backward clock drift`() {
        NotificationDedupeTracker.reset()
        NotificationDedupeTracker.recordForwarded("k1", "com.whatsapp", "hash1", now, now)
        // Small 30-second backward NTP sync must still detect duplicate
        assertTrue(NotificationDedupeTracker.isDuplicate("k1", "com.whatsapp", "hash1", now, now - 30_000L))
        NotificationDedupeTracker.reset()
    }

    @Test
    fun `launch destination preserves admin recovery screen across refreshes`() {
        val state = LaunchDestination.State(
            currentScreen = AppScreen.ACTIVATION,
            adminSessionActive = false,
            adminSessionExpired = false,
            offlineEdition = true,
            gatedBuild = true,
            offlinePinVerified = false,
            hasPin = true,
            licenceActive = true,
            offlineRecoveringAdmin = true
        )
        assertEquals(AppScreen.ACTIVATION, LaunchDestination.nextScreen(state))
        assertEquals(AppScreen.PIN_ENTRY, LaunchDestination.nextScreen(state.copy(offlineRecoveringAdmin = false)))
    }

    @Test
    fun `saveReceiveSubscriptionId respects SettingsLockStore latch and clock tamper blocks offline activation audit`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val vault = MemoryVault()
        val guard = ClockGuard(vault)
        val repo = com.example.data.SecurityRepository(context, vault = vault, clockGuard = guard)

        // Latch SettingsLockStore without offline edition and verify saveReceiveSubscriptionId is refused
        com.example.data.SettingsLockStore(vault).latch(now)
        assertFalse(repo.saveReceiveSubscriptionId(2))

        // Simulate prior valid time anchor and subsequent backward clock jump -> offline activation audit rejects
        guard.checkAndAdvanceClock(nowWallMs = System.currentTimeMillis() + 10L * 60_000L, elapsedRealtimeMs = 1_000L, bootCount = -1)
        val rejection = repo.offlineActivationSecurityRejection()
        assertNotNull(rejection)
    }

    @Test
    fun `capability notifications uses effective packages across per-bot filters`() {
        val bot = DispatchDestination.telegram("123:abc", "111", "WA Bot").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.whatsapp")
        )
        val cfg = ForwardingConfig(
            notificationForwardingEnabled = true,
            notificationRuleVerified = true,
            notificationPackages = emptySet(),
            channelSelection = com.example.data.ChannelSelection.TELEGRAM_ONLY,
            hasDestinationStore = true,
            destinations = listOf(bot)
        )
        val cap = com.example.ui.user.CapabilityStatusPolicy.notifications(
            captureEnabled = cfg.notificationForwardingEnabled,
            listenerConnected = true,
            selectedApps = cfg.effectiveNotificationPackages(),
            ruleVerified = cfg.notificationRuleVerified,
            destinationReady = cfg.isDestinationReady,
            captureAll = cfg.notificationCaptureAll
        )
        assertTrue(cap.ready)
        assertEquals(null, cap.blockingReason)
    }
}
