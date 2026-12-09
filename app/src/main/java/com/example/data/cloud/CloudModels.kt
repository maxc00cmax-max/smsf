package com.example.data.cloud

import androidx.annotation.Keep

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
    val createdAtMs: Long = 0L
) {
    val revokedRemotely: Boolean
        get() = status == STATUS_REVOKED

    companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_REVOKED = "revoked"
        const val STATUS_EXPIRED = "expired"
    }
}
