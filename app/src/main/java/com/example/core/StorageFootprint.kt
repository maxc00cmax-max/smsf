package com.example.core

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * How much the app is keeping, as a number she can read.
 *
 * Nothing is deleted any more, so the data only grows. That is her decision, and the app's job is to
 * say how much it is: the database size and the number of stored messages. It never trims to make the
 * number smaller.
 */
object StorageFootprint {

    /** Rows worth telling her about before the phone notices. */
    const val ROW_WARN_THRESHOLD = 20_000

    /** Bytes worth telling her about. */
    const val SIZE_WARN_BYTES = 200L * 1024L * 1024L

    data class Reading(val rows: Long, val bytes: Long) {
        val arabic: String
            get() = "قاعدة البيانات: ${formatBytes(bytes)} • ${rows} رسالة محفوظة"

        val warningArabic: String?
            get() = when {
                rows >= ROW_WARN_THRESHOLD && bytes >= SIZE_WARN_BYTES ->
                    "البيانات كبرت: ${formatBytes(bytes)} و$rows رسالة. مفيش حاجة بتتمسح — القرار قرارك."
                rows >= ROW_WARN_THRESHOLD ->
                    "$rows رسالة محفوظة. مفيش حاجة بتتمسح — القرار قرارك."
                bytes >= SIZE_WARN_BYTES ->
                    "البيانات كبرت: ${formatBytes(bytes)}. مفيش حاجة بتتمسح — القرار قرارك."
                else -> null
            }
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f جيجا", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f ميجا", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%d كيلو", bytes / 1024L)
        else -> "$bytes بايت"
    }

    fun read(context: Context, rows: Long): Reading {
        val file = context.getDatabasePath("hisn.db")
        val bytes = listOf(file, File(file.path + "-wal"), File(file.path + "-shm"))
            .filter { it.exists() }
            .sumOf { it.length() }
        return Reading(rows = rows, bytes = bytes)
    }
}
