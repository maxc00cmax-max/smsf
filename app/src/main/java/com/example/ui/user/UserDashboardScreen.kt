package com.example.ui.user

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ChannelSelection
import com.example.data.LicenseSessionState
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchEntity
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
    onSaveAndTestNotificationRule: (Boolean, Set<String>, NotificationFormatMode, String, String, String) -> Unit,
    onSaveTargetPhoneAndSim: (String, Int, Boolean) -> Unit,
    onSetChannelSelection: (ChannelSelection) -> Unit,
    onConnectTelegram: (String?) -> Unit,
    onTestTelegram: () -> Unit,
    onToggleForwarding: (Boolean) -> Unit,
    onRunLiveSimTest: (String?, Int?) -> Unit,
    onDismissUrgentAlert: () -> Unit,
    onDismissSettingsDiagnostic: () -> Unit,
    onRetryDispatch: (Long) -> Unit,
    onClearHistory: () -> Unit,
    onClearMissed: () -> Unit,
    onReturnToAdmin: () -> Unit,
    onLockApp: () -> Unit,
    onBannerShown: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var logFilterIdx by remember { mutableIntStateOf(0) }
    var showAllLogs by remember { mutableStateOf(false) }

    if (state.adminSessionActive) {
        BackHandler { onReturnToAdmin() }
    }

    LaunchedEffect(state.statusBannerMessage) {
        val msg = state.statusBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onBannerShown()
        }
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
                            .padding(horizontal = 10.dp, vertical = 6.dp),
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
                                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.6f)),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Shield, null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                                }
                            }
                            Column {
                                Text("حصن الرسائل", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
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
                                    Text("الأدمن", color = AmberAccent, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            IconButton(
                                onClick = onRefreshPermissions,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("refresh_state_button")
                            ) {
                                Icon(Icons.Filled.Refresh, "تحديث", tint = TextSecondary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = onLockApp,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("lock_app_button")
                            ) {
                                Icon(Icons.Filled.Lock, "قفل", tint = CrimsonAlert, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    userHeroSection(
                        state = state,
                        successCount = successCount,
                        pendingCount = pendingCount,
                        onToggleForwarding = onToggleForwarding,
                        onRunLiveSimTest = onRunLiveSimTest,
                        onDismissUrgentAlert = onDismissUrgentAlert,
                        onRetryDispatch = onRetryDispatch
                    )

                    userSettingsSections(
                        state = state,
                        onRefreshPermissions = onRefreshPermissions,
                        onLoadInstalledApps = onLoadInstalledApps,
                        onAnalyzeSection = onAnalyzeSection,
                        onSaveAndTestSmsRule = onSaveAndTestSmsRule,
                        onSaveAndTestNotificationRule = onSaveAndTestNotificationRule,
                        onSaveTargetPhoneAndSim = onSaveTargetPhoneAndSim,
                        onSetChannelSelection = onSetChannelSelection,
                        onConnectTelegram = onConnectTelegram,
                        onTestTelegram = onTestTelegram,
                        onRunLiveSimTest = onRunLiveSimTest,
                        onDismissDiagnostic = onDismissSettingsDiagnostic
                    )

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
