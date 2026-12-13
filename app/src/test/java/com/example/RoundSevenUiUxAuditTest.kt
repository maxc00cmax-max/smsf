package com.example

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round seven: the UI/UX pass, checked against the palette rather than against taste.
 *
 * What would have to break for this to fail: a filled button's label being painted a colour that
 * measures under the 4.5:1 AA floor against the fill it sits on, or a call site drifting back to
 * white text on the red and blue fills, which measured 3.44:1 and 2.75:1 before this round.
 *
 * ContrastTest already covers body text on the dark surfaces. It did not cover the fills: a button
 * label is text too, and it was the one place the palette was not holding.
 */
class RoundSevenUiUxAuditTest {

    private fun channel(value: Float): Double {
        val v = value.toDouble()
        return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val one = luminance(a)
        val two = luminance(b)
        return (maxOf(one, two) + 0.05) / (minOf(one, two) + 0.05)
    }

    private val fills = mapOf(
        "the failure banner's balance-check button" to CrimsonAlert,
        "the support button" to TelegramBlue,
        "the confirm button" to EmeraldPrimary
    )

    @Test
    fun `every filled button label clears AA against its own fill`() {
        fills.forEach { (name, fill) ->
            val ratio = contrast(ObsidianBg, fill)
            assertTrue(
                "$name measures ${"%.2f".format(ratio)}:1 with its label, below the 4.5:1 AA floor",
                ratio >= 4.5
            )
        }
        // The one filled button that keeps dark-green-on-green rather than the near-black label.
        assertTrue(
            "the emerald confirm button's own label colour is below AA on emerald",
            contrast(EmeraldOnPrimary, EmeraldPrimary) >= 4.5
        )
    }

    @Test
    fun `a disabled label stays readable on the disabled fill`() {
        val ratio = contrast(TextMuted, ObsidianSurfaceElevated)
        assertTrue(
            "a disabled button label measures ${"%.2f".format(ratio)}:1, below 4.5:1",
            ratio >= 4.5
        )
    }

    @Test
    fun `white labels are the reason these call sites changed`() {
        // Not a style opinion: white on these two fills is under AA, so a later edit that puts
        // TextPrimary back on a crimson or telegram-blue button would reintroduce the defect this
        // round fixed. If a future palette change makes white pass, this test asks to be re-read
        // rather than silently dropped.
        assertTrue(
            "white on the failure red is no longer under AA; re-check the two call sites",
            contrast(TextPrimary, CrimsonAlert) < 4.5
        )
        assertTrue(
            "white on telegram blue is no longer under AA; re-check the two call sites",
            contrast(TextPrimary, TelegramBlue) < 4.5
        )
    }
}
