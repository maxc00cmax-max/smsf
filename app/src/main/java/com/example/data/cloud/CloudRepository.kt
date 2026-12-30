// Every public call in this file returns Result instead of throwing: it runs from background
// coroutines on a device that may be offline, so any failure (IO, TLS, JSON, unexpected runtime
// error) has to become a user-facing message rather than a crash. Catching Exception at each
// network boundary is therefore the intended policy here, not an oversight.
@file:Suppress("TooGenericExceptionCaught")

package com.example.data.cloud

import android.content.Context
import com.example.data.SecurityRepository
import com.example.data.channel.TelegramCredentials
import com.example.security.KeystoreVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What the admin session endpoint hands back: an id to send, and when it stops working. */
data class AdminSessionGrant(
    val session: String,
    val expiresAtMs: Long
)

/** A licence the server signed. The token is shown once, at issuance. */
data class IssuedLicense(
    val token: String,
    val tokenHash: String,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val deviceBound: Boolean
)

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
            .callTimeout(25, TimeUnit.SECONDS)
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

    /**
     * Claims the licence on the server for its one login. The response carries the session that
     * login opened; a logout ends it, and the token itself stays spent.
     */
    suspend fun verifyAndClaimLicenseOnServer(
        tokenString: String,
        deviceId: String
    ): Result<LicenseClaim> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.success(LicenseClaim(getCachedSupportConfig(), session = ""))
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
                Result.success(LicenseClaim(support, json.optString("session")))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر التحقق من السيرفر", e))
        }
    }

    /**
     * The session the one login opened, kept in the vault beside the licence. It is what a logout
     * ends; the admin panel never sees it.
     */
    fun saveLicenseSession(session: String) {
        if (session.isBlank()) vault.remove(KEY_LICENSE_SESSION) else vault.putString(KEY_LICENSE_SESSION, session)
    }

    fun licenseSession(): String = vault.getString(KEY_LICENSE_SESSION).orEmpty()

    fun clearLicenseSession() {
        vault.remove(KEY_LICENSE_SESSION)
    }

    /**
     * Ends the session the login opened. The token stays spent on the server, which is the rule:
     * after a logout the customer needs a new token from the panel.
     */
    suspend fun logoutLicenseSession(
        tokenString: String,
        deviceId: String,
        session: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty() || session.isBlank()) return@withContext Result.success(false)
        try {
            val bodyJson = JSONObject()
                .put("token", tokenString.trim())
                .put("deviceId", deviceId)
                .put("session", session)
                .toString()
            val req = Request.Builder()
                .url("$url/v1/license/logout")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                Result.success(resp.isSuccessful && json.optBoolean("ok", false))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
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

    /**
     * Asks the server to sign a licence. The response carries the finished token, which is shown
     * once. requestId makes the call safe to retry: the same id returns the same token instead of
     * a second licence.
     */
    suspend fun issueLicenseAsAdmin(
        adminSession: String,
        label: String,
        targetDeviceId: String,
        deviceBound: Boolean,
        durationDays: Int,
        requestId: String
    ): Result<IssuedLicense> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("أضف رابط السيرفر أولاً"))
        }
        val payload = JSONObject()
            .put("label", label.trim().take(80).ifBlank { "عميل" })
            .put("targetDeviceId", if (deviceBound) targetDeviceId else "ANY-DEVICE")
            .put("deviceBound", deviceBound)
            .put("durationDays", durationDays)
            .put("requestId", requestId)
            .toString()
        postAdmin(url, "/v1/admin/license/issue", payload, adminSession).mapCatching { json ->
            val token = json.optString("token")
            if (token.isBlank()) error("السيرفر لم يُرجع توكيناً")
            IssuedLicense(
                token = token,
                tokenHash = json.optString("tokenHash"),
                issuedAtMs = json.optLong("issuedAtMs", 0L),
                expiresAtMs = json.optLong("expiresAtMs", 0L),
                deviceBound = json.optBoolean("deviceBound", deviceBound)
            )
        }
    }

    suspend fun setLicenseStatusAsAdmin(
        adminSession: String,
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
        postAdmin(url, "/v1/admin/license/revoke", payload, adminSession)
            .map { }
    }

    /** One page at a time, so a shop with more than a page of licences can still see the rest. */
    private val licensePageSize = 50

    suspend fun fetchServerLicensesAsAdmin(
        adminSession: String,
        offset: Int = 0,
        limit: Int = licensePageSize
    ): Result<CloudLicensePage> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.success(CloudLicensePage())
        }
        val body = JSONObject()
            .put("limit", limit)
            .put("offset", offset)
            .toString()
        postAdmin(url, "/v1/admin/licenses/list", body, adminSession)
            .map { json ->
                val arr = json.optJSONArray("items") ?: JSONArray()
                val items = buildList {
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
                                createdAtMs = o.optLong("createdAtMs", 0L),
                                firstUsedAtMs = o.optLong("firstUsedAtMs", 0L),
                                loggedOutAtMs = o.optLong("loggedOutAtMs", 0L)
                            )
                        )
                    }
                }
                CloudLicensePage(
                    items = items,
                    hasMore = json.optBoolean("hasMore", false),
                    offset = json.optInt("offset", offset)
                )
            }
    }

    suspend fun saveSupportConfigAsAdmin(
        adminSession: String,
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
        postAdmin(url, "/v1/admin/support", payload, adminSession)
            .map {
                cacheSupportConfig(model)
                model
            }
    }

    /**
     * Same request as [postAdmin] but hands back the parsed body even when the server says
     * ok:false, because some routes answer with a structured non-ok payload (for example a chat
     * selection list) that the caller has to act on.
     */
    private fun postAdminRaw(
        baseUrl: String,
        path: String,
        rawBody: String,
        adminSession: String
    ): Result<JSONObject> {
        return try {
            val req = Request.Builder()
                .url("$baseUrl$path")
                .addHeader("X-Hisn-Session", adminSession)
                .post(rawBody.toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
                if (resp.code == 401 || resp.code == 403 || resp.code == 409) {
                    val msg = json.optString("error").ifBlank { "رفض السيرفر الطلب (${resp.code})" }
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

    private fun postAdmin(
        baseUrl: String,
        path: String,
        rawBody: String,
        adminSession: String
    ): Result<JSONObject> {
        return try {
            val req = Request.Builder()
                .url("$baseUrl$path")
                .addHeader("X-Hisn-Session", adminSession)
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

    /**
     * Exchanges the Master Admin Token for a 30-minute session. The token is used once, here,
     * and is never stored: the phone keeps the session id only.
     */
    suspend fun openAdminSession(adminToken: String): Result<AdminSessionGrant> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("أضف رابط السيرفر أولاً — فتح لوحة الأدمن يحتاج اتصالاً")
            )
        }
        try {
            val body = JSONObject().put("adminToken", adminToken).toString()
            val req = Request.Builder()
                .url("$url/v1/admin/session")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    val msg = json.optString("error").ifBlank { "تعذر فتح جلسة الأدمن" }
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val session = json.optString("session")
                val expiresAtMs = json.optLong("expiresAtMs", 0L)
                if (session.isBlank() || expiresAtMs <= 0L) {
                    return@withContext Result.failure(IllegalStateException("رد السيرفر غير مكتمل"))
                }
                Result.success(AdminSessionGrant(session = session, expiresAtMs = expiresAtMs))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر الاتصال بالسيرفر", e))
        }
    }

    /**
     * Pulls the Telegram bot token and destination chat for this licence.
     * A licence with no bot attached is a normal answer, not an error: returns null.
     */
    suspend fun fetchTelegramCredentials(
        tokenString: String,
        deviceId: String
    ): Result<TelegramCredentials?> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) return@withContext Result.success(null)
        try {
            val bodyJson = JSONObject()
                .put("token", tokenString.trim())
                .put("deviceId", deviceId)
                .toString()
            val req = Request.Builder()
                .url("$url/v1/channel/credentials")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                if (resp.code == 404) {
                    return@withContext Result.success(null)
                }
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    val reason = json.optString("reason")
                    val message = json.optString("error").ifBlank { "تعذر جلب بيانات قناة تليجرام" }
                    return@withContext Result.failure(TelegramChannelException(reason, message))
                }
                val tg = json.optJSONObject("telegram")
                    ?: return@withContext Result.success(null)
                val credentials = TelegramCredentials(
                    botToken = tg.optString("botToken"),
                    chatId = tg.optString("chatId"),
                    chatType = tg.optString("chatType"),
                    chatTitle = tg.optString("chatTitle"),
                    botUsername = tg.optString("botUsername"),
                    fetchedAtMs = json.optLong("fetchedAtMs", System.currentTimeMillis())
                )
                Result.success(credentials.takeIf { it.isComplete })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر الاتصال بالسيرفر لجلب بيانات تليجرام", e))
        }
    }

    /**
     * The shop-initiated connect step: after pressing Start in the bot, the app asks the server
     * to record the chat. Works for a private chat, a group or a channel with the same call.
     */
    suspend fun connectTelegramChannel(
        tokenString: String,
        deviceId: String,
        chatId: String = ""
    ): Result<TelegramConnectOutcome> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("أضف رابط السيرفر أولاً"))
        }
        try {
            val bodyJson = JSONObject()
                .put("token", tokenString.trim())
                .put("deviceId", deviceId)
                .apply { if (chatId.isNotBlank()) put("chatId", chatId.trim()) }
                .toString()
            val req = Request.Builder()
                .url("$url/v1/channel/connect")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                val reason = json.optString("reason")
                val message = json.optString("error").ifBlank { "تعذر ربط قناة تليجرام" }
                if (resp.code == 401 || resp.code == 403) {
                    return@withContext Result.failure(TelegramChannelException(reason, message))
                }
                if (resp.code >= 500) {
                    return@withContext Result.failure(IllegalStateException(message))
                }

                val candidatesJson = json.optJSONArray("candidates")
                val candidates = ArrayList<TelegramChatCandidate>()
                if (candidatesJson != null) {
                    for (i in 0 until candidatesJson.length()) {
                        val item = candidatesJson.optJSONObject(i) ?: continue
                        candidates.add(
                            TelegramChatCandidate(
                                chatId = item.optString("chatId"),
                                type = item.optString("type"),
                                title = item.optString("title"),
                                lastText = item.optString("lastText")
                            )
                        )
                    }
                }
                val chatJson = json.optJSONObject("chat")
                val selected = chatJson?.let {
                    TelegramChatCandidate(
                        chatId = it.optString("chatId"),
                        type = it.optString("type"),
                        title = it.optString("title"),
                        lastText = it.optString("lastText")
                    )
                }
                val result = TelegramCaptureResult(
                    ok = json.optBoolean("ok", false),
                    needsSelection = json.optBoolean("needsSelection", false),
                    verified = json.optBoolean("verified", false),
                    error = json.optString("error"),
                    candidates = candidates,
                    selected = selected
                )
                val tg = json.optJSONObject("telegram")
                val credentials = tg?.let {
                    TelegramCredentials(
                        botToken = it.optString("botToken"),
                        chatId = it.optString("chatId"),
                        chatType = it.optString("chatType"),
                        chatTitle = it.optString("chatTitle"),
                        botUsername = it.optString("botUsername"),
                        fetchedAtMs = json.optLong("fetchedAtMs", System.currentTimeMillis())
                    )
                }?.takeIf { it.isComplete }
                Result.success(TelegramConnectOutcome(result = result, credentials = credentials))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذر الاتصال بالسيرفر", e))
        }
    }

    // ------------------------------------------------------------------ admin: telegram

    suspend fun setTelegramBotAsAdmin(
        adminSession: String,
        tokenHash: String,
        botToken: String,
        chatId: String = ""
    ): Result<TelegramBotLink> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("رابط السيرفر غير مضبوط"))
        }
        val payload = JSONObject()
            .put("tokenHash", tokenHash)
            .put("botToken", botToken.trim())
            .apply { if (chatId.isNotBlank()) put("chatId", chatId.trim()) }
            .toString()
        postAdmin(url, "/v1/admin/telegram/set", payload, adminSession).map { json ->
            TelegramBotLink(
                botUsername = json.optString("botUsername"),
                botId = json.optString("botId"),
                chatId = json.optString("chatId"),
                startLink = json.optString("startLink")
            )
        }
    }

    suspend fun captureTelegramChatAsAdmin(
        adminSession: String,
        tokenHash: String,
        chatId: String = ""
    ): Result<TelegramCaptureResult> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("رابط السيرفر غير مضبوط"))
        }
        val payload = JSONObject()
            .put("tokenHash", tokenHash)
            .apply { if (chatId.isNotBlank()) put("chatId", chatId.trim()) }
            .toString()
        postAdminRaw(url, "/v1/admin/telegram/capture", payload, adminSession).map { json ->
            val candidatesJson = json.optJSONArray("candidates")
            val candidates = ArrayList<TelegramChatCandidate>()
            if (candidatesJson != null) {
                for (i in 0 until candidatesJson.length()) {
                    val item = candidatesJson.optJSONObject(i) ?: continue
                    candidates.add(
                        TelegramChatCandidate(
                            chatId = item.optString("chatId"),
                            type = item.optString("type"),
                            title = item.optString("title"),
                            lastText = item.optString("lastText")
                        )
                    )
                }
            }
            val chatJson = json.optJSONObject("chat")
            TelegramCaptureResult(
                ok = json.optBoolean("ok", false),
                needsSelection = json.optBoolean("needsSelection", false),
                verified = json.optBoolean("verified", false),
                error = json.optString("error"),
                candidates = candidates,
                selected = chatJson?.let {
                    TelegramChatCandidate(
                        chatId = it.optString("chatId"),
                        type = it.optString("type"),
                        title = it.optString("title"),
                        lastText = it.optString("lastText")
                    )
                }
            )
        }
    }

    suspend fun verifyTelegramAsAdmin(
        adminSession: String,
        tokenHash: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("رابط السيرفر غير مضبوط"))
        }
        val payload = JSONObject().put("tokenHash", tokenHash).toString()
        postAdminRaw(url, "/v1/admin/telegram/verify", payload, adminSession).mapCatching { json ->
            if (!json.optBoolean("ok", false)) {
                throw IllegalStateException(telegramReasonArabic(json.optString("reason")))
            }
            Unit
        }
    }

    suspend fun clearTelegramAsAdmin(
        adminSession: String,
        tokenHash: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = baseUrl()
        if (url.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("رابط السيرفر غير مضبوط"))
        }
        val payload = JSONObject().put("tokenHash", tokenHash).toString()
        postAdmin(url, "/v1/admin/telegram/clear", payload, adminSession).map { Unit }
    }

    private fun telegramReasonArabic(reason: String): String = when (reason) {
        "bot_blocked" -> "البوت محظور من المحادثة"
        "bot_not_in_chat" -> "البوت ليس عضواً في المحادثة"
        "chat_not_found" -> "محادثة الوجهة غير موجودة"
        "token_rejected" -> "توكين البوت مرفوض"
        "chat_missing" -> "لم تحدد محادثة الوجهة"
        else -> "فشل إرسال رسالة الاختبار ($reason)"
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
        private const val KEY_LICENSE_SESSION = "lic_session"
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
