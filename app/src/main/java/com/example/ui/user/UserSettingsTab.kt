package com.example.ui.user

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoNotDisturbOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.NotificationFormatMode
import com.example.data.NotificationRuleDraft
import com.example.data.SectionMatchMode
import com.example.data.TelegramConnectRoute
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.DiagnosticAction
import com.example.sms.DiagnosticLevel
import com.example.sms.InstalledAppInfo
import com.example.sms.InstalledAppsHelper
import com.example.sms.NotificationRelayService
import com.example.sms.PermissionsHelper
import com.example.sms.ReceiveSimPolicy
import com.example.sms.SettingsChangeDiagnostic
import com.example.sms.SimSendTargetLabel
import com.example.sms.SimSlotInfo
import com.example.sms.SimTestState
import com.example.ui.MainUiState
import com.example.ui.components.HisnSwitch
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.userSettingsSections(
    state: MainUiState,
    onRefreshPermissions: () -> Unit,
    onLoadInstalledApps: () -> Unit,
    onAnalyzeSection: (String, SectionMatchMode) -> Unit,
    onSaveAndTestSmsRule: (Boolean, String, SectionMatchMode, String, String) -> Unit,
    onSetReceiveSubscriptionId: (Int) -> Unit,
    onSaveAndTestNotificationRule: (NotificationRuleDraft) -> Unit,
    onSaveTargetPhoneAndSim: (String, Int, Boolean) -> Unit,
    onSetChannelSelection: (ChannelSelection) -> Unit,
    onSetRetentionDays: (Int) -> Unit,
    onDestinationCommand: (DestinationCommand) -> Unit,
    onConnectTelegram: (String?) -> Unit,
    onConnectTelegramDirect: (String, String) -> Unit,
    onTestTelegram: () -> Unit,
    onRunLiveSimTest: (String?, Int?) -> Unit,
    onDismissDiagnostic: () -> Unit,
    onEndSession: () -> Unit
) {
    if (state.settingsFrozen) {
        item(key = "settings_frozen") {
            Card(
                colors = CardDefaults.cardColors(containerColor = AmberContainer),
                border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_frozen_banner")
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "الإعدادات مقفولة",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = "التطبيق اشتغل وبعت رسالة، فالتعديل اتقفل زي ما طلبتي: بعد التشغيل محدش يعدّل الإعدادات. " +
                            "الرسائل بتتحوّل زي ما هي، والسجل شغال.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberAccent
                    )
                }
            }
        }
    }

    val diag = state.settingsDiagnostic
    if (diag != null) {
        item(key = "settings_diag") {
            SettingsDiagnosticBanner(
                diagnostic = diag,
                onDismiss = onDismissDiagnostic,
                onRefreshPermissions = onRefreshPermissions
            )
        }
    }

    item(key = "permissions_section") {
        CompactPermissionsCard(state = state, onRefreshPermissions = onRefreshPermissions)
    }

    item(key = "sms_rule_section") {
        CompactSmsRuleCard(
            state = state,
            onAnalyzeSection = onAnalyzeSection,
            onSaveAndTestSmsRule = onSaveAndTestSmsRule,
            onSetReceiveSubscriptionId = onSetReceiveSubscriptionId,
            onRefreshPermissions = onRefreshPermissions
        )
    }

    item(key = "notif_rule_section") {
        CompactNotificationRuleCard(
            state = state,
            onLoadInstalledApps = onLoadInstalledApps,
            onSaveAndTestNotificationRule = onSaveAndTestNotificationRule
        )
    }

    item(key = "target_sim_section") {
        CompactTargetAndBalanceCard(
            state = state,
            onSaveTargetPhoneAndSim = onSaveTargetPhoneAndSim,
            onRunLiveSimTest = onRunLiveSimTest
        )
    }

    item(key = "destinations_section") {
        CompactDestinationsCard(
            state = state,
            onDestinationCommand = onDestinationCommand,
            onLoadInstalledApps = onLoadInstalledApps,
            onTestTelegram = onTestTelegram
        )
    }

    item(key = "retention_section") {
        CompactRetentionCard(
            state = state,
            onSetRetentionDays = onSetRetentionDays
        )
    }

    item(key = "telegram_channel_section") {
        CompactTelegramChannelCard(
            state = state,
            onSetChannelSelection = onSetChannelSelection,
            onConnectTelegram = onConnectTelegram,
            onConnectTelegramDirect = onConnectTelegramDirect,
            onTestTelegram = onTestTelegram
        )
    }

    // The lock icon locks. Ending the session is a different thing, it costs a new token from the
    // admin, and it belongs here where the words can say so before she taps.
    if (BuildConfig.LICENSE_GATE_ENABLED) {
        item(key = "end_session_section") {
            CompactEndSessionCard(onEndSession = onEndSession)
        }
    }
}

/** Ending the session: the licence leaves the phone, and a new token is needed to come back. */
@Composable
internal fun CompactEndSessionCard(onEndSession: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("end_session_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "تسجيل الخروج",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = "الخروج بيشيل الترخيص من الجهاز، والتحويل بيقف. الرجوع محتاج توكين جديد من الأدمن. " +
                    "لو عايز تقفل التطبيق شوية استخدم علامة القفل فوق.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            OutlinedButton(
                onClick = onEndSession,
                border = BorderStroke(1.dp, CrimsonAlert),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("end_session_button")
            ) {
                Text("تسجيل الخروج", color = CrimsonAlert, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * The list of places a forwarded message goes.
 *
 * One row per destination, each with its own switch, so a shop can run two bots and the SMS number
 * at once and see which of them is on. A bot is added by pasting the token BotFather gave her; the
 * chat is found for her, and the token never leaves the encrypted vault.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactDestinationsCard(
    state: MainUiState,
    onDestinationCommand: (DestinationCommand) -> Unit,
    onLoadInstalledApps: () -> Unit = {},
    onSendHealthReportToBots: (() -> Unit)? = null,
    onTestTelegram: (() -> Unit)? = null
) {
    val destinations = state.forwardingConfig.destinations
    var showAddBot by remember { mutableStateOf(false) }
    var showAddBotAppPicker by remember { mutableStateOf(false) }
    var newBotName by rememberSaveable { mutableStateOf("") }
    var newBotToken by remember { mutableStateOf("") }
    var newBotChat by rememberSaveable { mutableStateOf("") }
    var newBotAcceptSms by remember { mutableStateOf(true) }
    var newBotSmsFilter by rememberSaveable { mutableStateOf("") }
    var newBotSmsSubId by remember { mutableStateOf(DispatchDestination.INHERIT_RECEIVE_SIM) }
    var newBotAcceptNotif by remember { mutableStateOf(true) }
    var newBotNotifPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var newBotNotifPattern by rememberSaveable { mutableStateOf("") }

    fun resetAddBotForm() {
        newBotName = ""
        newBotToken = ""
        newBotChat = ""
        newBotAcceptSms = true
        newBotSmsFilter = ""
        newBotSmsSubId = DispatchDestination.INHERIT_RECEIVE_SIM
        newBotAcceptNotif = true
        newBotNotifPackages = emptySet()
        newBotNotifPattern = ""
    }

    fun openAddBotForPool(template: DispatchDestination) {
        newBotName = ""
        newBotToken = ""
        newBotChat = template.chatId
        newBotAcceptSms = template.acceptSms
        newBotSmsFilter = template.smsSectionFilter
        newBotSmsSubId = template.smsReceiveSubId
        newBotAcceptNotif = template.acceptNotifications
        newBotNotifPackages = template.notificationPackageFilter
        newBotNotifPattern = template.notificationPatternFilter
        showAddBot = true
    }

    if (showAddBotAppPicker) {
        InstalledAppsPickerDialog(
            apps = state.installedApps,
            isLoading = state.isLoadingApps,
            initialSelected = newBotNotifPackages,
            onDismiss = { showAddBotAppPicker = false },
            onConfirm = { picked ->
                newBotNotifPackages = picked
                showAddBotAppPicker = false
            }
        )
    }

    if (showAddBot) {
        AlertDialog(
            onDismissRequest = {
                resetAddBotForm()
                showAddBot = false
            },
            containerColor = ObsidianSurface,
            title = {
                Text(
                    text = stringResource(R.string.settings_add_bot_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = newBotName,
                        onValueChange = { newBotName = it },
                        label = { Text(stringResource(R.string.settings_destination_name_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_bot_name_input")
                    )
                    OutlinedTextField(
                        value = newBotToken,
                        onValueChange = { newBotToken = it },
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.settings_bot_token_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_bot_token_input")
                    )
                    OutlinedTextField(
                        value = newBotChat,
                        onValueChange = { newBotChat = it },
                        label = { Text(stringResource(R.string.settings_chat_id_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_bot_chat_input")
                    )

                    HorizontalDivider(color = ObsidianBorder, modifier = Modifier.padding(vertical = 2.dp))
                    Text(
                        text = "مصدر هذا البوت (اختياري):",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("إشعارات التطبيقات", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        HisnSwitch(
                            checked = newBotAcceptNotif,
                            onCheckedChange = { newBotAcceptNotif = it },
                            modifier = Modifier.testTag("new_bot_notif_switch")
                        )
                    }
                    if (newBotAcceptNotif) {
                        OutlinedButton(
                            onClick = {
                                if (state.installedApps.isEmpty()) onLoadInstalledApps()
                                showAddBotAppPicker = true
                            },
                            border = BorderStroke(1.dp, ObsidianBorder),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("new_bot_pick_apps_button")
                        ) {
                            Text(
                                text = if (newBotNotifPackages.isEmpty()) {
                                    "تحديد تطبيق(ات) لهذا البوت"
                                } else {
                                    "مربوط بـ ${newBotNotifPackages.size} تطبيق"
                                },
                                color = EmeraldBright,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        OutlinedTextField(
                            value = newBotNotifPattern,
                            onValueChange = { newBotNotifPattern = it },
                            label = { Text("كلمة مفتاحية للإشعار (اختياري)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("new_bot_notif_keyword_input")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("رسائل SMS", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        HisnSwitch(
                            checked = newBotAcceptSms,
                            onCheckedChange = { newBotAcceptSms = it },
                            modifier = Modifier.testTag("new_bot_sms_switch")
                        )
                    }
                    if (newBotAcceptSms) {
                        OutlinedTextField(
                            value = newBotSmsFilter,
                            onValueChange = { newBotSmsFilter = it },
                            label = { Text("مرسل / صندوق SMS (اختياري)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("new_bot_sms_filter_input")
                        )
                        if (state.activeSims.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilterChip(
                                    selected = newBotSmsSubId == DispatchDestination.INHERIT_RECEIVE_SIM,
                                    onClick = { newBotSmsSubId = DispatchDestination.INHERIT_RECEIVE_SIM },
                                    label = { Text("عام", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                                FilterChip(
                                    selected = newBotSmsSubId == -1,
                                    onClick = { newBotSmsSubId = -1 },
                                    label = { Text("الكل", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                                state.activeSims.forEach { sim ->
                                    FilterChip(
                                        selected = newBotSmsSubId == sim.subscriptionId,
                                        onClick = { newBotSmsSubId = sim.subscriptionId },
                                        label = { Text("شريحة ${sim.slotIndex}", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDestinationCommand(
                            DestinationCommand.AddTelegram(
                                name = newBotName,
                                botToken = newBotToken,
                                chatId = newBotChat,
                                acceptSms = newBotAcceptSms,
                                smsSectionFilter = newBotSmsFilter,
                                smsReceiveSubId = newBotSmsSubId,
                                acceptNotifications = newBotAcceptNotif,
                                notificationPackageFilter = newBotNotifPackages,
                                notificationPatternFilter = newBotNotifPattern
                            )
                        )
                        resetAddBotForm()
                        showAddBot = false
                    },
                    enabled = !state.isTestingTelegram && newBotToken.isNotBlank(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("confirm_add_bot_button")
                ) {
                    Text(stringResource(R.string.action_add), color = EmeraldBright)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        resetAddBotForm()
                        showAddBot = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.action_cancel), color = TextSecondary)
                }
            }
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(
            1.dp,
            if (destinations.any { it.enabled && it.isComplete }) EmeraldPrimary.copy(alpha = 0.4f) else ObsidianBorder
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Send, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Text(
                        stringResource(R.string.settings_destinations_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
                val tgCount = destinations.count { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
                if (tgCount > 0) {
                    Surface(
                        color = EmeraldContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "$tgCount بوت",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldBright,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (destinations.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_destinations_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            // Where the messages go is the setting that matters most, so it locks with the rest and
            // says so, and names the door that still works.
            if (state.settingsFrozen && !state.adminSessionActive) {
                Text(
                    text = "الوجهات مقفولة. تغييرها بتوكين الأدمن.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AmberAccent,
                    modifier = Modifier.testTag("destinations_locked_hint")
                )
            }

            val telegramPools = remember(destinations) {
                destinations
                    .filter { it.kind == DestinationKind.TELEGRAM }
                    .groupBy { it.chatId.trim().ifBlank { it.id } }
            }
            val smsDestinations = remember(destinations) {
                destinations.filter { it.kind != DestinationKind.TELEGRAM }
            }

            telegramPools.forEach { (poolKey, poolBots) ->
                val representative = poolBots.first()
                val activeInPool = poolBots.count { it.enabled && it.isComplete }
                val poolLabel = representative.chatTitle.trim()
                    .ifBlank { representative.chatId.trim().ifBlank { representative.displayLabel() } }

                Surface(
                    color = if (activeInPool >= 2) EmeraldContainer.copy(alpha = 0.55f) else ObsidianBg,
                    border = BorderStroke(
                        1.dp,
                        if (activeInPool >= 2) EmeraldPrimary.copy(alpha = 0.45f) else ObsidianBorder
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bot_pool_${poolKey}")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (poolBots.size >= 2) Icons.Filled.Groups else Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                tint = if (activeInPool >= 1) EmeraldPrimary else TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = poolLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                color = if (activeInPool >= 2) EmeraldPrimary.copy(alpha = 0.16f) else ObsidianSurfaceElevated,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = if (activeInPool == poolBots.size) {
                                        if (activeInPool >= 2) "${activeInPool}× توزيع" else "${activeInPool}×"
                                    } else {
                                        "$activeInPool/${poolBots.size}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (activeInPool >= 2) EmeraldBright else TextSecondary,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("bot_pool_count_${poolKey}")
                                )
                            }
                            IconButton(
                                onClick = { openAddBotForPool(representative) },
                                modifier = Modifier.testTag("add_bot_to_pool_${poolKey}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "إضافة بوت لنفس المجموعة",
                                    tint = EmeraldBright,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        poolBots.forEach { destination ->
                            DestinationRow(
                                destination = destination,
                                moneyChatApproved = destination.id in state.moneyChatApprovedIds,
                                onCommand = onDestinationCommand,
                                activeSims = state.activeSims,
                                installedApps = state.installedApps,
                                isLoadingApps = state.isLoadingApps,
                                onLoadInstalledApps = onLoadInstalledApps
                            )
                        }
                    }
                }
            }

            smsDestinations.forEach { destination ->
                DestinationRow(
                    destination = destination,
                    moneyChatApproved = destination.id in state.moneyChatApprovedIds,
                    onCommand = onDestinationCommand,
                    activeSims = state.activeSims,
                    installedApps = state.installedApps,
                    isLoadingApps = state.isLoadingApps,
                    onLoadInstalledApps = onLoadInstalledApps
                )
            }

            OutlinedButton(
                onClick = {
                    resetAddBotForm()
                    showAddBot = true
                },
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("add_bot_button")
            ) {
                Icon(Icons.Filled.Add, null, tint = EmeraldBright, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.settings_add_bot_action), color = EmeraldBright, style = MaterialTheme.typography.labelLarge)
            }

            val enabledTelegram = destinations.filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
            val enabledTelegramCount = enabledTelegram.size
            val distinctChatCount = enabledTelegram.map { it.chatId.trim().ifBlank { it.id } }.distinct().size
            if (onTestTelegram != null && enabledTelegramCount > 0) {
                OutlinedButton(
                    onClick = onTestTelegram,
                    enabled = !state.isTestingTelegram,
                    border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.8f)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("test_all_bots_button")
                ) {
                    if (state.isTestingTelegram) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = EmeraldBright,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Filled.NetworkCheck, null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            state.isTestingTelegram -> stringResource(R.string.settings_testing_channel)
                            distinctChatCount >= 2 -> "اختبار كل القنوات ($distinctChatCount)"
                            enabledTelegramCount >= 2 -> "اختبار مجموعة التوزيع ($enabledTelegramCount بوت)"
                            else -> stringResource(R.string.settings_test_channel)
                        },
                        color = EmeraldBright,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                state.telegramTestMessage?.let { message ->
                    Text(message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }

            if (onSendHealthReportToBots != null && enabledTelegramCount > 0) {
                OutlinedButton(
                    onClick = onSendHealthReportToBots,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("send_health_report_button")
                ) {
                    Icon(Icons.Filled.VerifiedUser, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "إرسال حالة التطبيق لكل البوتات الآن",
                        color = TextPrimary,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactPermissionsCard(
    state: MainUiState,
    onRefreshPermissions: () -> Unit,
    forceExpanded: Boolean = false
) {
    val context = LocalContext.current
    val perms = state.permissions
    val config = state.forwardingConfig
    val missingRuntime = PermissionsHelper.missingRuntimePermissions(config, perms)
    val oem = state.oemGuide
    var expanded by rememberSaveable(perms.allSystemImmunityGranted, forceExpanded) {
        mutableStateOf(forceExpanded || !perms.allSystemImmunityGranted)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshPermissions()
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(
            1.dp,
            if (perms.allSystemImmunityGranted) EmeraldPrimary.copy(alpha = 0.45f) else AmberAccent.copy(alpha = 0.65f)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        Icons.Filled.Security,
                        null,
                        tint = if (perms.allSystemImmunityGranted) EmeraldPrimary else AmberAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(stringResource(R.string.settings_section_permissions), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${perms.readinessPercent}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (perms.allSystemImmunityGranted) EmeraldBright else AmberAccent
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { perms.readinessPercent / 100f },
                color = if (perms.allSystemImmunityGranted) EmeraldPrimary else AmberAccent,
                trackColor = ObsidianSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
            )

            AnimatedVisibility(visible = expanded) {
                val activeNotifs by NotificationRelayService.activeNotificationCount.collectAsStateWithLifecycle()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CompactPermChip(stringResource(R.string.perm_chip_notification_access), perms.notificationAccessGranted)
                        CompactPermChip(stringResource(R.string.perm_chip_accessibility), perms.accessibilityCaptureGranted)
                        CompactPermChip(stringResource(R.string.perm_chip_dnd_policy), perms.notificationPolicyGranted)
                        CompactPermChip(stringResource(R.string.perm_chip_alerts), perms.postNotifications)
                        CompactPermChip(stringResource(R.string.perm_chip_read_sms), perms.readSms)
                        CompactPermChip(stringResource(R.string.perm_chip_receive_sms), perms.receiveSms)
                        CompactPermChip(stringResource(R.string.perm_chip_send_sms), perms.sendSms)
                        CompactPermChip(stringResource(R.string.perm_chip_mms), perms.receiveMms)
                        CompactPermChip(stringResource(R.string.perm_chip_sims), perms.readPhoneState)
                        CompactPermChip(stringResource(R.string.perm_chip_phone_numbers), perms.readPhoneNumbers)
                        CompactPermChip(stringResource(R.string.perm_chip_contacts), perms.readContacts)
                        CompactPermChip(stringResource(R.string.perm_chip_battery), perms.batteryOptimizationIgnored)
                        CompactPermChip(stringResource(R.string.perm_chip_auto_revoke), perms.autoRevokeWhitelisted)
                        CompactPermChip(stringResource(R.string.perm_chip_unrestricted_bg), perms.backgroundUnrestricted)
                        CompactPermChip(stringResource(R.string.perm_chip_bg_data), perms.backgroundDataAllowed)
                        CompactPermChip(stringResource(R.string.perm_chip_usage_stats), perms.usageStatsGranted)
                        CompactPermChip(stringResource(R.string.perm_chip_write_settings), perms.writeSettingsGranted)
                        CompactPermChip(stringResource(R.string.perm_chip_exact_alarm), perms.exactAlarmAllowed)
                        CompactPermChip(stringResource(R.string.perm_chip_full_screen), perms.fullScreenIntentAllowed)
                        CompactPermChip(stringResource(R.string.perm_chip_overlay), perms.overlayAllowed)
                    }

                    if (missingRuntime.isNotEmpty()) {
                        Button(
                            onClick = { permissionLauncher.launch(missingRuntime) },
                            colors = ButtonDefaults.buttonColors(containerColor = AmberAccent, contentColor = ObsidianBg),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("request_all_permissions_button")
                        ) {
                            Icon(Icons.Filled.Security, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.settings_grant_phone_permissions, missingRuntime.size),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    if (!perms.notificationAccessGranted) {
                        OutlinedButton(
                            onClick = {
                                PermissionsHelper.openSettingsWithFallback(
                                    context,
                                    PermissionsHelper.buildNotificationListenerDetailIntent(context),
                                    notificationListFallback = true
                                )
                            },
                            border = BorderStroke(1.dp, AmberAccent),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("grant_notification_access_button")
                        ) {
                            Icon(Icons.Filled.NotificationsActive, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.settings_grant_notification_access), color = AmberAccent, style = MaterialTheme.typography.labelMedium)
                        }
                        if (oem.restrictedSettingsHintArabic.isNotBlank()) {
                            Text(
                                text = oem.restrictedSettingsHintArabic,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = { NotificationRelayService.sweepIfConnected() },
                            border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.65f)),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("sweep_active_notifications_button")
                        ) {
                            Icon(Icons.Filled.Sync, null, tint = EmeraldBright, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.settings_sweep_active_notifs, activeNotifs),
                                color = EmeraldBright,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    if (!perms.accessibilityCaptureGranted) {
                        OutlinedButton(
                            onClick = {
                                PermissionsHelper.openSettingsWithFallback(
                                    context,
                                    InstalledAppsHelper.buildAccessibilitySettingsIntent()
                                )
                            },
                            border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.8f)),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("grant_accessibility_access_button")
                        ) {
                            Icon(Icons.Filled.NotificationsActive, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                stringResource(R.string.settings_grant_accessibility_access),
                                color = AmberAccent,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    if (!perms.notificationPolicyGranted || !perms.overlayAllowed) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!perms.notificationPolicyGranted) {
                                OutlinedButton(
                                    onClick = {
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildNotificationPolicyAccessIntent(),
                                            notificationListFallback = true
                                        )
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("dnd_policy_button")
                                ) {
                                    Icon(Icons.Filled.DoNotDisturbOff, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        stringResource(R.string.perm_chip_dnd_policy),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!perms.overlayAllowed) {
                                OutlinedButton(
                                    onClick = {
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildOverlayPermissionIntent(context)
                                        )
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("overlay_permission_button")
                                ) {
                                    Icon(Icons.Filled.Layers, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        stringResource(R.string.perm_chip_overlay),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (!perms.exactAlarmAllowed || !perms.fullScreenIntentAllowed) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!perms.exactAlarmAllowed) {
                                OutlinedButton(
                                    onClick = {
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildExactAlarmSettingsIntent(context)
                                        )
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("exact_alarm_button")
                                ) {
                                    Icon(Icons.Filled.Alarm, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        stringResource(R.string.perm_chip_exact_alarm),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!perms.fullScreenIntentAllowed) {
                                OutlinedButton(
                                    onClick = {
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildFullScreenIntentSettingsIntent(context)
                                        )
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("full_screen_intent_button")
                                ) {
                                    Icon(Icons.Filled.ScreenLockPortrait, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        stringResource(R.string.perm_chip_full_screen),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (!perms.batteryOptimizationIgnored || !perms.autoRevokeWhitelisted) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!perms.batteryOptimizationIgnored) {
                                OutlinedButton(
                                    onClick = {
                                        val primary = BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context)
                                        val ok = runCatching { context.startActivity(primary); true }.getOrDefault(false)
                                        if (!ok) {
                                            val fallback = BackgroundImmunityHelper.buildBatteryOptimizationListIntent()
                                            val ok2 = runCatching { context.startActivity(fallback); true }.getOrDefault(false)
                                            if (!ok2) runCatching { context.startActivity(PermissionsHelper.buildAppDetailsSettingsIntent(context)) }
                                        }
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("battery_exempt_button")
                                ) {
                                    Icon(Icons.Filled.BatteryChargingFull, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        stringResource(R.string.settings_battery_restrictions),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (!perms.autoRevokeWhitelisted) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = BackgroundImmunityHelper.buildAutoRevokeWhitelistIntent(context)
                                        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                                        if (!ok) runCatching { context.startActivity(PermissionsHelper.buildAppDetailsSettingsIntent(context)) }
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("auto_revoke_whitelist_button")
                                ) {
                                    Icon(Icons.Filled.VerifiedUser, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        stringResource(R.string.perm_chip_auto_revoke),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (!perms.backgroundUnrestricted || !perms.backgroundDataAllowed) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!perms.backgroundUnrestricted) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(PermissionsHelper.buildAppDetailsSettingsIntent(context))
                                        }
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("unrestricted_bg_button")
                                ) {
                                    Text(
                                        stringResource(R.string.perm_chip_unrestricted_bg),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!perms.backgroundDataAllowed) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = BackgroundImmunityHelper.buildBackgroundDataWhitelistIntent(context)
                                        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                                        if (!ok) runCatching { context.startActivity(PermissionsHelper.buildAppDetailsSettingsIntent(context)) }
                                    },
                                    border = BorderStroke(1.dp, AmberAccent),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("bg_data_whitelist_button")
                                ) {
                                    Text(
                                        stringResource(R.string.perm_chip_bg_data),
                                        color = AmberAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { BackgroundImmunityHelper.openOemBackgroundSettings(context) },
                            border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("oem_background_settings_button")
                        ) {
                            Text(
                                stringResource(R.string.settings_auto_start, oem.manufacturerDisplay),
                                color = EmeraldBright,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { runCatching { context.startActivity(PermissionsHelper.buildAppDetailsSettingsIntent(context)) } },
                            border = BorderStroke(1.dp, ObsidianBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("open_app_settings_button")
                        ) {
                            Icon(Icons.Filled.Settings, null, tint = TextSecondary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(R.string.settings_system_settings),
                                color = TextSecondary,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IncomingSimSelector(state: MainUiState, onSelect: (Int) -> Unit, onRefreshPermissions: () -> Unit) {
    val selected = state.forwardingConfig.receiveSubscriptionId
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onRefreshPermissions()
    }
    Text(stringResource(R.string.settings_receive_sim), style = MaterialTheme.typography.labelLarge, color = TextPrimary)
    Text(
        ReceiveSimPolicy.describe(selected, state.activeSims),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
        modifier = Modifier.testTag("incoming_sim_active_choice")
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        CompactModeChip(stringResource(R.string.settings_all_sims), selected == ReceiveSimPolicy.ALL) { onSelect(ReceiveSimPolicy.ALL) }
        state.activeSims.forEach { sim ->
            CompactModeChip(stringResource(R.string.settings_sim_label, sim.slotIndex, sim.displayName), selected == sim.subscriptionId) {
                onSelect(sim.subscriptionId)
            }
        }
    }
    if (!state.permissions.readPhoneState) {
        TextButton(onClick = { permissionLauncher.launch(android.Manifest.permission.READ_PHONE_STATE) }) {
            Text(stringResource(R.string.settings_grant_sim_permission), color = EmeraldBright)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactSmsRuleCard(
    state: MainUiState,
    onAnalyzeSection: (String, SectionMatchMode) -> Unit,
    onSaveAndTestSmsRule: (Boolean, String, SectionMatchMode, String, String) -> Unit,
    onSetReceiveSubscriptionId: (Int) -> Unit,
    onRefreshPermissions: () -> Unit
) {
    val cfg = state.forwardingConfig
    var smsEnabled by rememberSaveable(cfg.smsForwardingEnabled) { mutableStateOf(cfg.smsForwardingEnabled) }
    var sectionInput by rememberSaveable(cfg.sectionName) { mutableStateOf(cfg.sectionName) }
    var selectedMode by rememberSaveable(cfg.matchMode) { mutableStateOf(cfg.matchMode) }
    var smsSampleSender by rememberSaveable { mutableStateOf("") }
    var smsSampleBody by rememberSaveable { mutableStateOf("") }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, if (cfg.isSmsSourceReady) EmeraldPrimary.copy(alpha = 0.5f) else ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.FilterAlt, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.settings_section_sms), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    val smsDirty = smsEnabled != cfg.smsForwardingEnabled ||
                        selectedMode != cfg.matchMode ||
                        (selectedMode != SectionMatchMode.ALL_SMS && sectionInput.trim() != cfg.sectionName)
                    VerifiedPill(verified = !cfg.smsForwardingEnabled || cfg.smsRuleVerified, dirty = smsDirty)
                }
                HisnSwitch(
                    checked = smsEnabled,
                    onCheckedChange = { smsEnabled = it },
                    modifier = Modifier.testTag("sms_source_switch")
                )
            }

            if (smsEnabled) {
                IncomingSimSelector(state, onSetReceiveSubscriptionId, onRefreshPermissions)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CompactModeChip(stringResource(R.string.match_mode_sender), selectedMode == SectionMatchMode.SENDER_ONLY) {
                        selectedMode = SectionMatchMode.SENDER_ONLY
                    }
                    CompactModeChip(stringResource(R.string.match_mode_sender_or_body), selectedMode == SectionMatchMode.SENDER_OR_BODY) {
                        selectedMode = SectionMatchMode.SENDER_OR_BODY
                    }
                    CompactModeChip(stringResource(R.string.match_mode_all_sms), selectedMode == SectionMatchMode.ALL_SMS) {
                        selectedMode = SectionMatchMode.ALL_SMS
                    }
                }

                if (selectedMode != SectionMatchMode.ALL_SMS) {
                    OutlinedTextField(
                        value = sectionInput,
                        onValueChange = { sectionInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("section_name_input"),
                        label = { Text(stringResource(R.string.settings_section_field_label), style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        trailingIcon = {
                            IconButton(
                                onClick = { onAnalyzeSection(sectionInput, selectedMode) },
                                enabled = !state.isAnalyzingInbox && sectionInput.isNotBlank(),
                                modifier = Modifier.testTag("analyze_section_button")
                            ) {
                                if (state.isAnalyzingInbox) {
                                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = EmeraldBright)
                                } else {
                                    Icon(
                                        Icons.Filled.Search,
                                        stringResource(R.string.settings_analyze_inbox),
                                        tint = EmeraldBright,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )

                    val analysis = state.sectionAnalysis
                    AnimatedVisibility(visible = analysis != null) {
                        if (analysis != null) {
                            Surface(
                                color = when {
                                    analysis.permissionError -> CrimsonContainer
                                    analysis.found -> EmeraldContainer
                                    else -> AmberContainer
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("section_analysis_result")
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    when {
                                        analysis.permissionError ->
                                            Text(
                                                stringResource(R.string.settings_grant_sms_first),
                                                color = CrimsonAlert,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        analysis.found ->
                                            Text(
                                                text = stringResource(
                                                    R.string.settings_inbox_matched,
                                                    analysis.matchedCount,
                                                    analysis.primaryMatchedSender ?: sectionInput
                                                ),
                                                color = EmeraldBright,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        else -> {
                                            Text(
                                                stringResource(R.string.settings_inbox_none, analysis.query),
                                                color = AmberAccent,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            if (analysis.suggestions.isNotEmpty()) {
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    analysis.suggestions.forEach { sug ->
                                                        AssistChip(
                                                            onClick = {
                                                                sectionInput = sug.senderAddress
                                                                onAnalyzeSection(sug.senderAddress, selectedMode)
                                                            },
                                                            label = {
                                                                Text(
                                                                    "${sug.senderAddress} (${sug.messageCount})",
                                                                    style = MaterialTheme.typography.labelMedium
                                                                )
                                                            },
                                                            colors = AssistChipDefaults.assistChipColors(labelColor = TextPrimary)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = smsSampleSender,
                            onValueChange = { smsSampleSender = it },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.settings_test_sender_label), style = MaterialTheme.typography.labelMedium) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldPrimary,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                        OutlinedTextField(
                            value = smsSampleBody,
                            onValueChange = { smsSampleBody = it },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.settings_test_body_label), style = MaterialTheme.typography.labelMedium) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldPrimary,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }
                }
            }

            Button(
                onClick = { onSaveAndTestSmsRule(smsEnabled, sectionInput, selectedMode, smsSampleSender, smsSampleBody) },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("save_section_button")
            ) {
                Text(
                    if (smsEnabled) stringResource(R.string.settings_sms_test_save) else stringResource(R.string.settings_sms_save_off),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactNotificationRuleCard(
    state: MainUiState,
    onLoadInstalledApps: () -> Unit,
    onSaveAndTestNotificationRule: (NotificationRuleDraft) -> Unit
) {
    val context = LocalContext.current
    val cfg = state.forwardingConfig
    var notifEnabled by rememberSaveable(cfg.notificationForwardingEnabled) { mutableStateOf(cfg.notificationForwardingEnabled) }
    var selectedPackages by remember(cfg.notificationPackages) { mutableStateOf(cfg.notificationPackages) }
    var captureAll by rememberSaveable(cfg.notificationCaptureAll) { mutableStateOf(cfg.notificationCaptureAll) }
    var captureOngoing by rememberSaveable(cfg.notificationCaptureOngoing) {
        mutableStateOf(cfg.notificationCaptureOngoing)
    }
    var notifMode by rememberSaveable(cfg.notificationFormatMode) { mutableStateOf(cfg.notificationFormatMode) }
    var notifPattern by rememberSaveable(cfg.notificationPattern) { mutableStateOf(cfg.notificationPattern) }
    var notifSampleTitle by rememberSaveable { mutableStateOf("") }
    var notifSampleBody by rememberSaveable { mutableStateOf("") }
    var showAppsPicker by remember { mutableStateOf(false) }

    if (showAppsPicker) {
        InstalledAppsPickerDialog(
            apps = state.installedApps,
            isLoading = state.isLoadingApps,
            initialSelected = selectedPackages,
            onDismiss = { showAppsPicker = false },
            onConfirm = { picked ->
                selectedPackages = picked
                showAppsPicker = false
            }
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, if (cfg.isNotificationSourceReady) EmeraldPrimary.copy(alpha = 0.5f) else ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.NotificationsActive, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.settings_section_notifications), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    val notifDirty = notifEnabled != cfg.notificationForwardingEnabled ||
                        selectedPackages != cfg.notificationPackages ||
                        captureAll != cfg.notificationCaptureAll ||
                        captureOngoing != cfg.notificationCaptureOngoing ||
                        notifMode != cfg.notificationFormatMode ||
                        (notifMode != NotificationFormatMode.ALL_FROM_APP && notifPattern.trim() != cfg.notificationPattern)
                    VerifiedPill(verified = !cfg.notificationForwardingEnabled || cfg.notificationRuleVerified, dirty = notifDirty)
                }
                HisnSwitch(
                    checked = notifEnabled,
                    onCheckedChange = { notifEnabled = it },
                    modifier = Modifier.testTag("notif_source_switch")
                )
            }

            if (notifEnabled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    CompactPermChip(
                        label = stringResource(R.string.perm_chip_notification_access),
                        granted = state.permissions.notificationAccessGranted
                    )
                    CompactPermChip(
                        label = stringResource(R.string.perm_chip_accessibility),
                        granted = state.permissions.accessibilityCaptureGranted
                    )
                }
                if (!state.permissions.notificationAccessGranted) {
                    OutlinedButton(
                        onClick = {
                            PermissionsHelper.openSettingsWithFallback(
                                context,
                                PermissionsHelper.buildNotificationListenerDetailIntent(context),
                                notificationListFallback = true
                            )
                        },
                        border = BorderStroke(1.dp, AmberAccent),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.settings_grant_notification_read), color = AmberAccent, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!state.permissions.accessibilityCaptureGranted) {
                    OutlinedButton(
                        onClick = {
                            PermissionsHelper.openSettingsWithFallback(
                                context,
                                InstalledAppsHelper.buildAccessibilitySettingsIntent()
                            )
                        },
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f)),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.settings_grant_accessibility_access), color = AmberAccent, style = MaterialTheme.typography.labelMedium)
                    }
                }

                // One switch for "read every app". While it is on, the selection below is ignored,
                // and the line under it says which mode the shop is in, so there is no guesswork.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_capture_all_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Text(
                            stringResource(R.string.settings_capture_all_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    HisnSwitch(
                        checked = captureAll,
                        onCheckedChange = { captureAll = it },
                        modifier = Modifier.testTag("capture_all_switch")
                    )
                }

                Text(
                    text = if (captureAll) {
                        stringResource(R.string.settings_capture_state_all)
                    } else if (selectedPackages.isEmpty()) {
                        stringResource(R.string.settings_capture_state_none)
                    } else {
                        stringResource(R.string.settings_capture_state_count, selectedPackages.size)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (captureAll || selectedPackages.isNotEmpty()) EmeraldBright else AmberAccent,
                    modifier = Modifier.testTag("capture_mode_label")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_capture_ongoing_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Text(
                            stringResource(R.string.settings_capture_ongoing_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    HisnSwitch(
                        checked = captureOngoing,
                        onCheckedChange = { captureOngoing = it },
                        modifier = Modifier.testTag("capture_ongoing_switch")
                    )
                }

                if (!captureAll) {
                    OutlinedButton(
                        onClick = {
                            onLoadInstalledApps()
                            showAppsPicker = true
                        },
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("pick_apps_button")
                    ) {
                        Icon(Icons.Filled.Apps, null, tint = EmeraldBright, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (selectedPackages.isEmpty()) {
                                stringResource(R.string.settings_pick_apps)
                            } else {
                                stringResource(R.string.settings_apps_count, selectedPackages.size)
                            },
                            color = EmeraldBright,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    if (selectedPackages.isNotEmpty()) {
                        val labelByPkg = remember(state.installedApps) { state.installedApps.associate { it.packageName to it.appLabel } }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            selectedPackages.forEach { pkg ->
                                AssistChip(
                                    onClick = { selectedPackages = selectedPackages - pkg },
                                    label = { Text("${labelByPkg[pkg] ?: pkg.substringAfterLast('.')} ✕", style = MaterialTheme.typography.labelMedium) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = EmeraldContainer, labelColor = EmeraldBright)
                                )
                            }
                        }
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CompactModeChip(stringResource(R.string.notif_mode_all), notifMode == NotificationFormatMode.ALL_FROM_APP) {
                        notifMode = NotificationFormatMode.ALL_FROM_APP
                    }
                    CompactModeChip(stringResource(R.string.notif_mode_keywords), notifMode == NotificationFormatMode.CONTAINS_KEYWORD) {
                        notifMode = NotificationFormatMode.CONTAINS_KEYWORD
                    }
                    CompactModeChip("Regex", notifMode == NotificationFormatMode.REGEX_PATTERN) { notifMode = NotificationFormatMode.REGEX_PATTERN }
                }

                if (notifMode != NotificationFormatMode.ALL_FROM_APP) {
                    OutlinedTextField(
                        value = notifPattern,
                        onValueChange = { notifPattern = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("notif_pattern_input"),
                        label = {
                            Text(
                                text = if (notifMode == NotificationFormatMode.REGEX_PATTERN) {
                                    stringResource(R.string.notif_pattern_hint_regex)
                                } else {
                                    stringResource(R.string.notif_pattern_hint_keywords)
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )

                    if (state.recentNotifications.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            state.recentNotifications.take(3).forEach { prev ->
                                AssistChip(
                                    onClick = {
                                        notifSampleTitle = prev.title
                                        notifSampleBody = prev.body
                                        if (prev.packageName !in selectedPackages) selectedPackages = selectedPackages + prev.packageName
                                    },
                                    label = {
                                        Text(
                                            text = "${prev.appLabel}: ${prev.title.ifBlank { prev.body }}",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = ObsidianSurfaceElevated, labelColor = TextPrimary)
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = notifSampleTitle,
                            onValueChange = { notifSampleTitle = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notif_sample_title_input"),
                            label = { Text(stringResource(R.string.settings_test_title_label), style = MaterialTheme.typography.labelMedium) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldPrimary,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                        OutlinedTextField(
                            value = notifSampleBody,
                            onValueChange = { notifSampleBody = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notif_sample_body_input"),
                            label = { Text(stringResource(R.string.settings_test_text_label), style = MaterialTheme.typography.labelMedium) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldPrimary,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }
                }
            }

            if (state.captureLog.isNotEmpty()) {
                Text(
                    stringResource(R.string.settings_recent_capture_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary
                )
                Text(
                    text = stringResource(
                        R.string.logs_capture_cap_label,
                        com.example.sms.NotificationCaptureLog.MAX_ENTRIES
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
                state.captureLog.take(6).forEach { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${entry.appLabel} · ${entry.reasonArabic()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (entry.forwarded) EmeraldBright else TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Button(
                onClick = {
                    onSaveAndTestNotificationRule(
                        NotificationRuleDraft(
                            enabled = notifEnabled,
                            selectedPackages = selectedPackages,
                            captureAll = captureAll,
                            captureOngoing = captureOngoing,
                            mode = notifMode,
                            pattern = notifPattern,
                            sampleTitle = notifSampleTitle,
                            sampleBody = notifSampleBody
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("save_notif_rule_button")
            ) {
                Text(
                    if (notifEnabled) stringResource(R.string.settings_notif_test_save) else stringResource(R.string.settings_notif_save_off),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactTargetAndBalanceCard(
    state: MainUiState,
    onSaveTargetPhoneAndSim: (String, Int, Boolean) -> Unit,
    onRunLiveSimTest: (String?, Int?) -> Unit
) {
    val cfg = state.forwardingConfig
    val simTest = state.simTestOutcome
    var targetPhoneInput by rememberSaveable(cfg.targetPhoneNumber) { mutableStateOf(cfg.targetPhoneNumber) }
    var selectedSubId by rememberSaveable(cfg.preferredSubscriptionId) { mutableIntStateOf(cfg.preferredSubscriptionId) }
    var includeHeader by rememberSaveable(cfg.includeSenderHeader) { mutableStateOf(cfg.includeSenderHeader) }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, if (cfg.targetVerified) EmeraldPrimary.copy(alpha = 0.5f) else ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.PhoneAndroid, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.settings_section_target), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                val targetDirty = targetPhoneInput.trim() != cfg.targetPhoneNumber ||
                    selectedSubId != cfg.preferredSubscriptionId ||
                    includeHeader != cfg.includeSenderHeader
                VerifiedPill(verified = cfg.targetVerified, dirty = targetDirty)
            }

            OutlinedTextField(
                value = targetPhoneInput,
                onValueChange = { targetPhoneInput = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("target_phone_input"),
                label = { Text(stringResource(R.string.settings_target_phone_label), style = MaterialTheme.typography.bodySmall) },
                placeholder = { Text("01012345678", style = MaterialTheme.typography.bodySmall) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldPrimary,
                    unfocusedBorderColor = ObsidianBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )

            if (state.activeSims.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (state.activeSims.size == 1) {
                        CompactModeChip(stringResource(R.string.settings_single_sim), selectedSubId == -1) { selectedSubId = -1 }
                    }
                    state.activeSims.forEach { sim ->
                        CompactModeChip("SIM ${sim.slotIndex}: ${sim.displayName}", selectedSubId == sim.subscriptionId) {
                            selectedSubId = sim.subscriptionId
                        }
                    }
                }
            }

            Text(
                text = SimSendTargetLabel.describe(selectedSubId, state.activeSims),
                style = MaterialTheme.typography.labelMedium,
                color = if (selectedSubId > 0) EmeraldBright else TextSecondary,
                modifier = Modifier.testTag("sim_send_target_label")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.settings_include_sender_header), style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                HisnSwitch(checked = includeHeader, onCheckedChange = { includeHeader = it })
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onSaveTargetPhoneAndSim(targetPhoneInput, selectedSubId, includeHeader) },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("save_target_phone_button")
                ) {
                    Text(stringResource(R.string.settings_test_and_save), style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = { onRunLiveSimTest(targetPhoneInput, selectedSubId) },
                    enabled = simTest.state != SimTestState.SENDING,
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("run_sim_test_button")
                ) {
                    if (simTest.state == SimTestState.SENDING) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = EmeraldBright)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_checking), color = EmeraldBright, style = MaterialTheme.typography.labelMedium)
                    } else {
                        Icon(Icons.AutoMirrored.Filled.Send, null, tint = EmeraldBright, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_check_balance), color = EmeraldBright, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            AnimatedVisibility(visible = simTest.state != SimTestState.IDLE) {
                val (bg, border, iconColor, icon) = when (simTest.state) {
                    SimTestState.SENT_OK, SimTestState.DELIVERED_OK ->
                        QuadResult(EmeraldContainer, EmeraldPrimary, EmeraldBright, Icons.Filled.CheckCircle)
                    SimTestState.FAILED ->
                        QuadResult(CrimsonContainer, CrimsonAlert, CrimsonAlert, Icons.Filled.Error)
                    else ->
                        QuadResult(AmberContainer, AmberAccent, AmberAccent, Icons.Filled.NetworkCheck)
                }
                Surface(
                    color = bg,
                    border = BorderStroke(1.dp, border.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sim_test_result_card")
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(icon, null, tint = iconColor, modifier = Modifier.size(15.dp))
                        Text(text = simTest.messageArabic, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledAppsPickerDialog(
    apps: List<InstalledAppInfo>,
    isLoading: Boolean,
    initialSelected: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var showSystemApps by rememberSaveable { mutableStateOf(false) }
    var tempSelected by remember(initialSelected) { mutableStateOf(initialSelected) }
    val filtered = remember(apps, query, showSystemApps) {
        InstalledAppsHelper.filterForPicker(apps, query, showSystemApps)
    }
    val hiddenSystemCount = remember(apps, query, showSystemApps) {
        if (showSystemApps) {
            0
        } else {
            InstalledAppsHelper.filterForPicker(apps, query, true).size - filtered.size
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        title = { Text(stringResource(R.string.settings_pick_apps_title), style = MaterialTheme.typography.titleMedium, color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_search_hint), style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldPrimary,
                        unfocusedBorderColor = ObsidianBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.settings_show_system_apps), style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    HisnSwitch(
                        checked = showSystemApps,
                        onCheckedChange = { showSystemApps = it },
                        modifier = Modifier.testTag("show_system_apps_toggle")
                    )
                }
                if (hiddenSystemCount > 0) {
                    Text(
                        stringResource(R.string.settings_hidden_system_apps, hiddenSystemCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextMuted
                    )
                }
                if (isLoading) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = EmeraldPrimary)
                    }
                } else if (filtered.isEmpty()) {
                    Text(
                        stringResource(R.string.settings_no_matching_apps),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            val checked = app.packageName in tempSelected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        tempSelected = if (checked) tempSelected - app.packageName else tempSelected + app.packageName
                                    }
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        tempSelected = if (checked) tempSelected - app.packageName else tempSelected + app.packageName
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = EmeraldPrimary)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        app.appLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(tempSelected) },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg)
            ) {
                Text(stringResource(R.string.settings_apply_count, tempSelected.size), style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = TextSecondary)
            }
        }
    )
}

@Composable
private fun VerifiedPill(verified: Boolean, dirty: Boolean = false) {
    val isOk = verified && !dirty
    Surface(
        color = if (isOk) EmeraldContainer else AmberContainer,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = when {
                dirty -> stringResource(R.string.settings_state_press_save)
                verified -> stringResource(R.string.settings_state_verified)
                else -> stringResource(R.string.settings_state_needs_test)
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (isOk) EmeraldBright else AmberAccent,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsDiagnosticBanner(
    diagnostic: SettingsChangeDiagnostic,
    onDismiss: () -> Unit,
    onRefreshPermissions: () -> Unit
) {
    val context = LocalContext.current
    val runtimeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshPermissions()
    }
    val (bg, border, accent, icon) = when (diagnostic.level) {
        DiagnosticLevel.SUCCESS -> DiagnosticStyle(EmeraldContainer, EmeraldPrimary, EmeraldBright, Icons.Filled.CheckCircle)
        DiagnosticLevel.WARNING -> DiagnosticStyle(AmberContainer, AmberAccent, AmberAccent, Icons.Filled.Warning)
        DiagnosticLevel.FAILED -> DiagnosticStyle(CrimsonContainer, CrimsonAlert, CrimsonAlert, Icons.Filled.Error)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = bg),
        border = BorderStroke(1.dp, border),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_diagnostic_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
                    Text(diagnostic.actionTitle, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.action_close), tint = TextSecondary, modifier = Modifier.size(16.dp))
                }
            }
            Text(diagnostic.summaryArabic, style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            diagnostic.details.forEach { detail ->
                Text("• $detail", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            if (diagnostic.actions.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    diagnostic.actions.forEach { action ->
                        OutlinedButton(
                            onClick = {
                                when (action) {
                                    DiagnosticAction.GRANT_SMS_PERMISSIONS ->
                                        runtimeLauncher.launch(
                                            arrayOf(
                                                android.Manifest.permission.RECEIVE_SMS,
                                                android.Manifest.permission.READ_SMS
                                            )
                                        )
                                    DiagnosticAction.GRANT_SEND_SMS ->
                                        runtimeLauncher.launch(arrayOf(android.Manifest.permission.SEND_SMS))
                                    DiagnosticAction.GRANT_PHONE_STATE ->
                                        runtimeLauncher.launch(arrayOf(android.Manifest.permission.READ_PHONE_STATE))
                                    DiagnosticAction.OPEN_NOTIFICATION_ACCESS ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildNotificationListenerDetailIntent(context),
                                            notificationListFallback = true
                                        )
                                    DiagnosticAction.OPEN_APP_INFO ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildAppDetailsSettingsIntent(context)
                                        )
                                    DiagnosticAction.OPEN_BATTERY_EXEMPT ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context),
                                            batteryFallback = true
                                        )
                                    DiagnosticAction.OPEN_BACKGROUND_DATA ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildBackgroundDataWhitelistIntent(context)
                                        )
                                    DiagnosticAction.OPEN_AUTO_REVOKE ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildAutoRevokeWhitelistIntent(context)
                                        )
                                    DiagnosticAction.OPEN_OEM_AUTOSTART ->
                                        BackgroundImmunityHelper.openOemBackgroundSettings(context)
                                    DiagnosticAction.OPEN_DATE_SETTINGS ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildDateSettingsIntent()
                                        )
                                }
                            },
                            border = BorderStroke(1.dp, accent),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("diag_action_${action.name}")
                        ) {
                            Text(
                                text = action.labelArabic,
                                style = MaterialTheme.typography.labelMedium,
                                color = accent
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactPermChip(label: String, granted: Boolean) {
    Surface(
        color = if (granted) EmeraldContainer else CrimsonContainer,
        border = BorderStroke(1.dp, if (granted) EmeraldPrimary.copy(alpha = 0.65f) else CrimsonAlert.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = null,
                tint = if (granted) EmeraldBright else CrimsonAlert,
                modifier = Modifier.size(11.dp)
            )
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        }
    }
}

@Composable
private fun CompactModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = EmeraldContainer,
            selectedLabelColor = EmeraldBright,
            containerColor = ObsidianSurfaceElevated,
            labelColor = TextSecondary
        )
    )
}

private data class DiagnosticStyle(
    val bg: androidx.compose.ui.graphics.Color,
    val border: androidx.compose.ui.graphics.Color,
    val accent: androidx.compose.ui.graphics.Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

private data class QuadResult<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun ChannelOption(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) }
    )
}

private fun openTelegramLink(context: android.content.Context, url: String) {
    if (url.isBlank()) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/**
 * Section 5: where the matched messages are delivered. SMS, Telegram, or both, from the same
 * queue. The Telegram destination is attached by support, so this card only shows the state
 * and runs the connect step.
 */
@Composable
internal fun CompactTelegramChannelCard(
    state: MainUiState,
    onSetChannelSelection: (ChannelSelection) -> Unit,
    onConnectTelegram: (String?) -> Unit,
    onConnectTelegramDirect: (String, String) -> Unit,
    onTestTelegram: () -> Unit
) {
    val context = LocalContext.current
    val cfg = state.forwardingConfig
    val allTelegramBots = remember(cfg.destinations) {
        cfg.destinations.filter { it.kind == DestinationKind.TELEGRAM && it.isComplete }
    }
    val enabledBots = remember(allTelegramBots) {
        allTelegramBots.filter { it.enabled }
    }
    val connected = enabledBots.isNotEmpty() || state.telegramConnected

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, if (connected) EmeraldPrimary.copy(alpha = 0.5f) else ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.AutoMirrored.Filled.Send, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.settings_section_telegram), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }

            Text(
                stringResource(R.string.settings_channel_hint),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                ChannelOption(stringResource(R.string.channel_sms_only), cfg.channelSelection == ChannelSelection.SMS_ONLY) {
                    onSetChannelSelection(ChannelSelection.SMS_ONLY)
                }
                ChannelOption(stringResource(R.string.channel_telegram_only), cfg.channelSelection == ChannelSelection.TELEGRAM_ONLY) {
                    onSetChannelSelection(ChannelSelection.TELEGRAM_ONLY)
                }
                ChannelOption(stringResource(R.string.channel_both), cfg.channelSelection == ChannelSelection.BOTH) {
                    onSetChannelSelection(ChannelSelection.BOTH)
                }
            }

            if (cfg.channelSelection.usesTelegram) {
                val distinctChats = enabledBots.map { it.chatId.trim().ifBlank { it.id } }.distinct().size
                val statusText = when {
                    enabledBots.size >= 2 ->
                        "متصل — ${enabledBots.size} بوت نشط (توزيع تلقائي وتحويل فوري)"
                    enabledBots.size == 1 ->
                        stringResource(R.string.settings_telegram_connected, enabledBots.first().displayLabel())
                    allTelegramBots.isNotEmpty() ->
                        "توجد ${allTelegramBots.size} بوتات موقوفة — فعّل بوت واحد على الأقل"
                    connected && state.telegramBotUsername.isNotBlank() ->
                        stringResource(
                            R.string.settings_telegram_connected_bot,
                            state.telegramDestinationLabel,
                            state.telegramBotUsername
                        )
                    connected -> stringResource(R.string.settings_telegram_connected, state.telegramDestinationLabel)
                    else -> stringResource(R.string.settings_telegram_not_connected)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (connected) EmeraldBright else AmberAccent
                )

                state.telegramStatusMessage?.let { message ->
                    Text(message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }

                if (connected) {
                    OutlinedButton(
                        onClick = onTestTelegram,
                        enabled = !state.isTestingTelegram,
                        border = BorderStroke(1.dp, EmeraldBright),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = when {
                                state.isTestingTelegram -> stringResource(R.string.settings_testing_channel)
                                distinctChats >= 2 -> "اختبار كل القنوات ($distinctChats)"
                                enabledBots.size >= 2 -> "اختبار مجموعة التوزيع (${enabledBots.size} بوت)"
                                else -> stringResource(R.string.settings_test_channel)
                            },
                            color = EmeraldBright,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    state.telegramTestMessage?.let { message ->
                        Text(message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }

                // Direct connect stays available even after bots are connected so shops can add
                // as many bots as they want without treating the first bot as a separate primary.
                var directToken by rememberSaveable { mutableStateOf("") }
                var directRouteChosen by rememberSaveable { mutableStateOf(false) }
                var knownBotCount by rememberSaveable { mutableIntStateOf(allTelegramBots.size) }
                LaunchedEffect(allTelegramBots.size) {
                    if (allTelegramBots.size > knownBotCount) {
                        directToken = ""
                    }
                    knownBotCount = allTelegramBots.size
                }

                Text(
                    text = if (connected) {
                        "إضافة بوت إضافي عبر التوكين (يتضاف مباشرة مع باقي البوتات)"
                    } else {
                        stringResource(R.string.settings_paste_bot_token_hint)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = directToken,
                    onValueChange = { directToken = it },
                    label = { Text(stringResource(R.string.settings_bot_token_short), style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("telegram_direct_token_input")
                )
                Button(
                    onClick = {
                        directRouteChosen = true
                        onConnectTelegramDirect(directToken, "")
                    },
                    enabled = !state.telegramBusy && directToken.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("telegram_direct_connect_button")
                ) {
                    if (state.telegramBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = ObsidianBg,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = if (connected) "تحقق وأضف البوت" else stringResource(R.string.settings_verify_and_save),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                if (!connected) {
                    Text(
                        stringResource(R.string.settings_start_bot_first_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberAccent
                    )
                }

                if (!connected && BuildConfig.LICENSE_GATE_ENABLED) {
                    Text(
                        stringResource(R.string.settings_two_steps_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    if (state.telegramStartLink.isNotBlank()) {
                        OutlinedButton(
                            onClick = { openTelegramLink(context, state.telegramStartLink) },
                            border = BorderStroke(1.dp, EmeraldBright),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.settings_open_bot_start), color = EmeraldBright, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Button(
                        onClick = { onConnectTelegram(null) },
                        enabled = !state.telegramBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        if (state.telegramBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = ObsidianBg,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.settings_verified_link_chat), style = MaterialTheme.typography.labelLarge)
                    }
                }

                if (state.telegramCandidates.isNotEmpty()) {
                    Text(
                        stringResource(R.string.settings_pick_chat_title),
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberAccent
                    )
                    state.telegramCandidates.forEach { candidate ->
                        OutlinedButton(
                            onClick = {
                                // Whichever route produced this list is the route that finishes it:
                                // a chat picked from the direct list must not be handed to the server
                                // call, which would look for a token that is not there.
                                if (TelegramConnectRoute.usesDirect(BuildConfig.LICENSE_GATE_ENABLED, directRouteChosen)) {
                                    onConnectTelegramDirect(directToken, candidate.chatId)
                                } else {
                                    onConnectTelegram(candidate.chatId)
                                }
                            },
                            border = BorderStroke(1.dp, ObsidianBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Text(candidate.label(), color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

/**
 * How long a stored message body is kept. The row stays and keeps its sender, status and times, so
 * the log still audits delivery; only the text that carries amounts and codes is cleared.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactRetentionCard(
    state: MainUiState,
    onSetRetentionDays: (Int) -> Unit
) {
    val days = state.forwardingConfig.bodyRetentionDays
    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.settings_retention_title),
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                stringResource(R.string.settings_retention_hint),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RetentionChoice.entries.forEach { choice ->
                    CompactModeChip(
                        label = stringResource(choice.labelRes),
                        selected = days == choice.days,
                        onClick = { onSetRetentionDays(choice.days) }
                    )
                }
            }
        }
    }
}

/** The choices a shop actually picks between; the policy clamps anything else. */
private enum class RetentionChoice(val days: Int, @StringRes val labelRes: Int) {
    ONE(1, R.string.retention_days_1),
    THREE(3, R.string.retention_days_3),
    WEEK(7, R.string.retention_days_7),
    MONTH(30, R.string.retention_days_30)
}

/**
 * One destination row, and the money-chat state that belongs to it.
 *
 * Split out so the emulator test can render it in both states: the badge is the only place she can
 * see that a chat is approved for money without pressing anything, so it is worth looking at.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DestinationRow(
    destination: DispatchDestination,
    moneyChatApproved: Boolean,
    onCommand: (DestinationCommand) -> Unit,
    activeSims: List<SimSlotInfo> = emptyList(),
    installedApps: List<InstalledAppInfo> = emptyList(),
    isLoadingApps: Boolean = false,
    onLoadInstalledApps: () -> Unit = {}
) {
    var showRoutingDialog by remember { mutableStateOf(false) }

    if (showRoutingDialog && destination.kind == DestinationKind.TELEGRAM) {
        BotRoutingDialog(
            destination = destination,
            activeSims = activeSims,
            installedApps = installedApps,
            isLoadingApps = isLoadingApps,
            onLoadInstalledApps = onLoadInstalledApps,
            onDismiss = { showRoutingDialog = false },
            onSave = { updated ->
                showRoutingDialog = false
                onCommand(DestinationCommand.UpdateRouting(updated))
            }
        )
    }

    // Compact icon-driven tile so 10+ bots stay readable with zero vertical text wrapping.
    Surface(
        color = ObsidianSurface,
        border = BorderStroke(
            1.dp,
            if (destination.enabled && destination.isComplete) EmeraldPrimary.copy(alpha = 0.35f) else ObsidianBorder
        ),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("destination_row_${destination.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = when {
                        !destination.isComplete -> Icons.Filled.Warning
                        destination.kind == DestinationKind.SMS -> Icons.Filled.PhoneAndroid
                        destination.enabled -> Icons.Filled.CheckCircle
                        else -> Icons.AutoMirrored.Filled.Send
                    },
                    contentDescription = null,
                    tint = when {
                        !destination.isComplete -> AmberAccent
                        destination.enabled -> EmeraldPrimary
                        else -> TextMuted
                    },
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (destination.kind == DestinationKind.SMS && destination.isComplete) {
                        "${destination.displayLabel()} · ${destination.phone}"
                    } else {
                        destination.displayLabel()
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                HisnSwitch(
                    checked = destination.enabled,
                    onCheckedChange = {
                        onCommand(DestinationCommand.SetEnabled(destination.id, it))
                    },
                    modifier = Modifier.testTag("destination_switch_${destination.id}")
                )
                IconButton(
                    onClick = { onCommand(DestinationCommand.Remove(destination.id)) },
                    modifier = Modifier.testTag("destination_remove_${destination.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = CrimsonAlert,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (destination.kind == DestinationKind.TELEGRAM) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FlowRow(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("destination_routing_badge_${destination.id}"),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val notifTag = when {
                            !destination.acceptNotifications -> null
                            destination.notificationPackageFilter.isNotEmpty() ->
                                "${destination.notificationPackageFilter.size}"
                            else -> "الكل"
                        }
                        if (notifTag != null) {
                            Surface(
                                color = ObsidianBg,
                                border = BorderStroke(1.dp, ObsidianBorder),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.NotificationsActive,
                                        contentDescription = "إشعارات التطبيقات",
                                        tint = if (destination.notificationPackageFilter.isNotEmpty()) EmeraldBright else TextSecondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = notifTag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        if (destination.acceptSms) {
                            Surface(
                                color = ObsidianBg,
                                border = BorderStroke(1.dp, ObsidianBorder),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Sms,
                                        contentDescription = "رسائل SMS",
                                        tint = if (destination.smsSectionFilter.isNotBlank()) EmeraldBright else TextSecondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = destination.smsSectionFilter.trim().ifBlank { "SMS" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (moneyChatApproved) {
                            Surface(
                                color = EmeraldContainer,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.testTag("destination_money_badge_${destination.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.VerifiedUser,
                                        contentDescription = stringResource(R.string.settings_money_chat_approved, destination.chatId),
                                        tint = EmeraldPrimary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "معتمد",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldBright,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onCommand(DestinationCommand.TestTelegram(destination.id)) },
                            enabled = destination.isComplete,
                            modifier = Modifier.testTag("destination_test_button_${destination.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NetworkCheck,
                                contentDescription = "اختبار هذا البوت",
                                tint = if (destination.isComplete) EmeraldBright else TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { showRoutingDialog = true },
                            modifier = Modifier.testTag("destination_routing_button_${destination.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "إعدادات التوجيه",
                                tint = EmeraldBright,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                val command = if (moneyChatApproved) {
                                    DestinationCommand.RevokeMoneyChat(destination.id)
                                } else {
                                    DestinationCommand.ApproveMoneyChat(destination.id)
                                }
                                onCommand(command)
                            },
                            modifier = Modifier.testTag("destination_money_action_${destination.id}")
                        ) {
                            Icon(
                                imageVector = if (moneyChatApproved) Icons.Filled.VerifiedUser else Icons.Outlined.VerifiedUser,
                                contentDescription = if (moneyChatApproved) {
                                    stringResource(R.string.settings_money_chat_revoke)
                                } else {
                                    stringResource(R.string.settings_money_chat_approve)
                                },
                                tint = if (moneyChatApproved) EmeraldPrimary else TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                val routingWarning = com.example.core.DestinationHealth.of(destination, emptySet())
                if (routingWarning != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 2.dp)
                            .testTag("destination_warning_${destination.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = AmberAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = routingWarning.arabic,
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberAccent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BotRoutingDialog(
    destination: DispatchDestination,
    activeSims: List<SimSlotInfo>,
    installedApps: List<InstalledAppInfo>,
    isLoadingApps: Boolean,
    onLoadInstalledApps: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (DispatchDestination) -> Unit
) {
    var acceptSms by remember(destination.id) { mutableStateOf(destination.acceptSms) }
    var smsSectionFilter by remember(destination.id) { mutableStateOf(destination.smsSectionFilter) }
    var smsMatchMode by remember(destination.id) { mutableStateOf(destination.smsMatchMode) }
    var smsReceiveSubId by remember(destination.id) { mutableStateOf(destination.smsReceiveSubId) }
    var acceptNotifications by remember(destination.id) { mutableStateOf(destination.acceptNotifications) }
    var notificationPackages by remember(destination.id) { mutableStateOf(destination.notificationPackageFilter) }
    var notificationPattern by remember(destination.id) { mutableStateOf(destination.notificationPatternFilter) }
    var showAppPicker by remember { mutableStateOf(false) }

    if (showAppPicker) {
        InstalledAppsPickerDialog(
            apps = installedApps,
            isLoading = isLoadingApps,
            initialSelected = notificationPackages,
            onDismiss = { showAppPicker = false },
            onConfirm = { picked ->
                notificationPackages = picked
                showAppPicker = false
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        title = {
            Text(
                text = "توجيه البوت: ${destination.displayLabel()}",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "خصص ما يصل لهذا البوت فقط. ترك الفلاتر فارغة يجعله يرث الإعداد العام.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("استقبال رسائل SMS", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    HisnSwitch(
                        checked = acceptSms,
                        onCheckedChange = { acceptSms = it },
                        modifier = Modifier.testTag("bot_routing_sms_switch")
                    )
                }

                if (acceptSms) {
                    OutlinedTextField(
                        value = smsSectionFilter,
                        onValueChange = { smsSectionFilter = it },
                        label = { Text("مرسل / صندوق SMS مخصص (اختياري)") },
                        placeholder = { Text("مثال: VF-Cash أو CIB") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bot_routing_sms_filter_input")
                    )

                    Text("وضع المطابقة لرسائل SMS:", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            null to "عام",
                            SectionMatchMode.SENDER_ONLY to "المرسل فقط",
                            SectionMatchMode.SENDER_OR_BODY to "المرسل أو النص",
                            SectionMatchMode.ALL_SMS to "كل SMS"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = smsMatchMode == mode,
                                onClick = { smsMatchMode = mode },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    Text("شريحة استقبال SMS:", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = smsReceiveSubId == DispatchDestination.INHERIT_RECEIVE_SIM,
                            onClick = { smsReceiveSubId = DispatchDestination.INHERIT_RECEIVE_SIM },
                            label = { Text("عام", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = smsReceiveSubId == -1,
                            onClick = { smsReceiveSubId = -1 },
                            label = { Text("كل الشرائح", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        activeSims.forEach { sim ->
                            FilterChip(
                                selected = smsReceiveSubId == sim.subscriptionId,
                                onClick = { smsReceiveSubId = sim.subscriptionId },
                                label = { Text("شريحة ${sim.slotIndex}", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = ObsidianBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("استقبال إشعارات التطبيقات", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    HisnSwitch(
                        checked = acceptNotifications,
                        onCheckedChange = { acceptNotifications = it },
                        modifier = Modifier.testTag("bot_routing_notif_switch")
                    )
                }

                if (acceptNotifications) {
                    OutlinedButton(
                        onClick = {
                            if (installedApps.isEmpty()) onLoadInstalledApps()
                            showAppPicker = true
                        },
                        border = BorderStroke(1.dp, ObsidianBorder),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("bot_routing_pick_apps_button")
                    ) {
                        Text(
                            text = if (notificationPackages.isEmpty()) {
                                "تحديد تطبيقات لهذا البوت فقط (حالياً: عام)"
                            } else {
                                "مقيد بـ ${notificationPackages.size} تطبيق (اضغط للتعديل)"
                            },
                            color = EmeraldBright,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    if (notificationPackages.isNotEmpty()) {
                        TextButton(
                            onClick = { notificationPackages = emptySet() },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("إلغاء التخصيص والعودة للتطبيقات العامة", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    OutlinedTextField(
                        value = notificationPattern,
                        onValueChange = { notificationPattern = it },
                        label = { Text("كلمة مفتاحية للإشعارات (اختياري)") },
                        placeholder = { Text("مثال: تحويل أو إيداع") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bot_routing_notif_keyword_input")
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        destination.copy(
                            acceptSms = acceptSms,
                            smsSectionFilter = smsSectionFilter.trim(),
                            smsMatchMode = smsMatchMode,
                            smsReceiveSubId = smsReceiveSubId,
                            acceptNotifications = acceptNotifications,
                            notificationPackageFilter = notificationPackages,
                            notificationPatternFilter = notificationPattern.trim()
                        )
                    )
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("bot_routing_save_button")
            ) {
                Text("حفظ التوجيه", color = EmeraldBright)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.action_cancel), color = TextSecondary)
            }
        }
    )
}
