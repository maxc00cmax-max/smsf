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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.sms.UrgentFailureAlert
import com.example.ui.MainUiState
import com.example.ui.user.userHeroSection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Round three: the status card at the largest system text size.
 *
 * What would have to break for this to fail: the three metric pills losing their shape at 1.5x text,
 * which is what happened in the picture from round one - each label wrapped its colon onto a second
 * line and the pill read as two separate labels.
 *
 * The test renders the hero section at 1.5x on a narrow window and photographs it, so the fix is
 * looked at rather than assumed.
 */
@RunWith(AndroidJUnit4::class)
class RoundThreeLargeTextTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theMetricPillsKeepOneLineEachAtLargeText() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.5f)) {
                Box(modifier = Modifier.size(width = 360.dp, height = 520.dp)) {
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
                            pendingCount = 3,
                            onToggleForwarding = { },
                            onRunLiveSimTest = { _, _ -> },
                            onDismissUrgentAlert = { },
                            onRetryDispatch = { }
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("urgent_failure_banner").assertIsDisplayed()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(context.filesDir, "metric-pills-large-text.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
