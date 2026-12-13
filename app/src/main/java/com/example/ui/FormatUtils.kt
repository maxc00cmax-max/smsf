package com.example.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    fun formatDateTime(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("ar"))
        return sdf.format(Date(epochMs))
    }

    /**
     * A licence with no expiry is stored as [Long.MAX_VALUE] (the ungated build and an offline token
     * issued without one). Counting days from that gives "متبقي 106751970366 يوم", which reads as a
     * broken app on the first line of the first screen, so it says what it means instead.
     */
    private const val OPEN_LICENCE_MS = 100L * 365L * 24L * 60L * 60L * 1000L

    fun formatRemainingTime(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (expiresAtMs >= nowMs + OPEN_LICENCE_MS) return "صلاحية مفتوحة"
        val diff = expiresAtMs - nowMs
        if (diff <= 0L) return "منتهي الصلاحية"
        val totalMinutes = diff / 60_000L
        val days = totalMinutes / (60L * 24L)
        val hours = (totalMinutes % (60L * 24L)) / 60L
        val minutes = totalMinutes % 60L
        return when {
            days > 0L -> "متبقي $days يوم و $hours ساعة"
            hours > 0L -> "متبقي $hours ساعة و $minutes دقيقة"
            else -> "متبقي $minutes دقيقة"
        }
    }
}
