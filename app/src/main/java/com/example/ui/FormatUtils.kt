package com.example.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    fun formatDateTime(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("ar"))
        return sdf.format(Date(epochMs))
    }

    fun formatRemainingTime(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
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
