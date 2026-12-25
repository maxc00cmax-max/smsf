package com.example.sms

import android.app.Notification
import android.os.Build
import android.os.Bundle

/**
 * Extracts readable notification text safely across OEM payload quirks, including MessagingStyle
 * multi-message bundles used by WhatsApp, Telegram, and modern messaging apps.
 */
object NotificationMessageExtractor {

    const val MAX_EXTRACTED_CHARS = 1200

    data class MessageLine(val sender: String, val text: String)

    fun extractBody(extras: Bundle?): String {
        if (extras == null) return ""
        val messagingLines = extractMessagingStyleLines(extras)
        val bigText = safeCharSequence(extras, Notification.EXTRA_BIG_TEXT)
        val plainText = safeCharSequence(extras, Notification.EXTRA_TEXT)
        val subText = safeCharSequence(extras, Notification.EXTRA_SUB_TEXT)
        val textLines = extractTextLines(extras)
        val selected = bigText
            .ifBlank { formatMessageLines(messagingLines) }
            .ifBlank { plainText }
            .ifBlank { textLines }
            .ifBlank { subText }
        return selected.take(MAX_EXTRACTED_CHARS)
    }

    /** Pure formatter kept separate from Bundle parsing so unit tests can verify every shape. */
    fun formatMessageLines(lines: List<MessageLine>): String {
        val cleaned = lines.mapNotNull { line ->
            val text = line.text.trim()
            if (text.isEmpty()) {
                null
            } else {
                val sender = line.sender.trim()
                if (sender.isEmpty()) text else "$sender: $text"
            }
        }
        return cleaned.joinToString("\n").take(MAX_EXTRACTED_CHARS)
    }

    /**
     * Resolves the inbox/conversation/sender box name for a notification:
     * prefers conversationTitle, then notification title, then the latest MessagingStyle sender,
     * ignoring values that only echo the app label itself.
     */
    fun resolveBoxName(
        conversationTitle: String,
        title: String,
        messagingLines: List<MessageLine>,
        appLabel: String
    ): String {
        val cleanApp = appLabel.trim()
        val candidates = listOf(
            conversationTitle.trim(),
            title.trim(),
            messagingLines.asReversed().firstOrNull { it.sender.isNotBlank() }?.sender?.trim().orEmpty()
        )
        return candidates.firstOrNull { candidate ->
            candidate.isNotEmpty() && !candidate.equals(cleanApp, ignoreCase = true)
        }.orEmpty()
    }

    /** Formats originalSender so SMS notifications explicitly carry the inbox/box name. */
    fun formatSenderLabel(
        appLabel: String,
        boxName: String,
        isSmsAppNotification: Boolean
    ): String {
        val cleanBox = boxName.trim()
        return when {
            cleanBox.isNotEmpty() && isSmsAppNotification -> "صندوق: $cleanBox"
            cleanBox.isNotEmpty() -> cleanBox
            else -> "إشعار: $appLabel"
        }
    }

    internal fun extractMessagingStyleLines(extras: Bundle): List<MessageLine> {
        val rawArray = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            }
        }.getOrNull() ?: return emptyList()

        return buildList {
            for (entry in rawArray) {
                val bundle = entry as? Bundle ?: continue
                val text = safeCharSequence(bundle, "text")
                if (text.isEmpty()) continue
                val sender = safeCharSequence(bundle, "sender")
                add(MessageLine(sender = sender, text = text))
            }
        }
    }

    private fun extractTextLines(extras: Bundle): String = runCatching {
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
            ?.joinToString("\n")
            .orEmpty()
    }.getOrDefault("")

    private fun safeCharSequence(bundle: Bundle, key: String): String = runCatching {
        bundle.getCharSequence(key)?.toString().orEmpty().trim()
    }.getOrDefault("")
}
