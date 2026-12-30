package com.example.sms

import android.app.Notification
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView

/**
 * Extracts readable notification text safely across OEM payload quirks, including MessagingStyle,
 * InboxStyle, WearableExtender pages, custom RemoteViews layouts, and non-standard extras.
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

        val inboxOrPlain = mergeDistinctLines(plainText, textLines)
        val bigOrLines = mergeDistinctLines(bigText, textLines)

        val selected = bigOrLines
            .ifBlank { formatMessageLines(messagingLines) }
            .ifBlank { inboxOrPlain }
            .ifBlank { ticker }
            .ifBlank { subText }
            .ifBlank { summaryText }
            .ifBlank { infoText }
            .ifBlank { bigTitle }
        return selected.take(MAX_EXTRACTED_CHARS)
    }

    /** Includes WearableExtender multi-page text when primary notification extras only show a stub. */
    fun extractBodyDeep(notification: Notification): String =
        extractBodyDeep(notification, context = null, packageName = null, depth = 0)

    /**
     * Deep notification extraction: standard extras -> publicVersion -> WearableExtender pages ->
     * inflated custom RemoteViews (content/big/headsUp) -> custom non-standard Bundle extras.
     */
    fun extractBodyDeep(
        notification: Notification,
        context: Context?,
        packageName: String? = null,
        depth: Int = 0
    ): String {
        if (depth >= 4) return ""
        val primary = extractBody(notification.extras, notification.tickerText)
            .ifBlank { extractBody(notification.publicVersion?.extras, notification.publicVersion?.tickerText) }
        if (primary.isNotBlank()) return primary

        val pages = runCatching { Notification.WearableExtender(notification).pages }.getOrDefault(emptyList())
        if (pages.isNotEmpty()) {
            val pageText = pages.mapNotNull { page ->
                extractBodyDeep(page, context, packageName, depth + 1).takeIf { it.isNotBlank() }
            }.distinct().joinToString("\n").take(MAX_EXTRACTED_CHARS)
            if (pageText.isNotBlank()) return pageText
        }

        val remoteViewsText = extractRemoteViewsText(notification, context, packageName)
            .ifBlank {
                notification.publicVersion?.let { pub ->
                    extractRemoteViewsText(pub, context, packageName)
                }.orEmpty()
            }
        if (remoteViewsText.isNotBlank()) return remoteViewsText.take(MAX_EXTRACTED_CHARS)

        return extractExtraTextFallback(notification.extras)
            .ifBlank { extractExtraTextFallback(notification.publicVersion?.extras) }
            .take(MAX_EXTRACTED_CHARS)
    }

    fun extractBestTitle(extras: Bundle?, publicExtras: Bundle? = null): String {
        val title = safeCharSequence(extras, Notification.EXTRA_TITLE)
            .ifBlank { safeCharSequence(extras, Notification.EXTRA_TITLE_BIG) }
            .ifBlank { extractFirstPersonName(extras) }
            .ifBlank { safeCharSequence(extras, Notification.EXTRA_CONVERSATION_TITLE) }
            .ifBlank { safeCharSequence(extras, Notification.EXTRA_SUB_TEXT) }
        if (title.isNotEmpty()) return title
        return safeCharSequence(publicExtras, Notification.EXTRA_TITLE)
            .ifBlank { safeCharSequence(publicExtras, Notification.EXTRA_TITLE_BIG) }
            .ifBlank { extractFirstPersonName(publicExtras) }
            .ifBlank { safeCharSequence(publicExtras, Notification.EXTRA_CONVERSATION_TITLE) }
            .ifBlank { safeCharSequence(publicExtras, Notification.EXTRA_SUB_TEXT) }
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
                val rawText = safeCharSequence(bundle, "text")
                val text = if (rawText.isNotEmpty()) {
                    rawText
                } else {
                    val mimeType = safeCharSequence(bundle, "type")
                    val hasUri = runCatching {
                        @Suppress("DEPRECATION")
                        bundle.get("uri") != null
                    }.getOrDefault(false)
                    when {
                        mimeType.isNotEmpty() -> "[مرفق: $mimeType]"
                        hasUri -> "[مرفق وسائط]"
                        else -> ""
                    }
                }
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

    private fun mergeDistinctLines(primary: String, extraLines: String): String {
        if (primary.isBlank()) return extraLines
        if (extraLines.isBlank()) return primary
        val extrasList = extraLines.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val missing = extrasList.filterNot { line -> primary.contains(line, ignoreCase = true) }
        if (missing.isEmpty()) return primary
        return (listOf(primary) + missing).joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsText(
        notification: Notification,
        context: Context?,
        packageName: String?
    ): String {
        if (context == null) return ""
        val candidates = listOfNotNull(
            notification.bigContentView,
            notification.contentView,
            notification.headsUpContentView
        )
        if (candidates.isEmpty()) return ""
        val targetContext = if (!packageName.isNullOrBlank() && packageName != context.packageName) {
            runCatching {
                context.createPackageContext(packageName, 0)
            }.getOrNull() ?: context
        } else {
            context
        }
        val lines = LinkedHashSet<String>()
        for (rv in candidates) {
            extractTextsFromRemoteViews(rv, targetContext, context, lines)
            if (lines.sumOf { it.length } >= MAX_EXTRACTED_CHARS) break
        }
        return lines.joinToString("\n").take(MAX_EXTRACTED_CHARS)
    }

    private fun extractTextsFromRemoteViews(
        remoteViews: RemoteViews,
        pkgContext: Context,
        hostContext: Context,
        sink: MutableSet<String>
    ) {
        val root = runCatching {
            remoteViews.apply(pkgContext, FrameLayout(hostContext))
        }.getOrNull() ?: runCatching {
            remoteViews.apply(hostContext, FrameLayout(hostContext))
        }.getOrNull() ?: return
        collectViewTexts(root, sink)
    }

    private fun collectViewTexts(view: View, sink: MutableSet<String>, depth: Int = 0) {
        if (depth >= 24 || view.visibility == View.GONE) return
        if (view is TextView) {
            val text = view.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                sink.add(text)
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectViewTexts(view.getChildAt(i), sink, depth + 1)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractExtraTextFallback(extras: Bundle?): String {
        if (extras == null) return ""
        val collected = LinkedHashSet<String>()
        for (key in extras.keySet().orEmpty()) {
            if (key.startsWith("android.")) continue
            val value = runCatching { extras.get(key) }.getOrNull() ?: continue
            when (value) {
                is CharSequence -> {
                    val clean = value.toString().trim()
                    if (clean.length >= 2 && clean.any { it.isLetterOrDigit() }) collected.add(clean)
                }
                is Array<*> -> {
                    value.forEach { item ->
                        val clean = (item as? CharSequence)?.toString()?.trim().orEmpty()
                        if (clean.length >= 2 && clean.any { it.isLetterOrDigit() }) collected.add(clean)
                    }
                }
                is Collection<*> -> {
                    value.forEach { item ->
                        val clean = (item as? CharSequence)?.toString()?.trim().orEmpty()
                        if (clean.length >= 2 && clean.any { it.isLetterOrDigit() }) collected.add(clean)
                    }
                }
            }
            if (collected.sumOf { it.length } >= MAX_EXTRACTED_CHARS) break
        }
        return collected.joinToString("\n").take(MAX_EXTRACTED_CHARS)
    }

    private fun safeCharSequence(bundle: Bundle?, key: String): String =
        if (bundle == null) "" else runCatching {
            bundle.getCharSequence(key)?.toString().orEmpty().trim()
        }.getOrDefault("")
}
