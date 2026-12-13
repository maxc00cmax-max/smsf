package com.example.sms

/**
 * Reads a Vodafone Cash SMS into money, or refuses to.
 *
 * Three rules decide everything here:
 *
 * 1. Only a message that matches a format seen on the phone is money. Anything else is UNKNOWN and
 *    is counted as skipped, never guessed at, because a wrong total is worse than no total.
 * 2. A balance is not money moved. Both formats carry a balance line, and the balance is ignored.
 * 3. The marketing tail is not part of the message. It advertises "1000ج" and "100ج" cashback, and
 *    those numbers must never reach a total. The structured part is cut at the first marketing
 *    marker, and every amount is read by an anchored pattern rather than by scanning numbers.
 *
 * Amounts are held in piastres as whole numbers, so no total can drift by a fraction of a pound.
 * The service fee is kept apart from the principal: folding it in silently would misstate what the
 * shop actually sent.
 */
object VfCashParser {

    const val CURRENCY_EGP = "EGP"

    enum class Direction { RECEIVED, SENT }

    /** The message's own date and time; the phone's timezone is applied when it is turned into an instant. */
    data class Moment(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int)

    data class Movement(
        val direction: Direction,
        val amountMinor: Long,
        val feeMinor: Long?,
        val currency: String = CURRENCY_EGP,
        val operationNumber: String?,
        val moment: Moment?,
        /** The sender's name on a received message; null on a transfer out. */
        val counterparty: String?,
        /** The other side's number: the recipient on a transfer out, the sender on a received message. */
        val counterpartyPhone: String?,
        /** The wallet the money landed on, when the message names it. */
        val walletPhone: String?,
        val rawBody: String
    ) {
        /** Principal plus fee, for when the shop wants the money that actually left. */
        val totalOutflowMinor: Long? get() = feeMinor?.let { amountMinor + it }
    }

    sealed interface Result {
        data class Money(val movement: Movement) : Result

        /** A balance notice: real, understood, and deliberately not money moved. */
        data class Statement(val reasonArabic: String) : Result

        data class Unknown(val reasonArabic: String) : Result
    }

    data class Totals(
        val currency: String = CURRENCY_EGP,
        val receivedMinor: Long = 0L,
        val receivedCount: Int = 0,
        val sentPrincipalMinor: Long = 0L,
        val sentCount: Int = 0,
        val feeMinor: Long = 0L,
        val skippedCount: Int = 0,
        val mixedCurrencies: Boolean = false
    )

    private val transferOut = Regex(
        "^تم تحويل\\s+([0-9]+(?:\\.[0-9]{1,2})?)\\s*جنيه\\s+لرقم\\s+([0-9]+)\\s+" +
            "مصاريف الخدمة\\s+([0-9]+(?:\\.[0-9]{1,2})?)\\s*جنيه"
    )
    private val moneyReceived = Regex(
        "^تم استلام مبلغ\\s+([0-9]+(?:\\.[0-9]{1,2})?)\\s*جنيه\\s+من رقم\\s+([0-9]+)\\s+" +
            "المسجل بإسم\\s+(.+?)\\s+على رقم محفظتك\\s+([0-9]+)"
    )
    private val operationNumber = Regex("رقم العملية\\s*:?\\s*([0-9]{6,})")
    private val operationMoment = Regex(
        "تاريخ العملية\\s*:?\\s*([0-9]{1,2}):([0-9]{2})\\s+([0-9]{2})-([0-9]{2})-([0-9]{2})"
    )

    /** Everything from the first of these onward is advertising, not transaction data. */
    private val marketingMarkers = listOf(
        "حول فلوس لأي محفظة",
        "تابع كل مصروفاتك",
        "http://vf.eg",
        "https://vf.eg",
        "vf.eg/vfcash"
    )

    private val balanceMarkers = listOf("رصيد حسابك", "رصيدك الحالي")
    private val transferMarkers = listOf(
        "تم تحويل",
        "تم استلام",
        "تم إرسال",
        "تم سداد",
        "تم الشراء",
        "تم السحب",
        "تم الإيداع"
    )

    fun parse(body: String): Result {
        val text = body.trim()
        if (text.isEmpty()) return Result.Unknown("رسالة فاضية")
        val structured = cutMarketing(text)
        return parseTransferOut(structured, text)
            ?: parseReceived(structured, text)
            ?: if (isBalanceNotice(text)) Result.Statement("إشعار رصيد، مش تحويل") else Result.Unknown("صيغة مش معروفة")
    }

    private fun parseTransferOut(structured: String, text: String): Result? {
        val match = transferOut.find(structured) ?: return null
        val principal = minorUnits(match.groupValues[1])
        val fee = minorUnits(match.groupValues[3])
        if (principal == null || fee == null) return Result.Unknown("مبلغ أو مصاريف غير مقروءة")
        if (principal > MAX_AMOUNT_MINOR || fee > MAX_AMOUNT_MINOR) {
            return Result.Unknown("مبلغ كبير بشكل غير معتاد")
        }
        return Result.Money(
            Movement(
                direction = Direction.SENT,
                amountMinor = principal,
                feeMinor = fee,
                operationNumber = operationNumber.find(structured)?.groupValues?.get(1),
                moment = momentOf(structured),
                counterparty = null,
                counterpartyPhone = match.groupValues[2],
                walletPhone = null,
                rawBody = text
            )
        )
    }

    private fun parseReceived(structured: String, text: String): Result? {
        val match = moneyReceived.find(structured) ?: return null
        val amount = minorUnits(match.groupValues[1]) ?: return Result.Unknown("مبلغ غير مقروء")
        if (amount > MAX_AMOUNT_MINOR) return Result.Unknown("مبلغ كبير بشكل غير معتاد")
        return Result.Money(
            Movement(
                direction = Direction.RECEIVED,
                amountMinor = amount,
                feeMinor = null,
                operationNumber = operationNumber.find(structured)?.groupValues?.get(1),
                moment = momentOf(structured),
                counterparty = match.groupValues[3].trim(),
                counterpartyPhone = match.groupValues[2],
                walletPhone = match.groupValues[4],
                rawBody = text
            )
        )
    }

    /**
     * Totals over whatever was parsed. The same operation number twice counts once: a message that
     * arrives by two paths is one movement. Currencies are never added together; a mixed set is
     * reported as mixed instead of producing a number that means nothing.
     */
    fun totals(results: List<Result>): Totals {
        val money = results.filterIsInstance<Result.Money>().map { it.movement }
        val skipped = results.count { it !is Result.Money }
        val currencies = money.map { it.currency }.toSet()
        val seen = HashSet<String>()
        val unique = money.filter { movement ->
            val key = movement.operationNumber
            key == null || seen.add(key)
        }
        val received = unique.filter { it.direction == Direction.RECEIVED }
        val sent = unique.filter { it.direction == Direction.SENT }
        return Totals(
            currency = currencies.singleOrNull() ?: CURRENCY_EGP,
            receivedMinor = received.sumOf { it.amountMinor },
            receivedCount = received.size,
            sentPrincipalMinor = sent.sumOf { it.amountMinor },
            sentCount = sent.size,
            feeMinor = sent.sumOf { it.feeMinor ?: 0L },
            skippedCount = skipped,
            mixedCurrencies = currencies.size > 1
        )
    }

    /**
     * The largest amount this app will believe: one billion pounds, in piastres.
     *
     * A wallet message that claims more than that is not a payment, it is a garbled line, and a
     * number that size in a total would swamp every real movement. It is refused and counted as
     * unreadable rather than added.
     */
    const val MAX_AMOUNT_MINOR = 100_000_000_000L

    /** "590" and "50.00" both become piastres. */
    internal fun minorUnits(raw: String): Long? {
        val parts = raw.trim().split('.')
        val pounds = parts.getOrNull(0)?.toLongOrNull() ?: return null
        // A line with more digits than this cannot be a pound amount, and multiplying it would
        // silently overflow into a negative number that then subtracts from the total.
        if (pounds > Long.MAX_VALUE / 100L) return null
        val piastres = when (parts.size) {
            1 -> 0L
            2 -> parts[1].padEnd(2, '0').take(2).toLongOrNull() ?: return null
            else -> return null
        }
        return pounds * 100 + piastres
    }

    internal fun cutMarketing(text: String): String {
        val cut = marketingMarkers.mapNotNull { marker -> text.indexOf(marker).takeIf { it >= 0 } }
            .minOrNull() ?: return text
        return text.substring(0, cut)
    }

    private fun momentOf(text: String): Moment? {
        val m = operationMoment.find(text) ?: return null
        val hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: return null
        val year = 2000 + (m.groupValues[3].toIntOrNull() ?: return null)
        val month = m.groupValues[4].toIntOrNull() ?: return null
        val day = m.groupValues[5].toIntOrNull() ?: return null
        return Moment(year, month, day, hour, minute)
    }

    private fun isBalanceNotice(text: String): Boolean =
        balanceMarkers.any { text.contains(it) } && transferMarkers.none { text.contains(it) }
}
