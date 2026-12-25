package com.example.security

import android.util.Base64
import org.json.JSONObject
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature

/**
 * A signed, offline activation token.
 *
 * Nothing here talks to a server: the app carries the public half of one key, and a token signed with
 * the private half is the only thing that opens the app. Two kinds are signed with the same key and
 * told apart by the payload: a [KIND_USER] token opens the app, and a [KIND_ADMIN] token is the
 * separate admin credential she asked for.
 *
 * The signature covers the payload bytes exactly as they travel, so changing one character of the
 * payload, including swapping `user` for `admin`, breaks it. Verification is fail-closed: any doubt,
 * any parse error, any missing field is a rejection.
 */
object OfflineToken {

    const val PREFIX = "smsf1"
    const val KIND_USER = "user"
    const val KIND_ADMIN = "admin"

    /** An admin token that never expires. Only the admin kind may use it. */
    const val NO_EXPIRY = 0L

    const val REASON_FORMAT = "صيغة التوكين غير صالحة"
    const val REASON_SIGNATURE = "التوكين مش موقّع بالمفتاح الصح"
    const val REASON_UNREADABLE = "التوكين مش مقروء"
    const val REASON_WRONG_KIND = "التوكين ده مش للاستخدام ده"
    const val REASON_WRONG_DEVICE = "التوكين متعمل لجهاز تاني"
    const val REASON_USER_NEEDS_EXPIRY = "توكين المستخدم لازم تكون له صلاحية"
    const val REASON_EXPIRED = "انتهت صلاحية التوكين"
    const val REASON_BAD_ISSUE_DATE = "تاريخ إصدار التوكين غلط"

    data class Claims(
        val kind: String,
        val deviceId: String,
        val issuedAtMs: Long,
        val expiresAtMs: Long,
        val name: String = ""
    )

    sealed class Verification {
        data class Valid(val claims: Claims) : Verification()

        data class Rejected(val reason: String) : Verification()
    }

    /** Issuing side. Only the signing tool and the tests call this. */
    fun encode(claims: Claims, privateKey: PrivateKey): String {
        val payload = JSONObject()
            .put("v", SUPPORTED_VERSION)
            .put("kind", claims.kind)
            .put("deviceId", claims.deviceId)
            .put("issuedAtMs", claims.issuedAtMs)
            .put("expiresAtMs", claims.expiresAtMs)
            .put("name", claims.name)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val signature = Signature.getInstance(ALGORITHM).run {
            initSign(privateKey)
            update(payload)
            sign()
        }
        return "$PREFIX.${b64(payload)}.${b64(signature)}"
    }

    /**
     * @param expectedKind the kind this call site accepts. A user token handed to the admin door is a
     * rejection even though its signature is genuine.
     * @param expectedDeviceId when given, the token must have been issued for this device.
     */
    fun verify(
        raw: String,
        publicKey: PublicKey,
        expectedKind: String,
        nowMs: Long,
        expectedDeviceId: String? = null
    ): Verification {
        val parts = raw.trim().split('.')
        if (parts.size != 3 || parts[0] != PREFIX) return Verification.Rejected(REASON_FORMAT)
        val payload = unb64(parts[1]) ?: return Verification.Rejected(REASON_FORMAT)
        val signature = unb64(parts[2]) ?: return Verification.Rejected(REASON_FORMAT)
        if (!signedBy(payload, signature, publicKey)) return Verification.Rejected(REASON_SIGNATURE)
        val claims = claimsOf(payload) ?: return Verification.Rejected(REASON_UNREADABLE)
        return refusedBecause(claims, expectedKind, nowMs, expectedDeviceId) ?: Verification.Valid(claims)
    }

    private fun signedBy(payload: ByteArray, signature: ByteArray, publicKey: PublicKey): Boolean =
        runCatching {
            Signature.getInstance(ALGORITHM).run {
                initVerify(publicKey)
                update(payload)
                verify(signature)
            }
        }.getOrDefault(false)

    private fun claimsOf(payload: ByteArray): Claims? = runCatching {
        val json = JSONObject(String(payload, Charsets.UTF_8))
        if (json.optInt("v", 0) != SUPPORTED_VERSION) return null
        Claims(
            kind = json.getString("kind"),
            deviceId = json.getString("deviceId"),
            issuedAtMs = json.getLong("issuedAtMs"),
            expiresAtMs = json.getLong("expiresAtMs"),
            name = json.optString("name")
        )
    }.getOrNull()

    /** The rules, in one place: the first one that fails is the reason the token is refused. */
    private fun refusedBecause(
        claims: Claims,
        expectedKind: String,
        nowMs: Long,
        expectedDeviceId: String?
    ): Verification.Rejected? = when {
        claims.kind != expectedKind -> Verification.Rejected(REASON_WRONG_KIND)
        claims.kind == KIND_USER && claims.deviceId.isBlank() ->
            Verification.Rejected(REASON_WRONG_DEVICE)
        expectedDeviceId != null && claims.deviceId != expectedDeviceId ->
            Verification.Rejected(REASON_WRONG_DEVICE)

        claims.issuedAtMs <= 0L -> Verification.Rejected(REASON_BAD_ISSUE_DATE)
        claims.issuedAtMs > nowMs + CLOCK_ALLOWANCE_MS -> Verification.Rejected(REASON_BAD_ISSUE_DATE)

        claims.expiresAtMs < 0L -> Verification.Rejected(REASON_USER_NEEDS_EXPIRY)
        claims.expiresAtMs == NO_EXPIRY && claims.kind != KIND_ADMIN ->
            Verification.Rejected(REASON_USER_NEEDS_EXPIRY)
        claims.expiresAtMs != NO_EXPIRY && claims.expiresAtMs <= claims.issuedAtMs ->
            Verification.Rejected(REASON_USER_NEEDS_EXPIRY)
        claims.expiresAtMs != NO_EXPIRY && nowMs >= claims.expiresAtMs ->
            Verification.Rejected(REASON_EXPIRED)

        else -> null
    }

    private fun b64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun unb64(text: String): ByteArray? = runCatching {
        Base64.decode(text, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private const val ALGORITHM = "SHA256withECDSA"
    private const val SUPPORTED_VERSION = 1
    private const val CLOCK_ALLOWANCE_MS = 5L * 60L * 1000L
}
