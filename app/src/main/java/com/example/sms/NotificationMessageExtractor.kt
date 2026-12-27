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

    fun extractBody(extras: Bundle?, tickerText: CharSequence? = null): String {
        val ticker = tickerText?.toString()?.trim().orEmpty()
        if (extras == null) return ticker.take(MAX_EXTRACTED_CHARS)
        val messagingLines = extractMessagingStyleLines(extras)
        val bigText = safeCharSequence(extras, Notification.EXTRA_BIG_TEXT)
        val plainText = safeCharSequence(extras, Notification.EXTRA_TEXT)
        val textLines = extractTextLines(extras)
        val subText = safeCharSequence(extras, Notification.EXTRA_SUB_TEXT)
        val summaryText = safeCharSequence(extras, Notification.EXTRA_SUMMARY_TEXT)
        val infoText = safeCharSequence(extras, Notification.EXTRA_INFO_TEXT)
        val bigTitle = safeCharSequence(extras, Notification.EXTRA_TITLE_BIG)
        val selected = bigText
            .ifBlank { formatMessageLines(messagingLines) }
            .ifBlank { plainText }
            .ifBlank { textLines }
            .ifBlank { ticker }
            .ifBlank { subText }
            .ifBlank { summaryText }
            .ifBlank { infoText }
            .ifBlank { bigTitle }
        return selected.take(MAX_EXTRACTED_CHARS)
    }

    /** Includes WearableExtender multi-page text when primary notification extras only show a stub. */
    fun extractBodyDeep(notification: Notification): String {
        val primary = extractBody(notification.extras, notification.tickerText)
            .ifBlank { extractBody(notification.publicVersion?.extras, notification.publicVersion?.tickerText) }
        if (primary.isNotBlank()) return primary
        val pages = runCatching { Notification.WearableExtender(notification).pages }.getOrDefault(emptyList())
        if (pages.isEmpty()) return ""
        return pages.mapNotNull { page ->
            extractBody(page.extras, page.tickerText).takeIf { it.isNotBlank() }
        }.distinct().joinToString("\n").take(MAX_EXTRACTED_CHARS)
    }

    fun extractBestTitle(extras: Bundle?, publicExtras: Bundle? = null): String {
        val title = safeCharSequence(extras, Notification.EXTRA_TITLE)
            .ifBlank { safeCharSequence(extras, Notification.EXTRA_TITLE_BIG) }
            .ifBlank { extractFirstPersonName(extras) }
        if (title.isNotEmpty()) return title
        return safeCharSequence(publicExtras, Notification.EXTRA_TITLE)
            .ifBlank { safeCharSequence(publicExtras, Notification.EXTRA_TITLE_BIG) }
            .ifBlank { extractFirstPersonName(publicExtras) }
    }

    private fun extractFirstPersonName(extras: Bundle?): String {
        if (extras == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return ""
        return runCatching {
            val people = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, android.app.Person::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST)
            }
            people?.firstNotNullOfOrNull { it.name?.toString()?.trim()?.takeIf { n -> n.isNotEmpty() } }.orEmpty()
        }.getOrDefault("")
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
        val live = parseMessageBundles(extras, Notification.EXTRA_MESSAGES)
        if (live.isNotEmpty()) return live
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val historic = parseMessageBundles(extras, Notification.EXTRA_HISTORIC_MESSAGES)
            if (historic.isNotEmpty()) return historic
        }
        return emptyList()
    }

    private fun parseMessageBundles(extras: Bundle, key: String): List<MessageLine> {
        val rawArray = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArray(key, Bundle::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelableArray(key)
            }
        }.getOrNull() ?: return emptyList()

        return buildList {
            for (entry in rawArray) {
                val bundle = entry as? Bundle ?: continue
                val text = safeCharSequence(bundle, "text")
                if (text.isEmpty()) continue
                val sender = safeCharSequence(bundle, "sender").ifBlank { extractPersonName(bundle) }
                add(MessageLine(sender = sender, text = text))
            }
        }
    }

    private fun extractPersonName(bundle: Bundle): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return ""
        return runCatching {
            val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                bundle.getParcelable("sender_person", android.app.Person::class.java)
            } else {
                @Suppress("DEPRECATION")
                bundle.getParcelable("sender_person") as? android.app.Person
            }
            person?.name?.toString()?.trim().orEmpty()
        }.getOrDefault("")
    }

    private fun extractTextLines(extras: Bundle): String = runCatching {
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
            ?.joinToString("\n")
            .orEmpty()
    }.getOrDefault("")

    private fun safeCharSequence(bundle: Bundle?, key: String): String =
        if (bundle == null) "" else runCatching {
            bundle.getCharSequence(key)?.toString().orEmpty().trim()
        }.getOrDefault("")
}
