package com.example.sms

/**
 * What a button press or a typed command means.
 *
 * The bot is the shop's only interface to the totals, so the labels are the ones she will press and
 * they are also typed text: a button that fails silently because the app expects a slash command is a
 * dead button. Every label is accepted with or without a slash.
 *
 * A reset asks first. Pressing reset once arms it, and only a confirmation inside the window performs
 * it, so a tap in a pocket cannot move a money baseline.
 */
object MoneyBotRouter {

    const val LABEL_RECEIVED = "إجمالي المستلم"
    const val LABEL_SENT = "إجمالي المحوّل"
    const val LABEL_RESET_RECEIVED = "تصفير المستلم"
    const val LABEL_RESET_SENT = "تصفير المحوّل"
    const val LABEL_STATUS = "حالة التطبيق / تنشيط"
    const val LABEL_CONFIRM = "تأكيد"
    const val LABEL_CANCEL = "إلغاء"

    /** How long an armed reset waits for its confirmation. */
    const val CONFIRM_WINDOW_MS = 60_000L

    sealed interface Action {
        data class ShowTotal(val direction: VfCashParser.Direction) : Action

        data class AskResetConfirm(val direction: VfCashParser.Direction) : Action

        data class Reset(val direction: VfCashParser.Direction) : Action

        data object ShowStatus : Action

        data object Cancelled : Action

        data object Ignored : Action
    }

    data class PendingReset(val direction: VfCashParser.Direction, val askedAtMs: Long)

    fun route(text: String, pending: PendingReset?, nowMs: Long): Action {
        val normalized = normalize(text)
        return when {
            normalized == normalize(LABEL_STATUS) ||
                normalized == "حالة التطبيق" ||
                normalized == "حاله التطبيق" ||
                normalized == "حالة التطبيق وتنشيطه" ||
                normalized == "/status" ||
                normalized == "/wake" ||
                normalized == "/ping" ||
                normalized == "الحالة" ||
                normalized == "حاله" ||
                normalized == "حالة" ||
                normalized == "تنشيط" ||
                normalized == "نشط" ||
                normalized == "إيقاظ" ||
                normalized == "ايقاظ" ||
                normalized == "صاحي" ||
                normalized == "تقرير" ||
                normalized == "فحص" -> Action.ShowStatus
            normalized == normalize(LABEL_RECEIVED) || normalized == "/received" ->
                Action.ShowTotal(VfCashParser.Direction.RECEIVED)
            normalized == normalize(LABEL_SENT) || normalized == "/sent" ->
                Action.ShowTotal(VfCashParser.Direction.SENT)
            normalized == normalize(LABEL_RESET_RECEIVED) || normalized == "/reset_received" ->
                Action.AskResetConfirm(VfCashParser.Direction.RECEIVED)
            normalized == normalize(LABEL_RESET_SENT) || normalized == "/reset_sent" ->
                Action.AskResetConfirm(VfCashParser.Direction.SENT)
            normalized == normalize(LABEL_CANCEL) || normalized == "/cancel" -> Action.Cancelled
            normalized == normalize(LABEL_CONFIRM) || normalized == "/confirm" -> confirm(pending, nowMs)
            else -> Action.Ignored
        }
    }

    private fun confirm(pending: PendingReset?, nowMs: Long): Action {
        if (pending == null) return Action.Ignored
        if (nowMs - pending.askedAtMs > CONFIRM_WINDOW_MS) return Action.Ignored
        return Action.Reset(pending.direction)
    }

    private fun normalize(text: String): String = text.trim()
        .replace("\u200f", "")
        .replace("\u200e", "")
        .replace(com.example.core.TextPatterns.WHITESPACE, " ")
        .lowercase()
}
