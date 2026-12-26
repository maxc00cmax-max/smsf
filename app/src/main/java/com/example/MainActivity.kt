package com.example

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.sms.PermissionGatePolicy
import com.example.ui.AppScreen
import com.example.ui.MainViewModel
import com.example.ui.activation.ActivationScreen
import com.example.ui.admin.AdminDashboardScreen
import com.example.ui.admin.AdminLoginScreen
import com.example.ui.gate.OfflinePinScreen
import com.example.ui.gate.OfflineTokenScreen
import com.example.ui.gate.PermissionsGateScreen
import com.example.ui.theme.HisnSmsTheme
import com.example.ui.user.UserDashboardScreen

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var lastResumeSyncElapsedMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lastResumeSyncElapsedMs = SystemClock.elapsedRealtime()
        // Tapping the failure alert opens the rows that failed, with their reasons.
        if (intent?.getBooleanExtra(com.example.sms.FailureAlertNotifier.EXTRA_OPEN_FAILURES, false) == true) {
            viewModel.requestFailuresScreen()
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        setContent {
            HisnSmsTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val dispatches by viewModel.recentDispatches.collectAsStateWithLifecycle()
                val successCount by viewModel.successCount.collectAsStateWithLifecycle()
                val pendingCount by viewModel.pendingCount.collectAsStateWithLifecycle()

                var skipPermissionGate by rememberSaveable { mutableStateOf(false) }
                val gateRows = PermissionGatePolicy.startupRows(
                    uiState.permissions, Build.VERSION.SDK_INT, uiState.forwardingConfig
                )
                val gateOpen = !skipPermissionGate &&
                    uiState.currentScreen == AppScreen.USER_DASHBOARD &&
                    !PermissionGatePolicy.isComplete(gateRows)

                if (gateOpen) {
                    PermissionsGateScreen(
                        rows = gateRows,
                        onRecheck = viewModel::refreshSystemState,
                        onContinueAnyway = { skipPermissionGate = true }
                    )
                } else when (uiState.currentScreen) {
                    AppScreen.ACTIVATION -> ActivationScreen(
                        state = uiState,
                        onInputChange = viewModel::updateActivationInput,
                        onSubmit = viewModel::submitActivation,
                        onSaveBackendUrl = viewModel::saveCloudBackendUrl,
                        onCancelOfflineRecovery = viewModel::cancelOfflineAdminRecovery
                    )

                    AppScreen.ADMIN_LOGIN -> AdminLoginScreen(
                        state = uiState,
                        onTokenChange = viewModel::updateAdminLoginInput,
                        onServerUrlChange = viewModel::updateAdminServerUrlDraft,
                        onSaveServerUrl = viewModel::saveAdminServerUrl,
                        onSubmit = viewModel::submitAdminLogin,
                        onCancel = viewModel::cancelAdminLogin
                    )

                    AppScreen.OFFLINE_TOKEN_ENTRY -> OfflineTokenScreen(
                        state = uiState,
                        onInputChange = viewModel::updateActivationInput,
                        onSubmit = viewModel::submitOfflineToken,
                        onCancel = viewModel::cancelOfflineTokenEntry
                    )

                    AppScreen.PIN_SETUP, AppScreen.PIN_ENTRY -> OfflinePinScreen(
                        state = uiState,
                        onPinChange = viewModel::updateOfflinePin,
                        onSubmit = viewModel::submitOfflinePin,
                        onAdminRecovery = viewModel::startOfflineAdminRecovery
                    )

                    AppScreen.USER_DASHBOARD -> UserDashboardScreen(
                        state = uiState,
                        dispatches = dispatches,
                        successCount = successCount,
                        pendingCount = pendingCount,
                        onRefreshPermissions = viewModel::refreshSystemState,
                        onLoadInstalledApps = viewModel::loadInstalledApps,
                        onAnalyzeSection = viewModel::analyzeSectionInInbox,
                        onSaveAndTestSmsRule = viewModel::saveAndTestSmsRule,
                        onSaveAndTestNotificationRule = viewModel::saveAndTestNotificationRule,
                        onSaveTargetPhoneAndSim = viewModel::saveTargetPhoneAndSim,
                        onSetChannelSelection = viewModel::setChannelSelection,
                        onSetRetentionDays = viewModel::setBodyRetentionDays,
                        onDestinationCommand = viewModel::handleDestinationCommand,
                        onSetNotificationCapture = viewModel::setNotificationCaptureEnabled,
                        onSetSmsCapture = viewModel::setSmsCaptureEnabled,
                        onSetReceiveSubscriptionId = viewModel::setReceiveSubscriptionId,
                        onConnectTelegram = viewModel::connectTelegram,
                        onConnectTelegramDirect = viewModel::connectTelegramDirect,
                        onTestTelegram = viewModel::testTelegramChannelNow,
                        onSendHealthReportToBots = viewModel::sendHealthReportToBotsNow,
                        onRunFullDiagnostic = viewModel::runFullDiagnosticAndRecover,
                        onRunSelfTest = viewModel::runSelfTest,
                        onFailuresShown = viewModel::failuresScreenShown,
                        onResendUndelivered = viewModel::resendUndeliveredInOrder,
                        onToggleForwarding = viewModel::toggleForwardingService,
                        onRunLiveSimTest = viewModel::runLiveSimTest,
                        onDismissUrgentAlert = viewModel::dismissUrgentAlert,
                        onDismissSettingsDiagnostic = viewModel::clearSettingsDiagnostic,
                        onRetryDispatch = viewModel::retryDispatch,
                        onClearHistory = viewModel::clearDispatchHistory,
                        onClearMissed = viewModel::clearMissedInbound,
                        onRequeueNotDelivered = viewModel::requeueNotDelivered,
                        onEndSession = viewModel::logoutAndReturnToGate,
                        onReturnToAdmin = viewModel::returnToAdminFromUserPreview,
                        onLockApp = { viewModel.lockApp() },
                        onStartOfflineTokenEntry = viewModel::startOfflineTokenEntry,
                        onStartAdminLogin = viewModel::startAdminLogin,
                        onBannerShown = viewModel::clearBanner
                    )

                    AppScreen.ADMIN_DASHBOARD -> AdminDashboardScreen(
                        state = uiState,
                        onGenerateToken = viewModel::generateTokenAsAdmin,
                        onAttachTelegramBot = viewModel::attachTelegramBotAsAdmin,
                        onCaptureTelegramChat = viewModel::captureTelegramChatForGeneratedToken,
                        onVerifyTelegramBot = viewModel::verifyTelegramForGeneratedToken,
                        onInspectToken = viewModel::inspectTokenAsAdmin,
                        onRefreshServerLicenses = viewModel::refreshServerLicensesAsAdmin,
                        onSetServerLicenseStatus = viewModel::setServerLicenseStatusAsAdmin,
                        onAttachBotToLicense = viewModel::attachTelegramBotToLicenseAsAdmin,
                        onLoadMoreServerLicenses = viewModel::loadMoreServerLicensesAsAdmin,
                        onSaveSupportConfig = viewModel::saveSupportConfigAsAdmin,
                        onToggleScreenProtection = viewModel::setScreenCaptureProtection,
                        onRefreshAudit = viewModel::refreshSystemState,
                        onResetClockAnchor = viewModel::resetClockAnchorAsAdmin,
                        onOpenUserPreview = viewModel::navigateToUserPreviewFromAdmin,
                        onLogout = viewModel::lockAndLogout,
                        onBannerShown = viewModel::clearBanner
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val now = SystemClock.elapsedRealtime()
        if (now - lastResumeSyncElapsedMs < RESUME_DEDUPE_MS) return
        lastResumeSyncElapsedMs = now
        viewModel.refreshSystemState()
        viewModel.syncSupportAndLicenseWithServer()
    }

    private companion object {
        const val RESUME_DEDUPE_MS = 1_500L
    }
}
