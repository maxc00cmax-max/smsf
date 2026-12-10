package com.example

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast is not decoration: a shop owner reads this screen in a bright shop and in a dark
 * stockroom, and the copy that says "the licence stopped" has to be readable in both.
 *
 * These are the WCAG 2.1 AA numbers for normal text (4.5:1) computed from the palette itself, so
 * a colour tweak that breaks readability fails here instead of in the field.
 */
class ContrastTest {

    private fun channel(value: Float): Double {
        val v = value.toDouble()
        return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val one = luminance(a)
        val two = luminance(b)
        val lighter = maxOf(one, two)
        val darker = minOf(one, two)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun assertReadable(foreground: Color, background: Color, label: String) {
        val ratio = contrast(foreground, background)
        assertTrue(
            "$label measures ${"%.2f".format(ratio)}:1, below the 4.5:1 AA floor",
            ratio >= 4.5
        )
    }

    private val surfaces = mapOf(
        "background" to ObsidianBg,
        "surface" to ObsidianSurface,
        "elevated surface" to ObsidianSurfaceElevated
    )

    @Test
    fun `body text is readable on every dark surface`() {
        surfaces.forEach { (name, surface) ->
            assertReadable(TextPrimary, surface, "primary text on $name")
            assertReadable(TextSecondary, surface, "secondary text on $name")
            assertReadable(TextMuted, surface, "muted text on $name")
        }
    }

    @Test
    fun `status colours are readable on the containers they sit in`() {
        assertReadable(EmeraldBright, EmeraldContainer, "emerald text on the emerald container")
        assertReadable(CrimsonAlert, CrimsonContainer, "alert text on the alert container")
        assertReadable(AmberAccent, AmberContainer, "amber text on the amber container")
        assertReadable(CrimsonAlert, ObsidianSurface, "alert text on a card")
    }

    @Test
    fun `the muted tone stays visibly quieter than the secondary tone`() {
        // The point of a muted colour is hierarchy: if it stops being darker than secondary text
        // the screens lose their structure, which is its own usability problem.
        val muted = luminance(TextMuted)
        val secondary = luminance(TextSecondary)
        assertTrue("muted text must stay dimmer than secondary text", muted < secondary)
    }
}
