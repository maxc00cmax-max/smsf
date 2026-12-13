package com.example.sms

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The window a total covers, and the sentence that reports it.
 *
 * A total is always recomputed from stored movements between the current baseline and now, never from
 * a running figure, so a reset cannot leave a number that drifts. The baseline is a timestamp, not a
 * delete: everything before it is still on the phone and still readable.
 */
object MoneyLedgerPolicy {

    data class Window(val fromMs: Long, val toMs: Long)

    /** The message's own date, read in the shop's timezone. Null when the message carried no date. */
    fun instantOf(moment: VfCashParser.Moment?, zone: TimeZone): Long? {
        if (moment == null) return null
        val calendar = Calendar.getInstance(zone)
        calendar.clear()
        calendar.set(moment.year, moment.month - 1, moment.day, moment.hour, moment.minute, 0)
        return calendar.timeInMillis
    }

    fun inWindow(instantMs: Long?, window: Window): Boolean =
        instantMs != null && instantMs >= window.fromMs && instantMs <= window.toMs

    /** "1,240.00 جنيه" - grouped pounds and piastres, never a rounded float. */
    fun amountArabic(minor: Long): String {
        val sign = if (minor < 0) "-" else ""
        val absolute = if (minor < 0) -minor else minor
        return String.format(Locale.US, "%s%,d.%02d جنيه", sign, absolute / 100, absolute % 100)
    }

    /**
     * "من 10/12/2026 22:55 إلى 11/12/2026 04:30".
     *
     * With no reset pressed yet the window starts at zero, and printing 01/01/1970 would read as a
     * broken figure rather than as "everything since the first message". So that case says what it
     * is instead of showing a date that never happened.
     */
    fun periodArabic(window: Window, zone: TimeZone): String {
        val format = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
        format.timeZone = zone
        val to = format.format(Date(window.toMs))
        val from = if (window.fromMs <= 0L) "أول رسالة محسوبة" else format.format(Date(window.fromMs))
        return "من $from إلى $to"
    }

    /**
     * What the bot answers. The count, the amount with its currency and the period always appear;
     * the fee and total outflow appear on the sent side because the fee is not part of the principal;
     * skipped messages are named so a wrong parse is visible instead of silently folded in.
     */
    fun replyArabic(
        direction: VfCashParser.Direction,
        totals: VfCashParser.Totals,
        window: Window,
        zone: TimeZone
    ): String {
        val lines = mutableListOf<String>()
        // A mixed set of currencies has no single total, and printing one next to a warning would be
        // exactly the wrong number she said is worse than none. So the count is stated and the amount
        // is not: the number is refused, not qualified.
        if (totals.mixedCurrencies) {
            val count = when (direction) {
                VfCashParser.Direction.RECEIVED -> totals.receivedCount
                VfCashParser.Direction.SENT -> totals.sentCount
            }
            lines += "الرسائل بعملات مختلفة، ما ينفعش أطلع رقم واحد منها. العدد: $count رسالة"
            lines += "الفترة: ${periodArabic(window, zone)}"
            if (totals.skippedCount > 0) {
                lines += "فيه ${totals.skippedCount} رسالة مش مفهومة، ما اتحسبتش"
            }
            return lines.joinToString("\n")
        }
        when (direction) {
            VfCashParser.Direction.RECEIVED ->
                lines += "المستلم: ${amountArabic(totals.receivedMinor)} من ${totals.receivedCount} رسالة"
            VfCashParser.Direction.SENT -> {
                lines += "المحوّل: ${amountArabic(totals.sentPrincipalMinor)} من ${totals.sentCount} رسالة"
                if (totals.feeMinor > 0L) {
                    lines += "مصاريف الخدمة: ${amountArabic(totals.feeMinor)}"
                    lines += "الإجمالي الخارج: ${amountArabic(totals.sentPrincipalMinor + totals.feeMinor)}"
                }
            }
        }
        lines += "الفترة: ${periodArabic(window, zone)}"
        if (totals.skippedCount > 0) {
            lines += "فيه ${totals.skippedCount} رسالة مش مفهومة، ما اتحسبتش"
        }
        return lines.joinToString("\n")
    }
}
