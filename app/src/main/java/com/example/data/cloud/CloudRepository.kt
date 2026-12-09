// Every public call in this file returns Result instead of throwing: it runs from background
// coroutines on a device that may be offline, so any failure (IO, TLS, JSON, unexpected runtime
// error) has to become a user-facing message rather than a crash. Catching Exception at each
// network boundary is therefore the intended policy here, not an oversight.
@file:Suppress("TooGenericExceptionCaught")

package com.example.data.cloud

import android.content.Context
import com.example.data.SecurityRepository
import com.example.security.KeystoreVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class CloudRepository(
    context: Context,
    private val securityRepo: SecurityRepository,
    private val vault: KeystoreVault = KeystoreVault(context)
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private fun baseUrl(): String {
        val url = securityRepo.getCloudBackendUrl().trim().trimEnd('/')
        return if (SecurityRepository.isSafePublicHttpsBaseUrl(url)) url else ""
    }

    fun isServerConfigured(): Boolean = baseUrl().isNotEmpty()

    fun getCachedSupportConfig(): SupportConfigModel {
        val url = vault.getString(KEY_CACHE_TG_URL).orEmpty()
        val title = vault.getString(KEY_CACHE_TG_TITLE).orEmpty().ifBlank { "دعم تليجرام" }
        val msg = vault.getString(KEY_CACHE_TG_MSG).orEmpty()
        val enabled = vault.getBoolean(KEY_CACHE_TG_ENABLED, false)
        return SupportConfigModel(
            telegramUrl = url,
            buttonTitle = title,
            helperMessage = msg,
            enabled = enabled
        )
    }

    private fun cacheSupportConfig(model: SupportConfigModel) {
        vault.putString(KEY_CACHE_TG_URL, model.telegramUrl)
        vault.putString(KEY_CACHE_TG_TITLE, model.buttonTitle)
        vault.putString(KEY_CACHE_TG_MSG, model.helperMessage)
        vault.putBoolean(KEY_CACHE_TG_ENABLED, model.enabled)
    }

    suspend fun fetchSupportConfig(): Result<SupportConfigModel> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.success(getCachedSupportConfig())
        }
        try {
            val req = Request.Builder()
                .url("$url/v1/support")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("فشل اتصال السيرفر (${resp.code})"))
                }
                val json = JSONObject(raw)
                val support = parseSupportJson(json.optJSONObject("support"))
                cacheSupportConfig(support)
                Result.success(support)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun verifyAndClaimLicenseOnServer(
        tokenString: String,
        deviceId: String
    ): Result<SupportConfigModel> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.success(getCachedSupportConfig())
        }
        try {
            val bodyJson = JSONObject()
                .put("token", tokenString.trim())
                .put("deviceId", deviceId)
                .toString()
            val req = Request.Builder()
                .url("$url/v1/license/activate")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                val support = parseSupportJson(json.optJSONObject("support")).also {
                    if (json.has("support")) cacheSupportConfig(it)
                }
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    val errMsg = json.optString("error").ifBlank { "رفض السيرفر هذا التوكين" }
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                Result.success(support)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر التحقق من السيرفر", e))
        }
    }

    suspend fun checkServerLicenseStatus(
        tokenString: String,
        deviceId: String
    ): Result<Pair<String, SupportConfigModel>> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.success("active" to getCachedSupportConfig())
        }
        try {
            val bodyJson = JSONObject()
                .put("token", tokenString.trim())
                .put("deviceId", deviceId)
                .toString()
            val req = Request.Builder()
                .url("$url/v1/license/status")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Server ${resp.code}"))
                }
                val json = JSONObject(raw)
                val status = json.optString("status", "active")
                val support = parseSupportJson(json.optJSONObject("support")).also {
                    if (json.has("support")) cacheSupportConfig(it)
                }
                Result.success(status to support)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun publishIssuedLicenseAsAdmin(
        adminPrivateKeyPkcs8: ByteArray,
        tokenString: String,
        label: String,
        targetDeviceId: String,
        deviceBound: Boolean,
        durationLabel: String,
        expiresAtMs: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("أضف رابط سيرفر Firebase في تبويب السيرفر"))
        }
        val tokenHash = tokenSha256(tokenString)
        val preview = if (tokenString.length > 14) {
            "${tokenString.take(8)}...${tokenString.takeLast(4)}"
        } else {
            tokenString
        }
        val payload = JSONObject()
            .put("tokenHash", tokenHash)
            .put("tokenPreview", preview)
            .put("label", label.trim().take(80).ifBlank { "عميل" })
            .put("targetDeviceId", if (deviceBound) targetDeviceId else "ANY-DEVICE")
            .put("deviceBound", deviceBound)
            .put("durationLabel", durationLabel.trim().take(40))
            .put("expiresAtMs", expiresAtMs)
            .toString()
        postSignedAdmin(url, "/v1/admin/license/issue", payload, adminPrivateKeyPkcs8)
            .map { }
    }

    suspend fun setLicenseStatusAsAdmin(
        adminPrivateKeyPkcs8: ByteArray,
        tokenHash: String,
        status: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("رابط السيرفر غير مضبوط"))
        }
        val payload = JSONObject()
            .put("tokenHash", tokenHash)
            .put("status", status)
            .toString()
        postSignedAdmin(url, "/v1/admin/license/revoke", payload, adminPrivateKeyPkcs8)
            .map { }
    }

    suspend fun fetchServerLicensesAsAdmin(
        adminPrivateKeyPkcs8: ByteArray
    ): Result<List<CloudLicenseModel>> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.success(emptyList())
        }
        postSignedAdmin(url, "/v1/admin/licenses/list", "{}", adminPrivateKeyPkcs8)
            .map { json ->
                val arr = json.optJSONArray("items") ?: return@map emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            CloudLicenseModel(
                                tokenHash = o.optString("tokenHash"),
                                tokenPreview = o.optString("tokenPreview"),
                                label = o.optString("label"),
                                targetDeviceId = o.optString("targetDeviceId"),
                                deviceBound = o.optBoolean("deviceBound", true),
                                durationLabel = o.optString("durationLabel"),
                                status = o.optString("status", CloudLicenseModel.STATUS_ACTIVE),
                                expiresAtMs = o.optLong("expiresAtMs", 0L),
                                boundDeviceId = o.optString("boundDeviceId"),
                                createdAtMs = o.optLong("createdAtMs", 0L)
                            )
                        )
                    }
                }
            }
    }

    suspend fun saveSupportConfigAsAdmin(
        adminPrivateKeyPkcs8: ByteArray,
        rawTelegramInput: String,
        buttonTitleInput: String,
        helperMessageInput: String,
        enabled: Boolean
    ): Result<SupportConfigModel> = withContext(Dispatchers.IO) {
        val normalizedUrl = SupportConfigModel.normalizeTelegramUrl(rawTelegramInput)
        if (enabled && normalizedUrl.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل رابط تليجرام"))
        }
        if (!SupportConfigModel.isValidTelegramUrl(normalizedUrl)) {
            return@withContext Result.failure(IllegalArgumentException("رابط تليجرام غير صالح"))
        }
        val model = SupportConfigModel(
            telegramUrl = normalizedUrl,
            buttonTitle = buttonTitleInput.trim().take(60).ifBlank { "دعم تليجرام" },
            helperMessage = helperMessageInput.trim().take(120),
            enabled = enabled
        )
        val url = baseUrl()
        if (url.isEmpty()) {
            cacheSupportConfig(model)
            return@withContext Result.failure(IllegalStateException("أضف رابط السيرفر للنشر لكل الهواتف"))
        }
        val payload = JSONObject()
            .put("telegramUrl", model.telegramUrl)
            .put("buttonTitle", model.buttonTitle)
            .put("helperMessage", model.helperMessage)
            .put("enabled", model.enabled)
            .toString()
        postSignedAdmin(url, "/v1/admin/support", payload, adminPrivateKeyPkcs8)
            .map {
                cacheSupportConfig(model)
                model
            }
    }

    private fun postSignedAdmin(
        baseUrl: String,
        path: String,
        rawBody: String,
        adminPrivateKeyPkcs8: ByteArray
    ): Result<JSONObject> {
        return try {
            val timestamp = System.currentTimeMillis().toString()
            val nonceBytes = ByteArray(18).also { SecureRandom().nextBytes(it) }
            val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
            val bodyHash = tokenSha256(rawBody)
            val canonical = "POST|$path|$timestamp|$nonce|$bodyHash"
            val signature = securityRepo.signAdminRequestPayload(
                adminPrivateKeyPkcs8,
                canonical.toByteArray(Charsets.UTF_8)
            )
            val req = Request.Builder()
                .url("$baseUrl$path")
                .addHeader("X-Hisn-Timestamp", timestamp)
                .addHeader("X-Hisn-Nonce", nonce)
                .addHeader("X-Hisn-Signature", signature)
                .post(rawBody.toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    val msg = json.optString("error").ifBlank { "خطأ من السيرفر (${resp.code})" }
                    return Result.failure(IllegalStateException(msg))
                }
                Result.success(json)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر الاتصال بالسيرفر", e))
        }
    }

    private fun parseSupportJson(obj: JSONObject?): SupportConfigModel {
        if (obj == null) return getCachedSupportConfig()
        return SupportConfigModel(
            telegramUrl = obj.optString("telegramUrl"),
            buttonTitle = obj.optString("buttonTitle", "دعم تليجرام"),
            helperMessage = obj.optString("helperMessage"),
            enabled = obj.optBoolean("enabled", false)
        )
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val KEY_CACHE_TG_URL = "cache_tg_url"
        private const val KEY_CACHE_TG_TITLE = "cache_tg_title"
        private const val KEY_CACHE_TG_MSG = "cache_tg_msg"
        private const val KEY_CACHE_TG_ENABLED = "cache_tg_enabled"

        fun tokenSha256(rawToken: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(rawToken.trim().toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
