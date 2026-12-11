package com.example.data

/**
 * The one place a queue status becomes words the shop reads.
 *
 * Every state has its own line on purpose. The log used to fall through to "فشل" for anything it
 * did not recognise, so a message waiting for the network looked like a failure, and a message the
 * carrier accepted but never confirmed looked like a failure too.
 */
object DispatchStatusLabel {

    fun arabic(status: String, retryCount: Int = 0): String = when (status) {
        DispatchStatus.PENDING -> "في الانتظار"
        DispatchStatus.SENDING -> "جاري الإرسال"
        DispatchStatus.SENT -> "أُرسلت"
        DispatchStatus.DELIVERED -> "مُسلّمة"
        DispatchStatus.RETRY_SCHEDULED -> "إعادة محاولة ($retryCount)"
        DispatchStatus.DEFERRED -> "بانتظار عودة الشبكة"
        DispatchStatus.SENT_UNCONFIRMED -> "تعذر تأكيد الإرسال"
        DispatchStatus.FAILED -> "فشلت"
        DispatchStatus.DROPPED -> "اتشالت — الطابور كان مليان"
        else -> "حالة غير معروفة"
    }

    /** Whether the shop can usefully tap retry on this row. */
    fun canRetry(status: String): Boolean =
        status == DispatchStatus.FAILED || status == DispatchStatus.RETRY_SCHEDULED

    /** True while the message is still on its way, so the log does not call it done. */
    fun isInFlight(status: String): Boolean = when (status) {
        DispatchStatus.PENDING,
        DispatchStatus.SENDING,
        DispatchStatus.RETRY_SCHEDULED,
        DispatchStatus.DEFERRED -> true
        else -> false
    }
}
