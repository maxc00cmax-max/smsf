package com.example

import com.example.data.SectionMatchMode
import com.example.security.ClockGuard
import com.example.security.ClockStatus
import com.example.security.DeviceFingerprintProvider
import com.example.security.OfflineTokenEngine
import com.example.security.Pbkdf2Helper
import com.example.security.TokenVerificationResult
import com.example.security.VaultStore
import com.example.sms.SectionMatcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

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
    }

    private fun createEphemeralTestEngine(adminPasscode: String): Pair<OfflineTokenEngine, ByteArray> {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val kp = kpg.generateKeyPair()
        val pubDer = kp.public.encoded
        val privDer = kp.private.encoded

        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val aesKey = Pbkdf2Helper.deriveKey(
            password = adminPasscode.toCharArray(),
            salt = salt,
            iterations = OfflineTokenEngine.PBKDF2_ITERATIONS,
            keyLengthBits = 256
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(OfflineTokenEngine.ADMIN_AAD.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(privDer)
        return OfflineTokenEngine(pubDer, salt, iv, ct) to privDer
    }

    @Test
    fun `pbkdf2 helper matches standard JCA PBKDF2WithHmacSHA256 bit for bit`() {
        val password = "SAMPLE-VERIFY-KEY-123".toCharArray()
        val salt = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password, salt, 1000, 256))
            .encoded
        val actual = Pbkdf2Helper.deriveKey(password, salt, 1000, 256)
        assertArrayEquals(expected, actual)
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
        val adminSecret = "TEST-ADMIN-PASS-7744"
        val (engine, _) = createEphemeralTestEngine(adminSecret)

        assertNull(engine.unlockAdminPrivateKey("WRONG-ADMIN-PASS"))
        val unlockedPriv = engine.unlockAdminPrivateKey(adminSecret)
        assertNotNull(unlockedPriv)

        val deviceA = DeviceFingerprintProvider.computeFromRaw("phone-A")
        val deviceB = DeviceFingerprintProvider.computeFromRaw("phone-B")
        val now = 1_750_000_000_000L

        val token = engine.signUserToken(
            privateKeyPkcs8 = unlockedPriv!!,
            targetDeviceId = deviceA,
            deviceBound = true,
            durationMillis = 3_600_000L,
            nowMillis = now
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

    @Test
    fun `admin unlock normalizes bidi marks, lowercase, dashes, spaces, and arabic digits`() {
        val passcode = "ADM-SHIELD-1234-ABCD-5678"
        val (engine, _) = createEphemeralTestEngine(passcode)

        assertNotNull(engine.unlockAdminPrivateKey("\u200Fadm\u2013shield\u2014١٢٣٤ abcd 5678\u200E"))
        assertNotNull(engine.unlockAdminPrivateKey("توكين الأدمن: ADM-SHIELD-1234-ABCD-5678"))
        assertNotNull(engine.unlockAdminPrivateKey("admshield1234abcd5678"))
        assertNull(engine.unlockAdminPrivateKey("ADM-SHIELD-9999-XXXX-0000"))
    }
}
