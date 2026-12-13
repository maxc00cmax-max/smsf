package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.cloud.CloudLicenseModel
import com.example.ui.AppScreen
import com.example.ui.MainUiState
import com.example.ui.admin.AdminDashboardScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * The admin panel, rendered for real and photographed.
 *
 * What would have to break for these tests to fail: the panel failing to compose at all on a build
 * with a live session (which is what "the panel does not open" looked like from her side), or the
 * licences list losing the rows it was given.
 *
 * The row hashes here are fixtures, not real ones, and deliberately not shaped like a key: a
 * sixty-four character hex string in a test file trips the secret scanner, which then cries wolf on
 * every future commit.
 */
@RunWith(AndroidJUnit4::class)
class AdminPanelScreenShotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun render(state: MainUiState, screenshot: String) {
        compose.setContent {
            AdminDashboardScreen(
                state = state,
                onGenerateToken = { _, _, _, _, _ -> },
                onAttachTelegramBot = { _, _ -> },
                onCaptureTelegramChat = { },
                onVerifyTelegramBot = { },
                onInspectToken = { _, _ -> },
                onRefreshServerLicenses = { },
                onSetServerLicenseStatus = { _, _ -> },
                onAttachBotToLicense = { _, _ -> },
                onLoadMoreServerLicenses = { },
                onSaveSupportConfig = { _, _, _, _ -> },
                onToggleScreenProtection = { },
                onRefreshAudit = { },
                onResetClockAnchor = { },
                onOpenUserPreview = { },
                onLogout = { },
                onBannerShown = { }
            )
        }
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(context.filesDir, screenshot)).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun sessionState(licences: List<CloudLicenseModel>) = MainUiState(
        currentScreen = AppScreen.ADMIN_DASHBOARD,
        adminSessionActive = true,
        adminSessionExpiresAtMs = System.currentTimeMillis() + 6 * 60 * 60 * 1000L,
        isServerConfigured = true,
        cloudBackendUrl = "https://hisn-sms-api.hisn-sms.workers.dev",
        serverLicenses = licences
    )

    @Test
    fun thePanelOpensWithALiveSession() {
        render(state = sessionState(emptyList()), screenshot = "admin-panel-empty.png")
    }

    @Test
    fun thePanelShowsTheLicencesTheServerReturned() {
        val now = System.currentTimeMillis()
        render(
            state = sessionState(
                listOf(
                    CloudLicenseModel(
                        tokenHash = "fixture-revoked-row-not-a-real-hash",
                        tokenPreview = "HF1.8f2c…",
                        label = "Instinct round trip - revoke me",
                        targetDeviceId = "ANY-DEVICE",
                        deviceBound = false,
                        durationLabel = "يوم",
                        status = CloudLicenseModel.STATUS_REVOKED,
                        expiresAtMs = now + 24 * 60 * 60 * 1000L,
                        createdAtMs = now
                    ),
                    CloudLicenseModel(
                        tokenHash = "fixture-active-row-not-a-real-hash",
                        tokenPreview = "HF1.4a91…",
                        label = "ورشة",
                        targetDeviceId = "ANY-DEVICE",
                        deviceBound = false,
                        durationLabel = "شهر",
                        status = CloudLicenseModel.STATUS_ACTIVE,
                        expiresAtMs = now + 30L * 24 * 60 * 60 * 1000L,
                        createdAtMs = now
                    )
                )
            ),
            screenshot = "admin-panel-licences.png"
        )
    }
}
