package com.example.sms

/**
 * What a Vodafone Cash message is, before any number is added to a total.
 *
 * The rule that matters most: a message that is not recognised is not guessed at. A balance notice
 * reports what is in the wallet, it does not move money, so it is classified and left out of both
 * totals. Everything unrecognised comes back as UNKNOWN and is counted as skipped, so a wrong total
 * can never be produced by a message the parser did not understand.
 *
 * Only formats that have been seen on the phone are listed here. New ones are added from real
 * samples, never from a template that looks plausible.
 */
object MoneyMessageClassifier {

    enum class Kind {
        /** "رصيد حسابك في فودافون كاش الحالي ..." - a statement of balance, not a transfer. */
        BALANCE_NOTICE,

        /** Not recognised yet: skipped and counted, never added to a total. */
        UNKNOWN
    }

    data class Result(val kind: Kind, val reasonArabic: String)

    fun classify(body: String): Result {
        val text = body.trim()
        if (text.isEmpty()) return Result(Kind.UNKNOWN, "رسالة فاضية")
        if (isBalanceNotice(text)) {
            return Result(Kind.BALANCE_NOTICE, "إشعار رصيد، مش تحويل")
        }
        return Result(Kind.UNKNOWN, "صيغة مش معروفة")
    }

    /**
     * The wallet balance notice. Both halves are required: the phrase alone could appear inside a
     * transfer message, and counting a transfer as a balance notice would drop real money.
     */
    private fun isBalanceNotice(text: String): Boolean =
        text.contains("رصيد حسابك") && text.contains("فودافون كاش") &&
            text.contains("الحالي") && !containsTransferWord(text)

    private fun containsTransferWord(text: String): Boolean =
        TRANSFER_WORDS.any { text.contains(it) }

    /** Words that mean money moved. A message carrying one is never treated as a balance notice. */
    private val TRANSFER_WORDS = listOf(
        "تم تحويل",
        "تم استلام",
        "تم إرسال",
        "تم سداد",
        "تم الشراء",
        "تم السحب",
        "تم الإيداع",
        "خصم",
        "استلمت",
        "حولت"
    )
}
