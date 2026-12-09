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

    /** Short, stable, human-readable: "#1234 · 09/12 14:05". */
    fun reference(dispatchId: Long, createdAtMs: Long): String =
        "#$dispatchId · ${stamp(createdAtMs)}"

    /** Appends the reference line. Rows without an id (previews, tests) are left untouched. */
    fun append(base: String, dispatchId: Long, createdAtMs: Long): String {
        val trimmed = base.trimEnd()
        if (trimmed.isEmpty() || dispatchId <= 0L) return trimmed
        return "$trimmed\n(مرجع: ${reference(dispatchId, createdAtMs)})"
    }

    fun stamp(epochMs: Long): String =
        SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(epochMs))
}
