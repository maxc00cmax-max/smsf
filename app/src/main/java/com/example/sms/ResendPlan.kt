package com.example.sms

import com.example.data.DispatchStatus

/**
 * The order the undelivered messages go out in when she asks for them all again.
 *
 * "بعد كده" means later in the order they were received: a bank alert must not overtake the one that
 * came before it. Oldest first, and only rows that are still owed - a delivered message is not in the
 * list, so asking again cannot duplicate it.
 */
object ResendPlan {

    data class Row(val id: Long, val createdAtMs: Long, val status: String)

    fun order(rows: List<Row>): List<Row> =
        rows.filter { it.status in OWED }
            .sortedWith(compareBy({ it.createdAtMs }, { it.id }))

    val OWED = setOf(
        DispatchStatus.FAILED,
        DispatchStatus.SENT_UNCONFIRMED,
        DispatchStatus.RETRY_SCHEDULED,
        DispatchStatus.DEFERRED,
        DispatchStatus.DROPPED
    )
}
