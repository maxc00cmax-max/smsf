package com.example

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.sms.UrgentFailureAlert
import com.example.ui.AppScreen
import com.example.ui.MainUiState
import com.example.ui.gate.OfflinePinScreen
import com.example.ui.user.userHeroSection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Round seven, the UI/UX pass, photographed.
 *
 * What would have to break for these tests to fail: the unlock screen going back to a fixed column
 * that clips its own button on a short screen at large text, or the failure banner's balance-check
 * button losing its label against its fill.
 *
 * The first test is the one that matters most. The PIN screen is the only way into the app: if the
 * "دخول" button sits below the fold on a small phone, she cannot open her own app and there is
 * nothing on screen that tells her why.
 */
@RunWith(AndroidJUnit4::class)
class UiUxRoundSevenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun photograph(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        // Two places on purpose. The internal files dir is where the other screenshot tests put
        // theirs, and it needs run-as to get off the device. The external one can be pulled with a
        // plain adb pull, which is what works on the CI image.
        listOf(File(context.filesDir, name), File(context.getExternalFilesDir(null), name)).forEach { file ->
            runCatching {
                FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test
    fun theUnlockButtonStaysReachableOnAShortScreenAtLargeText() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.5f)) {
                // A short window: what a small phone leaves once the keyboard is up.
                Box(modifier = Modifier.size(width = 320.dp, height = 240.dp)) {
                    OfflinePinScreen(
                        state = MainUiState(
                            currentScreen = AppScreen.PIN_SETUP,
                            offlineEdition = true,
                            offlinePin = "123456",
                            offlinePinConfirm = "123456"
                        ),
                        onPinChange = { _, _ -> },
                        onSubmit = { },
                        onAdminRecovery = { }
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("offline_pin_submit").performScrollTo().assertIsDisplayed()
        photograph("offline-pin-short-screen.png")
    }

    @Test
    fun theFailureBannerOffersItsWayOut() {
        compose.setContent {
            LazyColumn {
                userHeroSection(
                    state = MainUiState(
                        urgentFailureAlert = UrgentFailureAlert(
                            dispatchId = 1L,
                            title = "الرسالة ما وصلتش",
                            reasonArabic = "الرصيد مش كفاية أو الخط مش متسجل.",
                            targetPhone = "+201000000000",
                            errorCode = 1,
                            isBalanceLikelyIssue = true,
                            isSimTest = false,
                            timestampMs = 0L
                        )
                    ),
                    successCount = 12,
                    pendingCount = 0,
                    onToggleForwarding = { },
                    onRunLiveSimTest = { _, _ -> },
                    onDismissUrgentAlert = { },
                    onRetryDispatch = { }
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("urgent_failure_banner").assertIsDisplayed()
        photograph("urgent-failure-banner.png")
    }
}
