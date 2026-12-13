package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.MainUiState
import com.example.ui.admin.AdminLoginScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * The admin login screen, rendered for real and photographed.
 *
 * What would have to break for these tests to fail: the token field or the login button disappearing
 * from the only door into the admin panel on the ungated build, the button being usable with nothing
 * pasted, or the server address losing its own field and button, which is how a build with no baked
 * address is pointed at the backend.
 */
@RunWith(AndroidJUnit4::class)
class AdminLoginScreenShotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun render(state: MainUiState, screenshot: String) {
        compose.setContent {
            AdminLoginScreen(
                state = state,
                onTokenChange = { },
                onServerUrlChange = { },
                onSaveServerUrl = { },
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
    fun theLoginAsksForTheTokenAndWaitsForOne() {
        render(
            state = MainUiState(cloudBackendUrl = "https://hisn-sms-api.hisn-sms.workers.dev"),
            screenshot = "admin-login-empty.png"
        )
        compose.onNodeWithTag("admin_token_input").assertIsEnabled()
        compose.onNodeWithTag("admin_token_submit").assertIsNotEnabled()
        compose.onNodeWithTag("admin_server_url_input").assertIsEnabled()
    }

    @Test
    fun theLoginOpensOnceTheTokenIsPasted() {
        render(
            state = MainUiState(
                cloudBackendUrl = "https://hisn-sms-api.hisn-sms.workers.dev",
                adminLoginInput = "abcd-1234-admin-token",
                adminServerUrlDraft = "https://hisn-sms-api.hisn-sms.workers.dev"
            ),
            screenshot = "admin-login-filled.png"
        )
        compose.onNodeWithTag("admin_token_submit").assertIsEnabled()
        compose.onNodeWithTag("admin_server_url_save").assertIsEnabled()
        compose.onNodeWithTag("admin_login_cancel").assertIsEnabled()
    }

    /**
     * A fresh install of the pilot build: the baked address already counts as saved, so the green
     * line says so and the red "no saved server" line is not on the screen at all. The picture is
     * what she judges by, so it has to be the state the app actually computes on first launch, not
     * a hand-built state with nothing configured.
     */
    @Test
    fun aFreshInstallOfThePilotBuildShowsOnlyTheTokenAndTheButton() {
        render(
            state = MainUiState(
                cloudBackendUrl = "https://hisn-sms-api.hisn-sms.workers.dev",
                isServerConfigured = true,
                adminServerFieldVisible = false
            ),
            screenshot = "admin-login-fresh-install.png"
        )
        // The address is baked into this build, so there is nothing here for her to do with it.
        compose.onNodeWithTag("admin_token_input").assertExists()
        compose.onNodeWithTag("admin_token_submit").assertIsNotEnabled()
        compose.onNodeWithTag("admin_server_url_input").assertDoesNotExist()
        compose.onNodeWithTag("admin_server_url_save").assertDoesNotExist()
        compose.onNodeWithText("مفيش رابط سيرفر محفوظ على الجهاز ده").assertDoesNotExist()
    }

    @Test
    fun aBuildWithNoBakedAddressKeepsTheField() {
        render(
            state = MainUiState(isServerConfigured = false, adminServerFieldVisible = true),
            screenshot = "admin-login-no-server.png"
        )
        compose.onNodeWithTag("admin_server_url_input").assertExists()
        compose.onNodeWithTag("admin_server_url_save").assertExists()
        compose.onNodeWithText("مفيش رابط سيرفر محفوظ على الجهاز ده").assertExists()
    }

    @Test
    fun aBuildWithNoAddressSaysSo() {
        render(state = MainUiState(), screenshot = "admin-login-no-server-empty.png")
        compose.onNodeWithTag("admin_server_url_save").assertIsNotEnabled()
        compose.onNodeWithTag("admin_token_submit").assertIsNotEnabled()
    }
}
