package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Why an inbound message was not forwarded.
 *
 * These are the states the shop cannot otherwise see. The app used to drop the message and say
 * nothing, so a payment notice that arrived while the licence was expired looked exactly like a
 * quiet hour with no sales.
 */
object MissedReason {
    const val NOT_ACTIVATED = "NOT_ACTIVATED"
    const val SECURITY_THREAT = "SECURITY_THREAT"
    const val NOT_CONFIGURED = "NOT_CONFIGURED"
    const val VAULT_UNAVAILABLE = "VAULT_UNAVAILABLE"

    fun arabic(reason: String): String = when (reason) {
        NOT_ACTIVATED -> "الترخيص غير نشط"
        SECURITY_THREAT -> "فحص السلامة أوقف التحويل"
        NOT_CONFIGURED -> "قاعدة التوجيه أو رقم الهدف غير جاهز"
        VAULT_UNAVAILABLE -> "تعذر فتح خزنة الإعدادات"
        else -> "سبب غير معروف"
    }
}

/**
 * One inbound message that arrived while forwarding was expected but could not happen.
 *
 * Only the sender, the time and the reason are stored. The body is deliberately left out: the
 * message is still in the phone's own SMS inbox, so a copy here would add a second place for an
 * OTP or a payment amount to leak without making recovery any easier.
 */
@Entity(
    tableName = "missed_inbound",
    indices = [Index(value = ["createdAtMs"]), Index(value = ["sender", "reason", "createdAtMs"])]
)
data class MissedInboundEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val reason: String,
    val subscriptionId: Int = -1,
    val createdAtMs: Long = System.currentTimeMillis()
)
