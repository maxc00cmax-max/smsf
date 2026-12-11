package com.example

import com.example.sms.MoneyBotRouter
import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The two buttons and the two resets, by label and by slash command. A label the app does not
 * recognise is an ignored press, never a guessed action.
 */
class MoneyBotRouterTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `the two total buttons answer with their own direction`() {
        assertEquals(
            MoneyBotRouter.Action.ShowTotal(VfCashParser.Direction.RECEIVED),
            MoneyBotRouter.route(MoneyBotRouter.LABEL_RECEIVED, null, now)
        )
        assertEquals(
            MoneyBotRouter.Action.ShowTotal(VfCashParser.Direction.SENT),
            MoneyBotRouter.route(MoneyBotRouter.LABEL_SENT, null, now)
        )
    }

    @Test
    fun `slash commands work too, so a typed command is not a dead end`() {
        assertEquals(
            MoneyBotRouter.Action.ShowTotal(VfCashParser.Direction.SENT),
            MoneyBotRouter.route("/sent", null, now)
        )
        assertEquals(
            MoneyBotRouter.Action.ShowTotal(VfCashParser.Direction.RECEIVED),
            MoneyBotRouter.route("  إجمالي   المستلم ", null, now)
        )
    }

    @Test
    fun `a reset asks first and never fires on the first press`() {
        val asked = MoneyBotRouter.route(MoneyBotRouter.LABEL_RESET_RECEIVED, null, now)
        assertEquals(MoneyBotRouter.Action.AskResetConfirm(VfCashParser.Direction.RECEIVED), asked)
    }

    @Test
    fun `a confirmation inside the window resets the direction that was asked about`() {
        val pending = MoneyBotRouter.PendingReset(VfCashParser.Direction.SENT, now)
        assertEquals(
            MoneyBotRouter.Action.Reset(VfCashParser.Direction.SENT),
            MoneyBotRouter.route(MoneyBotRouter.LABEL_CONFIRM, pending, now + 5_000L)
        )
    }

    @Test
    fun `a confirmation after the window does nothing`() {
        val pending = MoneyBotRouter.PendingReset(VfCashParser.Direction.SENT, now)
        assertEquals(
            MoneyBotRouter.Action.Ignored,
            MoneyBotRouter.route(MoneyBotRouter.LABEL_CONFIRM, pending, now + MoneyBotRouter.CONFIRM_WINDOW_MS + 1L)
        )
    }

    @Test
    fun `a confirmation with nothing armed does nothing`() {
        assertEquals(MoneyBotRouter.Action.Ignored, MoneyBotRouter.route(MoneyBotRouter.LABEL_CONFIRM, null, now))
    }

    @Test
    fun `cancel is recognised and anything else is ignored`() {
        assertEquals(MoneyBotRouter.Action.Cancelled, MoneyBotRouter.route(MoneyBotRouter.LABEL_CANCEL, null, now))
        assertEquals(MoneyBotRouter.Action.Ignored, MoneyBotRouter.route("مرحبا", null, now))
        assertEquals(MoneyBotRouter.Action.Ignored, MoneyBotRouter.route("", null, now))
    }
}
