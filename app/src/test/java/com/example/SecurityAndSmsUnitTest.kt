package com.example

import com.example.data.SectionMatchMode
import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.DeviceFingerprintProvider
import com.example.security.OfflineTokenEngine
import com.example.security.TokenVerificationResult
import com.example.security.VaultStore
import com.example.sms.SectionMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityAndSmsUnitTest {

    private class InMemoryVaultStore : VaultStore {
        private val map = HashMap<String, String>()
        override fun putString(key: String, value: String) { map[key] = value }
        override fun getString(key: String): String? = map[key]
        override fun putLong(key: String, value: Long) { map[key] = value.toString() }
        override fun getLong(key: String, defaultValue: Long): Long = map[key]?.toLongOrNull() ?: defaultValue
        override fun putInt(key: String, value: Int) { map[key] = value.toString() }
        override fun getInt(key: String, defaultValue: Int): Int = map[key]?.toIntOrNull() ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { map[key] = if (value) "1" else "0" }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key]?.let { it == "1" } ?: defaultValue
        override fun remove(key: String) { map.remove(key) }
        override fun flushWrites(): Boolean = true
    }

    @Test
    fun `device fingerprint format validates and detects typos`() {
        val devId = DeviceFingerprintProvider.computeFromRaw("seed-device-alpha-01")
        assertTrue(devId.startsWith("DEV-"))
        assertTrue(DeviceFingerprintProvider.isValidDeviceIdFormat(devId))

        val lastChar = devId.last()
        val alteredChar = if (lastChar == 'A') 'B' else 'A'
        val typo = devId.dropLast(1) + alteredChar
        assertFalse(DeviceFingerprintProvider.isValidDeviceIdFormat(typo))
    }

    @Test
    fun `ecdsa offline token enforces device binding, expiry, inspection, and tamper rejection`() {
        val keyPair = TokenTestFactory.newKeyPair()
        val engine = OfflineTokenEngine(publicKeyBytesOverride = keyPair.public.encoded)

        val deviceA = DeviceFingerprintProvider.computeFromRaw("phone-A")
        val deviceB = DeviceFingerprintProvider.computeFromRaw("phone-B")
        val now = 1_750_000_000_000L

        val token = TokenTestFactory.sign(
            keyPair = keyPair,
            deviceBound = true,
            targetDeviceId = deviceA,
            issuedAtMs = now,
            expiresAtMs = now + 3_600_000L
        )

        val okResult = engine.verifyUserToken(token, deviceA, now + 10_000L)
        assertTrue(okResult is TokenVerificationResult.Valid)

        val wrongDevice = engine.verifyUserToken(token, deviceB, now + 10_000L)
        assertEquals(TokenVerificationResult.WrongDevice, wrongDevice)

        val expired = engine.verifyUserToken(token, deviceA, now + 3_700_000L)
        assertTrue(expired is TokenVerificationResult.Expired)

        val tampered = token.dropLast(3) + "AAA"
        val badSig = engine.verifyUserToken(tampered, deviceA, now + 10_000L)
        assertTrue(badSig is TokenVerificationResult.InvalidSignature || badSig is TokenVerificationResult.InvalidFormat)

        val inspectedA = engine.inspectToken(token, deviceA, now + 10_000L)
        assertNotNull(inspectedA)
        assertTrue(inspectedA!!.signatureValid)
        assertEquals(true, inspectedA.matchesGivenDevice)

        val inspectedB = engine.inspectToken(token, deviceB, now + 10_000L)
        assertEquals(false, inspectedB!!.matchesGivenDevice)
    }

    @Test
    fun `a token signed by another key is refused`() {
        val issuedByServer = TokenTestFactory.newKeyPair()
        val otherKey = TokenTestFactory.newKeyPair()
        val engine = OfflineTokenEngine(publicKeyBytesOverride = otherKey.public.encoded)
        val device = DeviceFingerprintProvider.computeFromRaw("phone-C")
        val now = 1_750_000_000_000L

        val token = TokenTestFactory.sign(
            keyPair = issuedByServer,
            deviceBound = false,
            targetDeviceId = device,
            issuedAtMs = now,
            expiresAtMs = now + 86_400_000L
        )
        assertEquals(TokenVerificationResult.InvalidSignature, engine.verifyUserToken(token, device, now + 1000L))
    }

    @Test
    fun `clock guard detects backward clock rollback`() {
        val vault = InMemoryVaultStore()
        val guard = ClockGuard(vault)

        guard.resetAnchorOnFreshActivation(nowWallMs = 1_750_000_000_000L, elapsedRealtimeMs = 10_000L)
        val ok = guard.checkAndAdvanceClock(nowWallMs = 1_750_000_060_000L, elapsedRealtimeMs = 70_000L)
        assertTrue(ok is ClockStatus.Valid)

        val tampered = guard.checkAndAdvanceClock(nowWallMs = 1_749_996_460_000L, elapsedRealtimeMs = 80_000L)
        assertEquals(ClockStatus.Tampered, tampered)
    }

    @Test
    fun `section matcher handles normalization, body match, anti-loop and dedupe`() {
        assertTrue(
            SectionMatcher.matches(
                sectionQuery = "vf cash",
                mode = SectionMatchMode.SENDER_ONLY,
                senderAddress = "VF-Cash",
                messageBody = "تم استلام 500 جنيه"
            )
        )
        assertTrue(
            SectionMatcher.matches(
                sectionQuery = "فودافون كاش",
                mode = SectionMatchMode.SENDER_OR_BODY,
                senderAddress = "Vodafone",
                messageBody = "محفظة فودافون كاش: تم تحويل مبلغ"
            )
        )
        assertTrue(SectionMatcher.similarityScore("VF-Cach", "VF-Cash") >= 45)
        assertTrue(SectionMatcher.isSamePhoneNumber("+201012345678", "01012345678"))
        assertFalse(SectionMatcher.isSamePhoneNumber("VF-Cash", "01012345678"))
        val h1 = SectionMatcher.computeDedupeHash("VF-Cash", "تم تحويل 100 ج")
        val h2 = SectionMatcher.computeDedupeHash("vf-cash", "تم  تحويل 100 ج")
        assertEquals(h1, h2)
    }
}
