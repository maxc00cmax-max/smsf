package com.example.sms

import com.example.data.DispatchStatusLabel

/**
 * Nine messages failing for one reason are one problem, not nine lines.
 *
 * The failure dialog listed every row, so the same sentence repeated down the screen and the list
 * looked like noise instead of a report. Rows that share a reason and a state collapse into one line
 * with a count, in the order they first appear.
 */
object FailureGrouping {

    data class Group(val status: String, val reason: String, val count: Int)

    fun group(rows: List<Pair<String, String>>): List<Group> {
        val order = LinkedHashMap<Pair<String, String>, Int>()
        for (row in rows) {
            val key = row.first to ReasonText.clean(row.second)
            order[key] = (order[key] ?: 0) + 1
        }
        return order.map { (key, count) -> Group(key.first, key.second, count) }
    }

    fun line(group: Group, retryCount: Int = 0): String {
        val head = DispatchStatusLabel.arabic(group.status, retryCount)
        val counted = if (group.count > 1) " ($head ×${group.count})" else " • $head"
        return counted + " • " + group.reason
    }
}
