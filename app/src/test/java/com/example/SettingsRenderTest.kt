package com.example

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import com.example.data.ForwardingConfig
import com.example.sms.PermissionsSnapshot
import com.example.ui.AppScreen
import com.example.ui.MainUiState
import com.example.ui.theme.HisnSmsTheme
import com.example.ui.user.userSettingsSections
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-w411dp-h891dp-xxhdpi")
class SettingsRenderTest {

    private fun capture(name: String, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val view = ComposeView(activity)
        activity.setContentView(view)
        view.setContent {
            HisnSmsTheme {
                Surface(modifier = Modifier.fillMaxSize()) { content() }
            }
        }
        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idle()
            view.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, w, h)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File("/tmp/w/renders").apply { mkdirs() }.resolve(name)
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun sections(state: MainUiState) {
        LazyColumn {
            userSettingsSections(
                state = state,
                onRefreshPermissions = {},
                onLoadInstalledApps = {},
                onAnalyzeSection = { _, _ -> },
                onSaveAndTestSmsRule = { _, _, _, _, _ -> },
                onSetReceiveSubscriptionId = { _ -> },
                onSaveAndTestNotificationRule = { _ -> },
                onSaveTargetPhoneAndSim = { _, _, _ -> },
                onSetChannelSelection = { _ -> },
                onSetRetentionDays = { _ -> },
                onDestinationCommand = { _ -> },
                onConnectTelegram = { _ -> },
                onConnectTelegramDirect = { _, _ -> },
                onTestTelegram = {},
                onRunLiveSimTest = { _, _ -> },
                onDismissDiagnostic = {},
                onEndSession = {}
            )
        }
    }

    @Test
    fun settingsWithPartialPermissions() {
        val state = MainUiState(
            currentScreen = AppScreen.USER_DASHBOARD,
            permissions = PermissionsSnapshot(
                readSms = true,
                receiveSms = true,
                sendSms = true,
                readPhoneState = true,
                postNotifications = false,
                notificationAccessGranted = false,
                batteryOptimizationIgnored = false,
                autoRevokeWhitelisted = true
            ),
            forwardingConfig = ForwardingConfig(
                smsForwardingEnabled = true,
                sectionName = "بنك",
                smsRuleVerified = true,
                verifiedSectionMatchesCount = 12,
                targetPhoneNumber = "+201012345678",
                targetVerified = true,
                isForwardingEnabled = true
            )
        )
        capture("settings-permissions-partial.png") { sections(state) }
    }

    @Test
    fun settingsWithAllPermissions() {
        val state = MainUiState(
            currentScreen = AppScreen.USER_DASHBOARD,
            permissions = PermissionsSnapshot(
                readSms = true,
                receiveSms = true,
                sendSms = true,
                readPhoneState = true,
                postNotifications = true,
                notificationAccessGranted = true,
                batteryOptimizationIgnored = true,
                autoRevokeWhitelisted = true
            ),
            forwardingConfig = ForwardingConfig(
                smsForwardingEnabled = true,
                sectionName = "بنك",
                smsRuleVerified = true,
                verifiedSectionMatchesCount = 12,
                targetPhoneNumber = "+201012345678",
                targetVerified = true,
                isForwardingEnabled = true
            )
        )
        capture("settings-permissions-all.png") { sections(state) }
    }
}
