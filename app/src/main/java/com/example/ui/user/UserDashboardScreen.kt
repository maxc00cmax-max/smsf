package com.example.ui.user

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.AdminEntryPolicy
import com.example.data.ChannelSelection
import com.example.data.LicenseSessionState
import com.example.data.NotificationRuleDraft
import com.example.data.OfflineLaunchGate
import com.example.data.DispatchStatusLabel
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchEntity
import com.example.sms.AppReadinessEvaluator
import com.example.sms.AppReadinessInput
import com.example.sms.PermissionsHelper
import com.example.ui.FormatUtils
import com.example.ui.MainUiState
import com.example.ui.components.TelegramSupportCard
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun UserDashboardScreen(
    state: MainUiState,
    dispatches: List<SmsDispatchEntity>,
    successCount: Int,
    pendingCount: Int,
    onRefreshPermissions: () -> Unit,
    onLoadInstalledApps: () -> Unit,
    onAnalyzeSection: (String, SectionMatchMode) -> Unit,
    onSaveAndTestSmsRule: (Boolean, String, SectionMatchMode, String, String) -> Unit,
    onSaveAndTestNotificationRule: (NotificationRuleDraft) -> Unit,
    onSaveTargetPhoneAndSim: (String, Int, Boolean) -> Unit,
    onSetChannelSelection: (ChannelSelection) -> Unit,
    onSetRetentionDays: (Int) -> Unit,
    onDestinationCommand: (DestinationCommand) -> Unit,
    onSetNotificationCapture: (Boolean) -> Unit,
    onSetSmsCapture: (Boolean) -> Unit,
    onSetReceiveSubscriptionId: (Int) -> Unit,
    onConnectTelegram: (String?) -> Unit,
    onConnectTelegramDirect: (String, String) -> Unit,
    onTestTelegram: () -> Unit,
    onSendHealthReportToBots: () -> Unit = {},
    onRunFullDiagnostic: () -> Unit = onRefreshPermissions,
    onRunSelfTest: () -> Unit = onRunFullDiagnostic,
    onFailuresShown: () -> Unit = {},
    onResendUndelivered: () -> Unit = {},
    onToggleForwarding: (Boolean) -> Unit,
    onRunLiveSimTest: (String?, Int?) -> Unit,
    onDismissUrgentAlert: () -> Unit,
    onDismissSettingsDiagnostic: () -> Unit,
    onRetryDispatch: (Long) -> Unit,
    onClearHistory: () -> Unit,
    onClearMissed: () -> Unit,
    onRequeueNotDelivered: () -> Unit,
    onEndSession: () -> Unit,
    onReturnToAdmin: () -> Unit,
    onLockApp: () -> Unit,
    onChangePin: (String, String, String, (Boolean, String) -> Unit) -> Unit = { _, _, _, cb -> cb(false, "غير متاح") },
    onStartOfflineTokenEntry: () -> Unit,
    onStartAdminLogin: () -> Unit,
    onBannerShown: () -> Unit,
    onDismissGlobalScopePrompt: () -> Unit = {},
    onAddGeneralBotForGlobalScope: (String, String, String, Boolean) -> Unit = { _, _, _, _ -> }
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { onRefreshPermissions() }
    var logFilterIdx by remember { mutableIntStateOf(0) }
    var showAllLogs by remember { mutableStateOf(false) }
    var activeSettingsPage by rememberSaveable { mutableStateOf(SettingsSubPage.HUB) }

    if (state.adminSessionActive && activeSettingsPage == SettingsSubPage.HUB) {
        BackHandler { onReturnToAdmin() }
    }

    LaunchedEffect(state.statusBannerMessage) {
        val msg = state.statusBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onBannerShown()
        }
    }

    val scopePrompt = state.globalScopeBotPrompt
    if (scopePrompt != null) {
        GlobalScopeBotPromptDialog(
            prompt = scopePrompt,
            onDismiss = onDismissGlobalScopePrompt,
            onConfirmAddBot = onAddGeneralBotForGlobalScope
        )
    }

    if (activeSettingsPage != SettingsSubPage.HUB) {
        UserSettingsSubPageScreen(
            page = activeSettingsPage,
            state = state,
            snackbarHostState = snackbarHostState,
            onBack = { activeSettingsPage = SettingsSubPage.HUB },
            onRefreshPermissions = onRefreshPermissions,
            onLoadInstalledApps = onLoadInstalledApps,
            onAnalyzeSection = onAnalyzeSection,
            onSaveAndTestSmsRule = onSaveAndTestSmsRule,
            onSetReceiveSubscriptionId = onSetReceiveSubscriptionId,
            onSaveAndTestNotificationRule = onSaveAndTestNotificationRule,
            onSaveTargetPhoneAndSim = onSaveTargetPhoneAndSim,
            onSetChannelSelection = onSetChannelSelection,
            onSetRetentionDays = onSetRetentionDays,
            onDestinationCommand = onDestinationCommand,
            onConnectTelegram = onConnectTelegram,
            onConnectTelegramDirect = onConnectTelegramDirect,
            onTestTelegram = onTestTelegram,
            onSendHealthReportToBots = onSendHealthReportToBots,
            onRunLiveSimTest = onRunLiveSimTest,
            onDismissDiagnostic = onDismissSettingsDiagnostic,
            onEndSession = onEndSession,
            onLockApp = onLockApp,
            onChangePin = onChangePin,
            onSwitchPage = { activeSettingsPage = it }
        )
        return
    }

    Scaffold(
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .align(Alignment.TopCenter)
            ) {
                val activeLic = state.licenseState as? LicenseSessionState.ActiveUser
                Surface(
                    color = ObsidianSurface,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = EmeraldContainer,
                                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Shield, null, tint = EmeraldBright, modifier = Modifier.size(15.dp))
                                }
                            }
                            Column {
                                Text(
                                    stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary
                                )
                                if (activeLic != null) {
                                    Text(
                                        text = FormatUtils.formatRemainingTime(activeLic.expiresAtMs),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = EmeraldBright
                                    )
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.adminSessionActive) {
                                TextButton(
                                    onClick = onReturnToAdmin,
                                    modifier = Modifier.testTag("return_to_admin_button")
                                ) {
                                    Text(stringResource(R.string.admin_badge), color = AmberAccent, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            IconButton(
                                onClick = onRefreshPermissions,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("refresh_state_button")
                            ) {
                                Icon(Icons.Filled.Refresh, stringResource(R.string.action_refresh), tint = TextSecondary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = onLockApp,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("lock_app_button")
                            ) {
                                Icon(
                                    Icons.Filled.Lock,
                                    stringResource(R.string.action_lock),
                                    tint = EmeraldBright,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                val readinessReport = remember(state) {
                    AppReadinessEvaluator.evaluate(
                        AppReadinessInput(
                            config = state.forwardingConfig,
                            permissions = state.permissions,
                            listenerConnected = state.listenerConnected,
                            serviceRunning = state.serviceRunning,
                            internetAvailable = state.internetAvailable,
                            licenseActive = state.licenseState is LicenseSessionState.ActiveUser,
                            offlineEdition = state.offlineEdition,
                            offlineExpiresAtMs = state.offlineExpiresAtMs,
                            securityAudit = state.securityAudit,
                            queuedCount = state.queuedCount,
                            droppedCount = state.notDeliveredCount,
                            lastDispatchError = state.lastDispatchError,
                            nowMs = System.currentTimeMillis(),
                            evidence = state.evidence
                        )
                    )
                }

                if (state.openFailuresRequested) {
                    val failed = dispatches.filter {
                        it.status == com.example.data.DispatchStatus.FAILED ||
                            it.status == com.example.data.DispatchStatus.SENT_UNCONFIRMED ||
                            it.status == com.example.data.DispatchStatus.RETRY_SCHEDULED ||
                            it.status == com.example.data.DispatchStatus.DEFERRED
                    }
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = onFailuresShown,
                        confirmButton = {
                            Row {
                                if (failed.isNotEmpty()) {
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            onResendUndelivered()
                                            onFailuresShown()
                                        },
                                        modifier = Modifier.testTag("resend_undelivered_button")
                                    ) {
                                        Text("ابعت الكل بالترتيب", color = EmeraldBright)
                                    }
                                }
                                androidx.compose.material3.TextButton(onClick = onFailuresShown) {
                                    Text("تم", color = EmeraldBright)
                                }
                            }
                        },
                        title = { Text(com.example.sms.FailureAlertNotifier.titleArabic(failed.size)) },
                        text = {
                            Column {
                                if (failed.isEmpty()) {
                                    Text("مفيش رسائل فاشلة الآن — التنبيه كان عن رسالة اتعالجت.")
                                } else {
                                    val groups = com.example.sms.FailureGrouping.group(
                                        failed.take(40).map {
                                            it.status to (it.errorReason ?: "بدون سبب مسجل")
                                        }
                                    )
                                    groups.take(10).forEach { group ->
                                        Text(
                                            text = com.example.sms.FailureGrouping.line(group),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CrimsonAlert
                                        )
                                    }
                                    if (failed.any { it.status == com.example.data.DispatchStatus.SENT_UNCONFIRMED }) {
                                        Text(
                                            text = "رسالة «تعذر تأكيد الإرسال» قد تكون وصلت — " +
                                                "راجع المحادثة، ولو مش موجودة اضغط إعادة المحاولة من سجل الرسائل.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) {
                    if (AdminEntryPolicy.entryVisible(BuildConfig.LICENSE_GATE_ENABLED)) {
                        item {
                            adminEntryCard(onStart = onStartAdminLogin)
                        }
                    }

                    if (OfflineLaunchGate.offlineTokenEntryVisible(
                            licenseGateEnabled = BuildConfig.LICENSE_GATE_ENABLED,
                            offlineEdition = state.offlineEdition,
                            renewalDue = state.offlineRenewalDue
                        )
                    ) {
                        item {
                            offlineTokenEntryCard(
                                renewal = state.offlineRenewalDue,
                                onStart = onStartOfflineTokenEntry
                            )
                        }
                    }

                    userHeroSection(
                        state = state,
                        successCount = successCount,
                        pendingCount = pendingCount,
                        onToggleForwarding = onToggleForwarding,
                        onRunLiveSimTest = onRunLiveSimTest,
                        onDismissUrgentAlert = onDismissUrgentAlert,
                        onRetryDispatch = onRetryDispatch,
                        readinessPercent = readinessReport.readinessPercent
                    )

                    item(key = "readiness_diagnostic") {
                        ReadinessDiagnosticCard(
                            report = readinessReport,
                            isRunningDiagnostic = state.isRunningDiagnostic,
                            onRunFullDiagnostic = onRunFullDiagnostic,
                            onToggleForwarding = onToggleForwarding,
                            onOpenPage = { activeSettingsPage = it },
                            onRequestPermissions = { perms -> permissionLauncher.launch(perms) },
                            onRequeueNotDelivered = onRequeueNotDelivered,
                            onRefreshPermissions = onRefreshPermissions,
                            onRunSelfTest = onRunSelfTest
                        )
                    }

                    item(key = "evidence_status") {
                        EvidenceStatusCard(
                            capture = readinessReport.captureProof,
                            delivery = readinessReport.deliveryProof,
                            queue = readinessReport.queueProof,
                            isRunningSelfTest = state.isRunningSelfTest,
                            lastReport = state.selfTestReport,
                            onRunSelfTest = onRunSelfTest
                        )
                    }

                    item(key = "capability_overview") {
                        CapabilityOverviewCard(
                            states = capabilityStates(state, dispatches, readinessReport),
                            settingsLocked = state.settingsFrozen && !state.adminSessionActive,
                            onToggle = { capability, enabled ->
                                val selection = state.forwardingConfig.channelSelection
                                when (capability) {
                                    Capability.NOTIFICATIONS -> onSetNotificationCapture(enabled)
                                    Capability.SMS_INBOX -> onSetSmsCapture(enabled)
                                    Capability.TELEGRAM -> {
                                        if (!enabled && !selection.usesSms) {
                                            // Do not silently turn SMS delivery ON when disabling Telegram.
                                            onToggleForwarding(false)
                                        } else {
                                            onSetChannelSelection(
                                                channelSelectionWith(telegram = enabled, sms = selection.usesSms)
                                            )
                                        }
                                    }
                                    Capability.SMS_DELIVERY -> {
                                        if (!enabled && !selection.usesTelegram) {
                                            onToggleForwarding(false)
                                        } else {
                                            onSetChannelSelection(
                                                channelSelectionWith(telegram = selection.usesTelegram, sms = enabled)
                                            )
                                        }
                                    }
                                }
                            },
                            onFix = { capability ->
                                val perms = state.permissions
                                val config = state.forwardingConfig
                                when (capability) {
                                    Capability.NOTIFICATIONS -> when {
                                        !perms.notificationAccessGranted -> PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildNotificationListenerDetailIntent(context),
                                            notificationListFallback = true
                                        )
                                        !state.listenerConnected -> onRunFullDiagnostic()
                                        !config.hasNotificationScope || !config.notificationRuleVerified -> {
                                            activeSettingsPage = SettingsSubPage.NOTIFICATION_TARGET
                                        }
                                        !config.isForwardingEnabled -> onToggleForwarding(true)
                                        !config.isDestinationReady -> activeSettingsPage = SettingsSubPage.DESTINATIONS
                                        else -> PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildAppDetailsSettingsIntent(context)
                                        )
                                    }
                                    Capability.SMS_INBOX -> {
                                        val missing = buildList {
                                            if (!perms.receiveSms) add(Manifest.permission.RECEIVE_SMS)
                                            if (!perms.readSms) add(Manifest.permission.READ_SMS)
                                        }
                                        when {
                                            missing.isNotEmpty() -> permissionLauncher.launch(missing.toTypedArray())
                                            !config.hasSmsTargetScope || !config.smsRuleVerified -> {
                                                activeSettingsPage = SettingsSubPage.SMS_SOURCE
                                            }
                                            !config.isForwardingEnabled -> onToggleForwarding(true)
                                            !config.isDestinationReady -> activeSettingsPage = SettingsSubPage.DESTINATIONS
                                            else -> PermissionsHelper.openSettingsWithFallback(
                                                context,
                                                PermissionsHelper.buildAppDetailsSettingsIntent(context)
                                            )
                                        }
                                    }
                                    Capability.SMS_DELIVERY -> when {
                                        !perms.sendSms -> permissionLauncher.launch(arrayOf(Manifest.permission.SEND_SMS))
                                        !config.isSmsTargetReady || !config.hasActiveSmsDestination -> {
                                            activeSettingsPage = SettingsSubPage.DESTINATIONS
                                        }
                                        !config.isForwardingEnabled -> onToggleForwarding(true)
                                        !config.isDestinationReady -> activeSettingsPage = SettingsSubPage.DESTINATIONS
                                        else -> PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildAppDetailsSettingsIntent(context)
                                        )
                                    }
                                    Capability.TELEGRAM -> when {
                                        !state.telegramConnected || !config.hasActiveTelegramBotRoute -> {
                                            activeSettingsPage = SettingsSubPage.DESTINATIONS
                                        }
                                        !state.internetAvailable -> PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            Intent(Settings.ACTION_WIRELESS_SETTINGS)
                                        )
                                        !perms.backgroundDataAllowed -> PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            com.example.sms.BackgroundImmunityHelper.buildBackgroundDataWhitelistIntent(context)
                                        )
                                        !config.isForwardingEnabled -> onToggleForwarding(true)
                                        !state.serviceRunning -> onRunFullDiagnostic()
                                        else -> activeSettingsPage = SettingsSubPage.DESTINATIONS
                                    }
                                }
                            }
                        )
                    }

                    val diag = state.settingsDiagnostic
                    if (diag != null) {
                        item(key = "dashboard_diag") {
                            SettingsDiagnosticBanner(
                                diagnostic = diag,
                                onDismiss = onDismissSettingsDiagnostic,
                                onRefreshPermissions = onRefreshPermissions
                            )
                        }
                    }

                    item(key = "settings_hub") {
                        SettingsHubCard(
                            state = state,
                            onOpenPage = { activeSettingsPage = it },
                            onSendHealthReportToBots = onSendHealthReportToBots
                        )
                    }

                    item(key = "not_delivered") {
                        UserNotDeliveredCard(
                            count = state.notDeliveredCount,
                            onRequeue = onRequeueNotDelivered
                        )
                    }

                    item(key = "missed_inbound") {
                        UserMissedInboundCard(
                            missed = state.missedInbound,
                            onClear = onClearMissed
                        )
                    }

                    userLogsSection(
                        dispatches = dispatches,
                        filterIdx = logFilterIdx,
                        showAllLogs = showAllLogs,
                        onFilterChange = { logFilterIdx = it },
                        onToggleShowAll = { showAllLogs = !showAllLogs },
                        onRetryDispatch = onRetryDispatch,
                        onClearHistory = onClearHistory
                    )

                    item(key = "telegram_support") {
                        TelegramSupportCard(supportConfig = state.supportConfig)
                    }
                }
            }
        }
    }
}

private fun capabilityStates(
    state: MainUiState,
    dispatches: List<SmsDispatchEntity>,
    readiness: com.example.sms.AppReadinessReport
): List<CapabilityState> {
    val config = state.forwardingConfig
    val permissions = state.permissions
    val latestTelegram = dispatches.firstOrNull {
        it.channel == com.example.data.channel.DispatchChannelNames.TELEGRAM
    }
    val lastTelegramError = if (
        latestTelegram != null &&
        latestTelegram.status != com.example.data.DispatchStatus.SENT &&
        latestTelegram.status != com.example.data.DispatchStatus.DELIVERED &&
        !latestTelegram.errorReason.isNullOrBlank()
    ) {
        latestTelegram.errorReason
    } else {
        null
    }
    return listOf(
        CapabilityStatusPolicy.notifications(
            captureEnabled = config.notificationForwardingEnabled,
            listenerConnected = permissions.notificationAccessGranted && state.listenerConnected,
            selectedApps = config.effectiveNotificationPackages(),
            ruleVerified = config.notificationRuleVerified,
            destinationReady = config.isDestinationReady,
            captureAll = config.notificationCaptureAll,
            accessGranted = permissions.notificationAccessGranted,
            hasScope = config.hasNotificationScope,
            forwardingEnabled = config.isForwardingEnabled,
            proof = readiness.captureProof.state,
            proofDetail = readiness.captureProof.detailArabic
        ),
        CapabilityStatusPolicy.smsInbox(
            forwardingEnabled = config.isForwardingEnabled,
            smsEnabled = config.smsForwardingEnabled,
            canReadSms = permissions.readSms,
            canReceiveSms = permissions.receiveSms,
            ruleVerified = config.smsRuleVerified,
            destinationReady = config.isDestinationReady,
            hasSmsTarget = config.hasSmsTargetScope,
            proof = readiness.captureProof.state,
            proofDetail = readiness.captureProof.detailArabic
        ),
        CapabilityStatusPolicy.telegram(
            forwardingEnabled = config.isForwardingEnabled,
            connected = state.telegramConnected,
            destinationReady = config.hasEnabledTelegramBot,
            telegramSelected = config.channelSelection.usesTelegram,
            hasActiveRoute = config.hasActiveTelegramBotRoute,
            internetAvailable = state.internetAvailable,
            backgroundDataAllowed = permissions.backgroundDataAllowed,
            serviceRunning = state.serviceRunning,
            lastTelegramError = lastTelegramError,
            proof = readiness.deliveryProof.state,
            proofDetail = readiness.deliveryProof.detailArabic
        ),
        CapabilityStatusPolicy.smsDelivery(
            forwardingEnabled = config.isForwardingEnabled,
            canSendSms = permissions.sendSms,
            targetVerified = config.targetVerified,
            destinationReady = config.isDestinationReady,
            smsSelected = config.channelSelection.usesSms,
            smsDestinationEnabled = config.hasActiveSmsDestination,
            proof = readiness.deliveryProof.state,
            proofDetail = readiness.deliveryProof.detailArabic
        )
    )
}

private fun channelSelectionWith(telegram: Boolean, sms: Boolean): ChannelSelection = when {
    telegram && sms -> ChannelSelection.BOTH
    telegram -> ChannelSelection.TELEGRAM_ONLY
    else -> ChannelSelection.SMS_ONLY
}

/**
 * The ungated build's door to the offline edition, and the renewal door once the token lapses.
 *
 * It is here rather than on a settings page because the ungated build never shows the activation
 * screen, so without this card the token would have nowhere to be pasted.
 */
@Composable
private fun offlineTokenEntryCard(renewal: Boolean, onStart: () -> Unit) {
    Surface(
        color = ObsidianSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = if (renewal) "صلاحية التوكين خلصت" else "نسخة التوكين (أوفلاين)",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Text(
                text = if (renewal) {
                    "الصق توكين جديد عشان التحويل يرجع يشتغل."
                } else {
                    "لو معاك توكين للنسخة اللي بتفتح برقم سري، فعّله من هنا."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            TextButton(
                onClick = onStart,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("open_offline_token_entry")
            ) {
                Text(
                    text = if (renewal) "جدّد التوكين" else "فعّل توكين النسخة",
                    color = EmeraldBright
                )
            }
        }
    }
}

/**
 * The admin panel's door on a build that never shows the activation screen.
 *
 * The panel, the login and the token minting have been in this app all along; without this card the
 * only way in was a screen the ungated build opens past, which is why the panel looked broken.
 */
@Composable
private fun adminEntryCard(onStart: () -> Unit) {
    Surface(
        color = ObsidianSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "لوحة الأدمن",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Text(
                text = "لوحة الأدمن والتوكينات: ادخل بتوكين الأدمن.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            TextButton(
                onClick = onStart,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("open_admin_login")
            ) {
                Text(text = "افتح لوحة الأدمن", color = EmeraldBright)
            }
        }
    }
}
