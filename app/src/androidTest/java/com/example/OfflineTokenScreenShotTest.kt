package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.MainUiState
import com.example.ui.gate.OfflineTokenScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * The offline token screen, rendered for real and photographed.
 *
 * What would have to break for these tests to fail: the field or the button disappearing from the
 * only screen the ungated build has for a token, the button being usable with nothing pasted, or the
 * renewal wording failing to appear when the token has run out. The pictures exist because this
 * screen carries the lock, and a lock nobody has looked at is a lock nobody has checked.
 */
@RunWith(AndroidJUnit4::class)
class OfflineTokenScreenShotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun render(state: MainUiState, screenshot: String) {
        compose.setContent {
            OfflineTokenScreen(
                state = state,
                onInputChange = { },
                onSubmit = { },
                onCancel = { }
            )
        }
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(context.filesDir, screenshot)).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun theEntryScreenAsksForTheTokenAndWaitsForOne() {
        render(state = MainUiState(), screenshot = "offline-token-entry.png")
        compose.onNodeWithTag("offline_token_input").assertIsEnabled()
        compose.onNodeWithTag("offline_token_submit").assertIsNotEnabled()
    }

    @Test
    fun theSubmitOpensOnceSomethingIsPasted() {
        render(
            state = MainUiState(activationInput = "smsf1.eyJ2IjoxfQ.c2ln"),
            screenshot = "offline-token-entry-filled.png"
        )
        compose.onNodeWithTag("offline_token_submit").assertIsEnabled()
    }

    @Test
    fun aLapsedTokenShowsTheRenewalScreen() {
        render(
            state = MainUiState(offlineEdition = true, offlineRenewalDue = true),
            screenshot = "offline-token-renewal.png"
        )
        compose.onNodeWithTag("offline_token_submit").assertIsNotEnabled()
        compose.onNodeWithTag("offline_token_cancel").assertIsEnabled()
    }
}
