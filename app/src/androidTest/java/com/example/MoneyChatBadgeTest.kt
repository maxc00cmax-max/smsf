package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.DispatchDestination
import com.example.ui.user.DestinationRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * The money badge, rendered for real.
 *
 * The row is a long Telegram chat id next to Arabic text, which is exactly the shape that wraps badly
 * or clips, so it is asserted on a device and a picture of each state is written into the app's files
 * directory for the CI job to pull out. A row that says "approved" when it is not, or that loses the
 * chat id, would be the failure that matters: she approves a chat once and then has to trust the row.
 */
@RunWith(AndroidJUnit4::class)
class MoneyChatBadgeTest {

    @get:Rule
    val compose = createComposeRule()

    private val destination = DispatchDestination.telegram(
        botToken = "111222:AAFakeTokenForTheUiTestOnly",
        chatId = "5551234567",
        label = "شات المالك",
        chatTitle = "شات المالك"
    )

    private fun render(approved: Boolean, screenshot: String) {
        compose.setContent {
            DestinationRow(
                destination = destination,
                moneyChatApproved = approved,
                onCommand = { }
            )
        }
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = compose.onNodeWithTag("destination_row_${destination.id}")
            .captureToImage()
            .asAndroidBitmap()
        FileOutputStream(File(context.filesDir, screenshot)).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun string(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test
    fun anApprovedRowNamesTheChat() {
        render(approved = true, screenshot = "money-badge-approved.png")
        // Compared against the app's own string, not a copy typed here: a copy drifts from the
        // resource, and then this test fails for a reason that has nothing to do with the row.
        compose.onNodeWithTag("destination_money_badge_${destination.id}")
            .assertTextEquals(string(R.string.settings_money_chat_approved, destination.chatId))
    }

    @Test
    fun anUnapprovedRowSaysSo() {
        render(approved = false, screenshot = "money-badge-unapproved.png")
        compose.onNodeWithTag("destination_money_badge_${destination.id}")
            .assertTextEquals(string(R.string.settings_money_chat_not_approved))
    }
}
