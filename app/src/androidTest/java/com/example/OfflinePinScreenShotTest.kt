package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.AppScreen
import com.example.ui.MainUiState
import com.example.ui.gate.OfflinePinScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * The PIN screens, rendered for real and photographed.
 *
 * What would have to break for these tests to fail: the setup screen losing its second field, the
 * button being usable before six digits are in, or the entry screen losing the admin-token way out.
 * The pictures exist because a gate nobody has looked at is a gate nobody has checked.
 */
@RunWith(AndroidJUnit4::class)
class OfflinePinScreenShotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun render(state: MainUiState, screenshot: String) {
        compose.setContent {
            OfflinePinScreen(
                state = state,
                onPinChange = { _, _ -> },
                onSubmit = { },
                onAdminRecovery = { }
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
    fun thePinSetupAsksTwiceAndWaitsForBoth() {
        render(
            state = MainUiState(currentScreen = AppScreen.PIN_SETUP, offlineEdition = true, offlinePin = "123456"),
            screenshot = "offline-pin-setup.png"
        )
        compose.onNodeWithTag("offline_pin_input").assertIsEnabled()
        compose.onNodeWithTag("offline_pin_confirm_input").assertIsEnabled()
        // Six digits in the first field only: still not submittable, because the second is empty.
        compose.onNodeWithTag("offline_pin_submit").assertIsNotEnabled()
        // First run: there is no PIN to forget yet, so the recovery link must not be offered.
        compose.onNodeWithTag("offline_pin_admin_recovery").assertDoesNotExist()
    }

    @Test
    fun thePinEntryShowsTheErrorAndTheWayOut() {
        render(
            state = MainUiState(
                currentScreen = AppScreen.PIN_ENTRY,
                offlineEdition = true,
                offlinePin = "123456",
                offlinePinError = "الرقم غلط. فاضل 5 محاولات قبل ما تحتاج توكين الأدمن."
            ),
            screenshot = "offline-pin-entry.png"
        )
        compose.onNodeWithTag("offline_pin_submit").assertIsEnabled()
        compose.onNodeWithTag("offline_pin_error").assertIsEnabled()
        compose.onNodeWithTag("offline_pin_admin_recovery").assertIsEnabled()
    }
}
