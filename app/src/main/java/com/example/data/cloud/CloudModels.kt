package com.example.data.cloud

import androidx.annotation.Keep
import com.example.data.channel.TelegramCredentials

@Keep
data class SupportConfigModel(
    val telegramUrl: String = "",
    val buttonTitle: String = "دعم تليجرام",
    val helperMessage: String = "",
    val enabled: Boolean = false
) {
    companion object {
        private val TELEGRAM_REGEX = Regex("^https://(t\\.me|telegram\\.me)/[A-Za-z0-9_/+\\-]{2,120}$")

        fun normalizeTelegramUrl(rawInput: String): String {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return ""
            val normalized = when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
                trimmed.startsWith("t.me/", ignoreCase = true) ||
                    trimmed.startsWith("telegram.me/", ignoreCase = true) -> "https://$trimmed"
                trimmed.startsWith("@") -> "https://t.me/" + trimmed.removePrefix("@").trim()
                !trimmed.contains("/") && !trimmed.contains(".") -> "https://t.me/$trimmed"
                else -> "https://$trimmed"
            }
            return normalized.replace("http://", "https://", ignoreCase = true)
        }

        fun isValidTelegramUrl(url: String): Boolean {
            if (url.isEmpty()) return true
            if (url.length > 200 || url.contains("..") || url.substringAfter("://").contains("//")) {
                return false
            }
            return TELEGRAM_REGEX.matches(url)
        }
    }
}

@Keep
/** One page of the admin licence list, plus whether another page exists. */
data class CloudLicensePage(
    val items: List<CloudLicenseModel> = emptyList(),
    val hasMore: Boolean = false,
    val offset: Int = 0
)

/**
 * What a successful login returns: the support config, and the session that login opened. The
 * session is what a logout ends, and it never travels to the admin panel.
 */
data class LicenseClaim(
    val support: SupportConfigModel,
    val session: String
)

data class CloudLicenseModel(
    val tokenHash: String = "",
    val tokenPreview: String = "",
    val label: String = "",
    val targetDeviceId: String = "",
    val deviceBound: Boolean = true,
    val durationLabel: String = "",
    val status: String = STATUS_ACTIVE,
    val expiresAtMs: Long = 0L,
    val boundDeviceId: String = "",
    val createdAtMs: Long = 0L,
    /** When the token was used for its one login. Zero means it has not been used yet. */
    val firstUsedAtMs: Long = 0L,
    /** When that session was logged out. Zero means it never was. */
    val loggedOutAtMs: Long = 0L
) {
    val revokedRemotely: Boolean
        get() = status == STATUS_REVOKED

    companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_REVOKED = "revoked"
        const val STATUS_EXPIRED = "expired"
    }
}

/** Result of attaching a bot to a licence on the server. */
@Keep
data class TelegramBotLink(
    val botUsername: String = "",
    val botId: String = "",
    val chatId: String = "",
    val startLink: String = ""
)

/** One chat the bot has already talked to, offered to the admin as a destination. */
@Keep
data class TelegramChatCandidate(
    val chatId: String = "",
    val type: String = "",
    val title: String = "",
    val lastText: String = ""
) {
    fun label(): String {
        val kind = when (type) {
            "private" -> "محادثة خاصة"
            "group", "supergroup" -> "مجموعة"
            "channel" -> "قناة"
            else -> type
        }
        val name = title.ifBlank { chatId }
        return "$name ($kind)"
    }
}

/** Outcome of a capture attempt: either a verified destination or a list to pick from. */
@Keep
data class TelegramCaptureResult(
    val ok: Boolean = false,
    val needsSelection: Boolean = false,
    val verified: Boolean = false,
    val error: String = "",
    val candidates: List<TelegramChatCandidate> = emptyList(),
    val selected: TelegramChatCandidate? = null
)

/** Carries the server's machine reason alongside a human message. */
class TelegramChannelException(val reason: String, message: String) : IllegalStateException(message)

/** Connect response: what the server decided plus the credentials the app should cache. */
@Keep
data class TelegramConnectOutcome(
    val result: TelegramCaptureResult = TelegramCaptureResult(),
    val credentials: TelegramCredentials? = null
)
