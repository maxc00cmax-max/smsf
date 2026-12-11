package com.example

import com.example.sms.MoneyMessageClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A wrong total is worse than no total. The classifier therefore only answers two things for now:
 * this is the balance notice, which is not a transfer, or this is not recognised and must be skipped.
 */
class MoneyMessageClassifierTest {

    /** Her own message, as it arrived. */
    private val balanceNotice = "رصيد حسابك في فودافون كاش الحالي 6.10 جنيه.\n" +
        "تاريخ العملية: 22:57 26-12-10\n" +
        "رقم العملية: 026734018701.\n" +
        "دلوقتي تقدر تتابع المتبقي من الحد اليومي والشهري لمحفظتك بسهولة من خلال: " +
        "http://vf.eg/vfcash?id=WalletLimits"

    @Test
    fun `the balance notice is recognised and is not money moved`() {
        val result = MoneyMessageClassifier.classify(balanceNotice)
        assertEquals(MoneyMessageClassifier.Kind.BALANCE_NOTICE, result.kind)
    }

    @Test
    fun `a message with a transfer word is never treated as a balance notice`() {
        val mixed = "رصيد حسابك في فودافون كاش الحالي 6.10 جنيه. تم تحويل 100 جنيه إلى 01000000000"
        assertEquals(MoneyMessageClassifier.Kind.UNKNOWN, MoneyMessageClassifier.classify(mixed).kind)
    }

    @Test
    fun `an unfamiliar format is unknown, not guessed`() {
        assertEquals(MoneyMessageClassifier.Kind.UNKNOWN, MoneyMessageClassifier.classify("كود التحقق 1234").kind)
        assertEquals(MoneyMessageClassifier.Kind.UNKNOWN, MoneyMessageClassifier.classify("").kind)
        assertEquals(MoneyMessageClassifier.Kind.UNKNOWN, MoneyMessageClassifier.classify("   ").kind)
    }

    @Test
    fun `every classification carries a reason in the shop's words`() {
        listOf(balanceNotice, "كود التحقق 1234", "").forEach { body ->
            assertTrue(MoneyMessageClassifier.classify(body).reasonArabic.isNotBlank())
        }
    }
}
