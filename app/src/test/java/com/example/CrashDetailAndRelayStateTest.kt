package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.CrashGuard
import com.example.core.RelayState
import com.example.core.TextCut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.regex.PatternSyntaxException

/**
 * The card may not claim a state it has no evidence for, and a crash notice must keep enough of the
 * fault to be fixed.
 *
 * What would have to break for these tests to fail: the status card going back to reading the
 * switch, a preview cutting an emoji in half, or the crash record dropping the second line - which
 * is where a regex pattern or a file path lives, and the reason vc33's crash could not be diagnosed
 * from the notice alone.
 */
@RunWith(RobolectricTestRunner::class)
class CrashDetailAndRelayStateTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `green is only shown when the switch is on and the service is up`() {
        assertTrue(RelayState.showsWorking(intentOn = true, serviceUp = true))
        assertFalse(RelayState.showsWorking(intentOn = true, serviceUp = false))
        assertFalse(RelayState.showsWorking(intentOn = false, serviceUp = true))
        assertFalse(RelayState.showsWorking(intentOn = false, serviceUp = false))
    }

    @Test
    fun `the headline names the state, not the switch`() {
        assertEquals(RelayState.Headline.ACTIVE, RelayState.headline(intentOn = true, serviceUp = true))
        assertEquals(
            RelayState.Headline.WANTED_SERVICE_DOWN,
            RelayState.headline(intentOn = true, serviceUp = false)
        )
        assertEquals(
            RelayState.Headline.RUNNING_SWITCH_OFF,
            RelayState.headline(intentOn = false, serviceUp = true)
        )
        assertEquals(RelayState.Headline.STOPPED, RelayState.headline(intentOn = false, serviceUp = false))
    }

    @Test
    fun `a cut never ends between the two halves of an emoji`() {
        val text = "a\uD83D\uDFE1b"
        assertEquals("a", TextCut.at(text, 2))
        assertEquals("a\uD83D\uDFE1", TextCut.at(text, 3))
        assertEquals(text, TextCut.at(text, 4))
        assertEquals("a\uD83D\uDFE1…", TextCut.withEllipsis(text, 3))
        assertEquals(text, TextCut.withEllipsis(text, 10))
    }

    @Test
    fun `the crash record keeps the second line, where the pattern lives`() {
        val fault = PatternSyntaxException(
            "Syntax error in regexp pattern",
            "\\{\\{[^}]*}}",
            10
        )
        val detail = CrashGuard.detail(fault)
        assertTrue("the description must survive: $detail", detail.contains("Syntax error"))
        assertTrue("the pattern must survive: $detail", detail.contains("[^}]*}}"))

        CrashGuard.record(context, "ConnectivityThread", fault)
        val stored = CrashGuard.lastCrash(context)
        assertNotNull(stored)
        assertTrue(stored?.detail.orEmpty().contains("[^}]*}}"))
        assertTrue(stored?.text.orEmpty().contains("ConnectivityThread"))
    }
}
