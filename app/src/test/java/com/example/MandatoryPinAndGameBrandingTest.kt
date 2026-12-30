package com.example

import android.app.Application
import android.app.Notification
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChannelSelection
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationCapturePolicy
import com.example.data.NotificationFormatMode
import com.example.data.channel.TelegramDirectConnector
import com.example.security.OfflineEditionStore
import com.example.sms.AppHealthReporter
import com.example.sms.BotPoolCoordinator
import com.example.sms.BotRoutingPolicy
import com.example.sms.NotificationMessageExtractor
import com.example.sms.StuckQueueAlert
import com.example.ui.AppScreen
import com.example.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MandatoryPinAndGameBrandingTest {

    private lateinit var app: HisnApplication

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>() as HisnApplication
        app.vault.remove("offline_pin_hash")
        app.vault.remove("offline_edition_active")
        app.vault.remove("offline_expires_at_ms")
        app.vault.remove("pin_wrong_attempts")
        app.vault.remove("pin_locked_until_ms")
        app.vault.flushWrites()
    }

    private fun drainMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun drainPin(vm: MainViewModel) {
        drainMain()
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.offlinePinBusy && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            drainMain()
        }
        drainMain()
    }

    @Test
    fun `branding resources and alert builders identify app as game`() {
        assertEquals("game", app.getString(R.string.app_name))
        assertTrue(app.getString(R.string.service_notification_title).contains("game"))
        assertTrue(app.getString(R.string.notif_listener_label).contains("game"))
        assertTrue(app.getString(R.string.notif_accessibility_label).contains("game"))
        assertTrue(TelegramDirectConnector.TEST_MESSAGE.contains("game"))
        assertTrue(AppHealthReporter.buildServiceStateMessage(true).contains("game"))
        assertTrue(BotPoolCoordinator.buildFailureAlertText("Bot", "err").contains("game"))
        assertTrue(StuckQueueAlert.Report(2, "net", 120_000L).textArabic().contains("game"))
    }

    @Test
    fun `fresh install requires in-app PIN creation and cannot bypass lock`() {
        val vm = MainViewModel(app)
        drainMain()

        assertEquals(AppScreen.PIN_SETUP, vm.uiState.value.currentScreen)
        assertFalse(vm.uiState.value.offlinePinVerified)

        // Mismatched confirmation must stay on PIN_SETUP
        vm.updateOfflinePin("123456", confirming = false)
        vm.updateOfflinePin("654321", confirming = true)
        vm.submitOfflinePin()
        drainPin(vm)
        assertEquals(AppScreen.PIN_SETUP, vm.uiState.value.currentScreen)
        assertFalse(vm.uiState.value.offlinePinVerified)

        // Matching 6-digit PIN unlocks straight to USER_DASHBOARD (never OFFLINE_TOKEN_ENTRY)
        vm.updateOfflinePin("135792", confirming = false)
        vm.updateOfflinePin("135792", confirming = true)
        vm.submitOfflinePin()
        drainPin(vm)
        assertEquals(AppScreen.USER_DASHBOARD, vm.uiState.value.currentScreen)
        assertTrue(vm.uiState.value.offlinePinVerified)
        assertTrue(OfflineEditionStore(app.vault).hasPin())

        // Locking returns to PIN_ENTRY and refuses wrong PIN before accepting the right PIN
        vm.lockApp()
        drainMain()
        assertEquals(AppScreen.PIN_ENTRY, vm.uiState.value.currentScreen)
        assertFalse(vm.uiState.value.offlinePinVerified)

        vm.updateOfflinePin("000000", confirming = false)
        vm.submitOfflinePin()
        drainPin(vm)
        assertEquals(AppScreen.PIN_ENTRY, vm.uiState.value.currentScreen)
        assertFalse(vm.uiState.value.offlinePinVerified)

        vm.updateOfflinePin("135792", confirming = false)
        vm.submitOfflinePin()
        drainPin(vm)
        assertEquals(AppScreen.USER_DASHBOARD, vm.uiState.value.currentScreen)
        assertTrue(vm.uiState.value.offlinePinVerified)
    }

    @Test
    fun `changeOfflinePin validates current PIN and updates stored PIN`() {
        val vm = MainViewModel(app)
        drainMain()
        vm.updateOfflinePin("246810", confirming = false)
        vm.updateOfflinePin("246810", confirming = true)
        vm.submitOfflinePin()
        drainPin(vm)

        var wrongCurrentOk: Boolean? = null
        vm.changeOfflinePin("999999", "112233", "112233") { ok, _ -> wrongCurrentOk = ok }
        val deadline1 = System.currentTimeMillis() + 3000L
        while (wrongCurrentOk == null && System.currentTimeMillis() < deadline1) {
            Thread.sleep(25)
            drainMain()
        }
        assertEquals(false, wrongCurrentOk)

        var changedOk: Boolean? = null
        vm.changeOfflinePin("246810", "112233", "112233") { ok, _ -> changedOk = ok }
        val deadline2 = System.currentTimeMillis() + 3000L
        while (changedOk == null && System.currentTimeMillis() < deadline2) {
            Thread.sleep(25)
            drainMain()
        }
        assertEquals(true, changedOk)

        vm.lockApp()
        drainMain()
        assertEquals(AppScreen.PIN_ENTRY, vm.uiState.value.currentScreen)

        // Old PIN no longer works; new PIN unlocks
        vm.updateOfflinePin("246810", confirming = false)
        vm.submitOfflinePin()
        drainPin(vm)
        assertEquals(AppScreen.PIN_ENTRY, vm.uiState.value.currentScreen)

        vm.updateOfflinePin("112233", confirming = false)
        vm.submitOfflinePin()
        drainPin(vm)
        assertEquals(AppScreen.USER_DASHBOARD, vm.uiState.value.currentScreen)
    }

    @Test
    fun `standalone 10 wrong PIN attempts activates recoverable cooldown instead of admin-token dead end`() {
        val vm = MainViewModel(app)
        drainMain()
        vm.updateOfflinePin("555555", confirming = false)
        vm.updateOfflinePin("555555", confirming = true)
        vm.submitOfflinePin()
        drainPin(vm)
        vm.lockApp()
        drainMain()

        for (i in 1..10) {
            // Reset lock timestamp between iterations inside test so we reach attempt 10
            val cur = app.securityRepository.pinLockoutState()
            if (cur.lockedUntilMs > System.currentTimeMillis()) {
                app.securityRepository.savePinLockoutState(cur.copy(lockedUntilMs = 0L))
            }
            vm.updateOfflinePin("111111", confirming = false)
            vm.submitOfflinePin()
            drainPin(vm)
        }

        assertFalse(vm.uiState.value.offlineNeedsAdmin)
        assertTrue(vm.uiState.value.offlinePinLockedSeconds > 0L)
        assertEquals(AppScreen.PIN_ENTRY, vm.uiState.value.currentScreen)
    }

    @Test
    fun `per-bot notification rules obey custom packages, keywords, and regex patterns`() {
        val bankBot = DispatchDestination.telegram("123:abc", "111", "Bank").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.bank.app"),
            notificationPatternFilter = "regex:رمز\\s+التحقق\\s+\\d{4,6}"
        )
        val walletBot = DispatchDestination.telegram("456:def", "222", "Wallet").copy(
            acceptSms = false,
            acceptNotifications = true,
            notificationPackageFilter = setOf("com.wallet.app"),
            notificationPatternFilter = "استلام | تحويل"
        )
        val cfg = ForwardingConfig(
            notificationForwardingEnabled = true,
            notificationRuleVerified = true,
            notificationCaptureAll = false,
            channelSelection = ChannelSelection.TELEGRAM_ONLY,
            hasDestinationStore = true,
            destinations = listOf(bankBot, walletBot)
        )

        assertTrue(
            BotRoutingPolicy.allowsNotification(
                bankBot, cfg, "com.bank.app", "تنبيه", "رمز التحقق 482910"
            )
        )
        assertFalse(
            BotRoutingPolicy.allowsNotification(
                bankBot, cfg, "com.bank.app", "إعلان", "عرض خاص اليوم"
            )
        )
        assertFalse(
            BotRoutingPolicy.allowsNotification(
                walletBot, cfg, "com.bank.app", "تنبيه", "تم استلام 500"
            )
        )
        assertTrue(
            BotRoutingPolicy.allowsNotification(
                walletBot, cfg, "com.wallet.app", "محفظة", "تم تحويل 200 جنيه"
            )
        )

        val effective = BotRoutingPolicy.effectiveAllowedPackages(cfg, cfg.destinations)
        assertTrue(effective.containsAll(listOf("com.bank.app", "com.wallet.app")))
        val policy = NotificationCapturePolicy.Snapshot(
            enabled = cfg.notificationForwardingEnabled,
            packages = effective,
            captureAll = cfg.notificationCaptureAll,
            captureOngoing = cfg.notificationCaptureOngoing
        )
        assertTrue(policy.allows("com.bank.app"))
        assertTrue(policy.allows("com.wallet.app"))
        assertFalse(policy.allows("com.random.other"))
    }

    @Test
    fun `deep extraction guards against cyclical WearableExtender pages`() {
        val pageA = Notification.Builder(app, "ch").setContentTitle("T").build()
        val pageB = Notification.Builder(app, "ch").setContentTitle("T2").build()
        val extracted = NotificationMessageExtractor.extractBodyDeep(pageA, app, app.packageName, depth = 4)
        assertEquals("", extracted)
        // Normal extras still extract cleanly at depth 0
        val normal = Notification.Builder(app, "ch")
            .setContentTitle("تنبيه")
            .setContentText("وصل إيداع 1500")
            .build()
        assertEquals("وصل إيداع 1500", NotificationMessageExtractor.extractBodyDeep(normal, app, app.packageName))
        assertEquals("", NotificationMessageExtractor.extractBodyDeep(pageB, app, app.packageName, depth = 5))
    }
}
