package com.example.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The text a shop's customer actually receives.
 *
 * Every forwarded message carries a short reference: the queue row it came from and when the
 * original arrived. If the carrier or the network delivers the same message twice, the receiver
 * can see that the reference repeats instead of assuming the shop charged twice.
 */
object ForwardedText {

    /**
     * The line that closes every forwarded message.
     *
     * Three transfers that arrive in the same minute used to read as one long block, and she could not
     * tell where one message ended. This is a separator, not decoration: exactly one per message,
     * including the last one of a burst.
     */
    const val SEPARATOR = "⬜⬜⬜⬜⬜⬜⬜⬜⬜⬜⬜⬜"

    const val TYPE_SMS = "SMS"
    const val TYPE_NOTIFICATION = "إشعار"

    /**
     * The first line: what kind of message this is, and where it came from.
     *
     * She keeps both an SMS and the notification for it, so the two have to be tellable apart at a
     * glance: an SMS names the box it entered on the phone, a notification names the app that posted
     * it. Nothing else about the message changes.
     */
    fun typeLine(isSms: Boolean, smsBox: String, appName: String): String = if (isSms) {
        "$TYPE_SMS | ${smsBox.trim().ifBlank { "غير معروف" }}"
    } else {
        "$TYPE_NOTIFICATION | ${appName.trim().ifBlank { "إشعار" }}"
    }

    /** Closes one forwarded message with the separator line. Idempotent. */
    fun withSeparator(text: String): String {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return trimmed
        if (trimmed.endsWith(SEPARATOR)) return trimmed
        return "$trimmed\n$SEPARATOR"
    }

    /** Short, stable, human-readable: "#1234 · 09/12 14:05". */
    fun reference(dispatchId: Long, createdAtMs: Long): String =
        "#$dispatchId · ${stamp(createdAtMs)}"

    /**
     * The order number, first line of every forwarded message.
     *
     * It is the queue row's own id, which is assigned when the message is captured and only ever
     * increases. Sending is ordered by that same id (oldest first, one destination behind the next),
     * so the number she reads cannot disagree with the order things arrived in - which a separate
     * counter could, after a retry or a restart. It never repeats, and it survives a restart because
     * it is the row.
     */
    fun orderLine(dispatchId: Long): String = "#$dispatchId"

    /**
     * The two markers she settled on: yellow for a message that went out on its first attempt, red for
     * one that was delayed, held or sent again. The number never changes with the colour - it is the
     * capture order - so the marker says what happened without ever disagreeing with the order.
     */
    const val MARK_NORMAL = "🟡"
    const val MARK_DELAYED = "🔴"

    fun marker(delayed: Boolean): String = if (delayed) MARK_DELAYED else MARK_NORMAL

    /**
     * The first line: marker, order number, then the type line exactly as it was.
     *
     * A row is "delayed" when it has been attempted before or has been held for any reason, which is
     * the history the row itself carries.
     */
    fun headerLine(dispatchId: Long, delayed: Boolean, typeLine: String): String =
        "${marker(delayed)} ${orderLine(dispatchId)} | $typeLine"

    /**
     * Appends the reference line and leaves the header to the channel.
     *
     * The channels build their own first line (marker, order number, type line), so this must not add
     * a second one: two headers on one message was the merge's first bug.
     */
    fun append(base: String, dispatchId: Long, createdAtMs: Long, delayed: Boolean = false): String {
        val trimmed = base.trimEnd()
        if (trimmed.isEmpty() || dispatchId <= 0L) return trimmed
        return "$trimmed\n(مرجع: ${reference(dispatchId, createdAtMs)})"
    }

    fun stamp(epochMs: Long): String =
        SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(epochMs))
}
