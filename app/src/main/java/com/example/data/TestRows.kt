package com.example.data

import com.example.sms.SmsFailureNotifier

/**
 * The rows a test writes, and the rule that keeps them out of everything she reads.
 *
 * A test send is not a message the shop received. It must not take a number from the capture order
 * she reads as the queue order, must not raise the counts on the dashboard, and must not appear in
 * the failures list - a broken bot test is not a payment that failed. The section marks the row and
 * every query that faces her filters it out.
 */
object TestRows {

    /** The SIM test row. It is a real SMS send, so the row is stored and drained like any other. */
    const val SIM = SmsFailureNotifier.SECTION_SIM_TEST

    /** A Telegram bot test. No row is written for it; the name is here so the filter is complete. */
    const val TELEGRAM = "__TG_TEST__"

    /** SQL fragment for the rows a person should see. */
    const val REAL_ROWS = "matchedSection NOT IN ('__SIM_TEST__', '__TG_TEST__')"

    fun isTest(section: String?): Boolean = section == SIM || section == TELEGRAM
}
