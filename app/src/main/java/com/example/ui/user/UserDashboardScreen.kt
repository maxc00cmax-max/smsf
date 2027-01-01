package com.example.ui.user

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.AdminEntryPolicy
import com.example.data.ChannelSelection
import com.example.data.DispatchStatus
import com.example.data.LicenseSessionState
import com.example.data.NotificationRuleDraft
import com.example.data.OfflineLaunchGate
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchEntity
import com.example.sms.AppReadinessEvaluator
import com.example.sms.AppReadinessInput
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.ConfigRepairEngine
import com.example.sms.FailureAlertNotifier
import com.example.sms.FailureGrouping
import com.example.sms.PermissionsHelper
import com.example.sms.RepairAction
import com.example.sms.RepairPage
import com.example.sms.UnifiedPrimaryAction
import com.example.sms.UnifiedStatusPresenter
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
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private enum class DashboardTab(val label: String, val tag: String) {
    HOME("الرئيسية", "nav_tab_home"),
    SETTINGS("الإعدادات", "nav_tab_settings"),
    LOGS("السجل", "nav_tab_logs")
}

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
    onAddGeneralBotForGlobalScope: (String, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onDismissRepairProposal: () -> Unit = {},
    onApplyRepairAction: (RepairAction) -> Unit = {}
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { onRefreshPermissions() }

    var activeTab by rememberSaveable { mutableStateOf(DashboardTab.HOME) }
    var activeSettingsPage by rememberSaveable { mutableStateOf(SettingsSubPage.HUB) }
    var logFilterIdx by rememberSaveable { mutableIntStateOf(0) }
    var showAllLogs by rememberSaveable { mutableStateOf(false) }
    var showAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }

    val handleRepairAction: (RepairAction) -> Unit = { action ->
        when (action) {
            is RepairAction.OpenPage -> {
                onDismissRepairProposal()
                activeTab = DashboardTab.SETTINGS
                activeSettingsPage = when (action.page) {
                    RepairPage.PERMISSIONS -> SettingsSubPage.PERMISSIONS
                    RepairPage.SMS_SOURCE -> SettingsSubPage.SMS_SOURCE
                    RepairPage.NOTIFICATION_TARGET -> SettingsSubPage.NOTIFICATION_TARGET
                    RepairPage.DESTINATIONS -> SettingsSubPage.DESTINATIONS
                    RepairPage.MAINTENANCE -> SettingsSubPage.MAINTENANCE
                }
            }
            RepairAction.OpenNotificationAccess -> {
                onDismissRepairProposal()
                PermissionsHelper.openSettingsWithFallback(
                    context,
                    PermissionsHelper.buildNotificationListenerDetailIntent(context),
                    notificationListFallback = true
                )
            }
            RepairAction.OpenBatterySettings -> {
                onDismissRepairProposal()
                PermissionsHelper.openSettingsWithFallback(
                    context,
                    BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context),
                    batteryFallback = true
                )
            }
            RepairAction.RequestSmsSendPermission -> {
                onDismissRepairProposal()
                permissionLauncher.launch(arrayOf(Manifest.permission.SEND_SMS))
            }
            RepairAction.RequestSmsReadPermissions -> {
                onDismissRepairProposal()
                permissionLauncher.launch(
                    arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
                )
            }
            is RepairAction.EditExistingBot -> {
                onDismissRepairProposal()
                activeTab = DashboardTab.SETTINGS
                activeSettingsPage = SettingsSubPage.DESTINATIONS
            }
            RepairAction.DismissOnly -> onDismissRepairProposal()
            else -> onApplyRepairAction(action)
        }
    }

    if (activeTab != DashboardTab.HOME && activeSettingsPage == SettingsSubPage.HUB) {
        BackHandler { activeTab = DashboardTab.HOME }
    } else if (state.adminSessionActive && activeSettingsPage == SettingsSubPage.HUB) {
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

    val repairProposal = state.activeRepairProposal
    if (repairProposal != null && scopePrompt == null) {
        ConfigRepairDialog(
            proposal = repairProposal,
            onAction = handleRepairAction,
            onDismiss = onDismissRepairProposal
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

    val unifiedStatus = remember(state, readinessReport) {
        UnifiedStatusPresenter.present(
            config = state.forwardingConfig,
            permissions = state.permissions,
            listenerConnected = state.listenerConnected,
            serviceRunning = state.serviceRunning,
            licenseActive = state.licenseState is LicenseSessionState.ActiveUser,
            readiness = readinessReport,
            selfTestPassed = state.selfTestReport?.allPassed == true
        )
    }

    val liveProposal = remember(state) {
        ConfigRepairEngine.topLiveProposal(
            config = state.forwardingConfig,
            permissions = state.permissions,
            listenerConnected = state.listenerConnected,
            serviceRunning = state.serviceRunning
        )
    }

    val handlePrimaryHeroAction: (UnifiedPrimaryAction) -> Unit = { action ->
        when (action) {
            UnifiedPrimaryAction.RunSelfTest -> onRunSelfTest()
            UnifiedPrimaryAction.RunAutoRecover -> onRunFullDiagnostic()
            UnifiedPrimaryAction.EnableForwarding -> onToggleForwarding(true)
            UnifiedPrimaryAction.OpenNotificationAccess -> PermissionsHelper.openSettingsWithFallback(
                context,
                PermissionsHelper.buildNotificationListenerDetailIntent(context),
                notificationListFallback = true
            )
            UnifiedPrimaryAction.OpenBatterySettings -> PermissionsHelper.openSettingsWithFallback(
                context,
                BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context),
                batteryFallback = true
            )
            UnifiedPrimaryAction.RequestSmsPermissions -> {
                val missing = buildList {
                    if (!state.permissions.receiveSms) add(Manifest.permission.RECEIVE_SMS)
                    if (!state.permissions.readSms) add(Manifest.permission.READ_SMS)
                    if (state.forwardingConfig.channelSelection.usesSms && !state.permissions.sendSms) {
                        add(Manifest.permission.SEND_SMS)
                    }
                }
                if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
                else {
                    activeTab = DashboardTab.SETTINGS
                    activeSettingsPage = SettingsSubPage.PERMISSIONS
                }
            }
            UnifiedPrimaryAction.OpenDestinations -> {
                activeTab = DashboardTab.SETTINGS
                activeSettingsPage = SettingsSubPage.DESTINATIONS
            }
            UnifiedPrimaryAction.OpenNotificationRules -> {
                activeTab = DashboardTab.SETTINGS
                activeSettingsPage = SettingsSubPage.NOTIFICATION_TARGET
            }
            UnifiedPrimaryAction.OpenSmsRules -> {
                activeTab = DashboardTab.SETTINGS
                activeSettingsPage = SettingsSubPage.SMS_SOURCE
            }
            UnifiedPrimaryAction.OpenPermissions -> {
                activeTab = DashboardTab.SETTINGS
                activeSettingsPage = SettingsSubPage.PERMISSIONS
            }
            UnifiedPrimaryAction.RequeueUndelivered -> onRequeueNotDelivered()
        }
    }

    if (state.openFailuresRequested) {
        val failed = dispatches.filter {
            it.status == DispatchStatus.FAILED ||
                it.status == DispatchStatus.SENT_UNCONFIRMED ||
                it.status == DispatchStatus.RETRY_SCHEDULED ||
                it.status == DispatchStatus.DEFERRED
        }
        AlertDialog(
            onDismissRequest = onFailuresShown,
            containerColor = ObsidianSurface,
            confirmButton = {
                Row {
                    if (failed.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                onResendUndelivered()
                                onFailuresShown()
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("resend_undelivered_button")
                        ) {
                            Text("ابعت الكل بالترتيب", color = EmeraldBright)
                        }
                    }
                    TextButton(
                        onClick = onFailuresShown,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("تم", color = EmeraldBright)
                    }
                }
            },
            title = { Text(FailureAlertNotifier.titleArabic(failed.size)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (failed.isEmpty()) {
                        Text("لا توجد رسائل فاشلة الآن — تمت معالجة التنبيه.")
                    } else {
                        val groups = FailureGrouping.group(
                            failed.take(40).map { it.status to (it.errorReason ?: "بدون سبب مسجل") }
                        )
                        groups.take(10).forEach { group ->
                            Text(
                                text = FailureGrouping.line(group),
                                style = MaterialTheme.typography.bodySmall,
                                color = CrimsonAlert
                            )
                        }
                    }
                }
            }
        )
    }

    Scaffold(
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = ObsidianSurface,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets.navigationBars,
                modifier = Modifier.testTag("dashboard_bottom_nav")
            ) {
                DashboardTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val showIssueDot = (tab == DashboardTab.SETTINGS && !unifiedStatus.isSetupComplete) ||
                        (tab == DashboardTab.LOGS && state.notDeliveredCount > 0)
                    NavigationBarItem(
                        selected = selected,
                        onClick = { activeTab = tab },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (showIssueDot) {
                                        Badge(
                                            containerColor = if (tab == DashboardTab.LOGS) CrimsonAlert else TelegramBlue
                                        )
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = when (tab) {
                                        DashboardTab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
                                        DashboardTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
                                        DashboardTab.LOGS -> if (selected) Icons.Filled.History else Icons.Outlined.History
                                    },
                                    contentDescription = tab.label
                                )
                            }
                        },
                        label = {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = EmeraldBright,
                            selectedTextColor = EmeraldBright,
                            indicatorColor = EmeraldContainer,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted
                        ),
                        modifier = Modifier.testTag(tab.tag)
                    )
                }
            }
        }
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
                // Calm Top Header
                val activeLic = state.licenseState as? LicenseSessionState.ActiveUser
                Surface(
                    color = ObsidianSurface,
                    border = BorderStroke(1.dp, ObsidianBorder.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = EmeraldContainer,
                                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.3f)),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Shield,
                                        contentDescription = null,
                                        tint = EmeraldBright,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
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
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("return_to_admin_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.admin_badge),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                            IconButton(
                                onClick = onRefreshPermissions,
                                modifier = Modifier.testTag("refresh_state_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = stringResource(R.string.action_refresh),
                                    tint = TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = onLockApp,
                                modifier = Modifier.testTag("lock_app_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = stringResource(R.string.action_lock),
                                    tint = EmeraldBright,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                when (activeTab) {
                    DashboardTab.HOME -> LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp)
                    ) {
                        if (AdminEntryPolicy.entryVisible(BuildConfig.LICENSE_GATE_ENABLED)) {
                            item(key = "admin_entry") {
                                adminEntryCard(onStart = onStartAdminLogin)
                            }
                        }

                        if (OfflineLaunchGate.offlineTokenEntryVisible(
                                licenseGateEnabled = BuildConfig.LICENSE_GATE_ENABLED,
                                offlineEdition = state.offlineEdition,
                                renewalDue = state.offlineRenewalDue
                            )
                        ) {
                            item(key = "offline_token_entry") {
                                offlineTokenEntryCard(
                                    renewal = state.offlineRenewalDue,
                                    onStart = onStartOfflineTokenEntry
                                )
                            }
                        }

                        // ONE single unified honest status card (zero contradictory banners!)
                        item(key = "unified_hero") {
                            UnifiedStatusHeroCard(
                                status = unifiedStatus,
                                forwardingEnabled = state.forwardingConfig.isForwardingEnabled,
                                successCount = successCount,
                                pendingCount = pendingCount,
                                undeliveredCount = state.notDeliveredCount,
                                isBusy = state.isRunningDiagnostic || state.isRunningSelfTest,
                                onToggleForwarding = onToggleForwarding,
                                onPrimaryAction = handlePrimaryHeroAction,
                                onFixIssue = { issue ->
                                    handlePrimaryHeroAction(UnifiedStatusPresenter.actionForIssue(issue).second)
                                }
                            )
                        }

                        // Actionable smart repair strip only when a distinct conflict needs attention
                        if (liveProposal != null &&
                            liveProposal.id !in setOf(
                                "live_notif_access",
                                "live_listener_disconnected",
                                "live_no_destination",
                                "live_service_stopped"
                            )
                        ) {
                            item(key = "live_repair_card") {
                                ConfigRepairCard(
                                    proposal = liveProposal,
                                    onAction = handleRepairAction
                                )
                            }
                        }

                        // Compact Telegram Bots & Quick Wake bar
                        item(key = "bots_summary_bar") {
                            Surface(
                                color = ObsidianSurface,
                                border = BorderStroke(1.dp, ObsidianBorder),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "بوتات تليجرام (${unifiedStatus.activeBotsCount})",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = when {
                                                    unifiedStatus.activeBotsCount == 0 ->
                                                        "لم يُضف أي بوت بعد — اضغط «إعداد البوتات» للبدء."
                                                    unifiedStatus.scopedBotsCount > 0 && unifiedStatus.generalBotsCount > 0 ->
                                                        "${unifiedStatus.scopedBotsCount} مخصص لتطبيقات + ${unifiedStatus.generalBotsCount} عام لكل التطبيقات"
                                                    unifiedStatus.scopedBotsCount > 0 ->
                                                        "${unifiedStatus.scopedBotsCount} بوت مخصص لتطبيقات محددة"
                                                    else ->
                                                        "الأرقام تصل زرقاء قابلة للنسخ مع زر تنشيط مباشر"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextSecondary
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = onSendHealthReportToBots,
                                            enabled = unifiedStatus.activeBotsCount > 0,
                                            border = BorderStroke(1.dp, TelegramBlue.copy(alpha = 0.5f)),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("home_wake_bots_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Bolt,
                                                contentDescription = null,
                                                tint = TelegramBlue,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "تنشيط البوتات",
                                                color = TelegramBlue,
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                activeTab = DashboardTab.SETTINGS
                                                activeSettingsPage = SettingsSubPage.DESTINATIONS
                                            },
                                            border = BorderStroke(1.dp, ObsidianBorder),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("home_manage_bots_button")
                                        ) {
                                            Text(
                                                text = "إدارة البوتات",
                                                color = TextPrimary,
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Collapsible advanced stage-by-stage proof & capabilities (keeps Home calm!)
                        item(key = "advanced_diagnostics_toggle") {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                                border = BorderStroke(1.dp, ObsidianBorder),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 52.dp)
                                            .clickable { showAdvancedDiagnostics = !showAdvancedDiagnostics }
                                            .padding(horizontal = 14.dp, vertical = 12.dp)
                                            .testTag("advanced_diagnostics_toggle"),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "التفاصيل الفنية ونتائج الاختبار المرحلي",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary
                                        )
                                        Icon(
                                            imageVector = if (showAdvancedDiagnostics) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                            contentDescription = null,
                                            tint = TextSecondary
                                        )
                                    }
                                    AnimatedVisibility(visible = showAdvancedDiagnostics) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 10.dp, end = 10.dp, bottom = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            EvidenceStatusCard(
                                                capture = readinessReport.captureProof,
                                                delivery = readinessReport.deliveryProof,
                                                queue = readinessReport.queueProof,
                                                isRunningSelfTest = state.isRunningSelfTest,
                                                lastReport = state.selfTestReport,
                                                onRunSelfTest = onRunSelfTest
                                            )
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
                                                    when (capability) {
                                                        Capability.NOTIFICATIONS -> {
                                                            activeTab = DashboardTab.SETTINGS
                                                            activeSettingsPage = if (!state.permissions.notificationAccessGranted) {
                                                                SettingsSubPage.PERMISSIONS
                                                            } else {
                                                                SettingsSubPage.NOTIFICATION_TARGET
                                                            }
                                                        }
                                                        Capability.SMS_INBOX -> {
                                                            activeTab = DashboardTab.SETTINGS
                                                            activeSettingsPage = SettingsSubPage.SMS_SOURCE
                                                        }
                                                        Capability.SMS_DELIVERY,
                                                        Capability.TELEGRAM -> {
                                                            activeTab = DashboardTab.SETTINGS
                                                            activeSettingsPage = SettingsSubPage.DESTINATIONS
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (state.urgentFailureAlert != null) {
                            userHeroSection(
                                state = state,
                                successCount = successCount,
                                pendingCount = pendingCount,
                                onToggleForwarding = onToggleForwarding,
                                onRunLiveSimTest = onRunLiveSimTest,
                                onDismissUrgentAlert = onDismissUrgentAlert,
                                onRetryDispatch = onRetryDispatch,
                                readinessPercent = readinessReport.readinessPercent,
                                includeHeroControl = false
                            )
                        }

                        item(key = "telegram_support") {
                            TelegramSupportCard(supportConfig = state.supportConfig)
                        }
                    }

                    DashboardTab.SETTINGS -> LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp)
                    ) {
                        val diag = state.settingsDiagnostic
                        if (diag != null) {
                            item(key = "settings_diag_banner") {
                                SettingsDiagnosticBanner(
                                    diagnostic = diag,
                                    onDismiss = onDismissSettingsDiagnostic,
                                    onRefreshPermissions = onRefreshPermissions
                                )
                            }
                        }
                        if (liveProposal != null) {
                            item(key = "settings_live_repair") {
                                ConfigRepairCard(
                                    proposal = liveProposal,
                                    onAction = handleRepairAction
                                )
                            }
                        }
                        item(key = "setup_wizard_and_directory") {
                            SetupWizardAndSettingsCard(
                                status = unifiedStatus,
                                onOpenPage = { activeSettingsPage = it },
                                onRunSelfTest = {
                                    activeTab = DashboardTab.HOME
                                    showAdvancedDiagnostics = true
                                    onRunSelfTest()
                                },
                                onWakeBotsNow = onSendHealthReportToBots
                            )
                        }
                    }

                    DashboardTab.LOGS -> LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 12.dp)
                    ) {
                        if (state.notDeliveredCount > 0) {
                            item(key = "not_delivered") {
                                UserNotDeliveredCard(
                                    count = state.notDeliveredCount,
                                    onRequeue = onRequeueNotDelivered
                                )
                            }
                        }
                        if (state.missedInbound.isNotEmpty()) {
                            item(key = "missed_inbound") {
                                UserMissedInboundCard(
                                    missed = state.missedInbound,
                                    onClear = onClearMissed
                                )
                            }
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
        latestTelegram.status != DispatchStatus.SENT &&
        latestTelegram.status != DispatchStatus.DELIVERED &&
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

@Composable
private fun offlineTokenEntryCard(renewal: Boolean, onStart: () -> Unit) {
    Surface(
        color = ObsidianSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = if (renewal) "صلاحية التوكين انتهت" else "نسخة التوكين (أوفلاين)",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Text(
                text = if (renewal) {
                    "الصق توكين جديد حتى يعود التحويل للعمل."
                } else {
                    "لو معك توكين للنسخة الأوفلاين، فعّله من هنا."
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

@Composable
private fun adminEntryCard(onStart: () -> Unit) {
    Surface(
        color = ObsidianSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "لوحة الأدمن",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Text(
                text = "إدارة التوكينات والإعدادات الإدارية المتقدمة.",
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
