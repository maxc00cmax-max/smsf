package com.example.ui.user

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.example.sms.NotificationScopeCoordinator
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TelegramContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.ChannelSelection
import com.example.data.NotificationRuleDraft
import com.example.data.SectionMatchMode
import com.example.sms.SetupCommandHelper
import com.example.ui.MainUiState
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsSubPage {
    HUB,
    SMS_SOURCE,
    NOTIFICATION_TARGET,
    DESTINATIONS,
    PERMISSIONS,
    MAINTENANCE
}

@Composable
fun SettingsHubCard(
    state: MainUiState,
    onOpenPage: (SettingsSubPage) -> Unit,
    onSendHealthReportToBots: (() -> Unit)? = null
) {
    val cfg = state.forwardingConfig
    val perms = state.permissions

    val activeBotsCount = cfg.destinations.count {
        it.kind == com.example.data.DestinationKind.TELEGRAM && it.enabled && it.isComplete
    }
    val scopedBotsCount = remember(cfg.destinations) {
        NotificationScopeCoordinator.scopedNotificationBots(cfg.destinations).size
    }
    val generalBotsCount = remember(cfg.destinations) {
        NotificationScopeCoordinator.generalNotificationBots(cfg.destinations).size
    }

    val permsDone = perms.allSystemImmunityGranted
    val sourceDone = (cfg.smsForwardingEnabled && cfg.isSmsSourceReady) ||
        (cfg.notificationForwardingEnabled && cfg.isNotificationSourceReady)
    val destDone = cfg.isDestinationReady
    val completedSteps = listOf(permsDone, sourceDone, destDone).count { it }
    val progress by animateFloatAsState(
        targetValue = completedSteps / 3f,
        label = "setup_progress"
    )

    val nextStep: Pair<SettingsSubPage, String>? = when {
        !permsDone -> SettingsSubPage.PERMISSIONS to "أكمل الصلاحيات وعدم الخمول"
        !sourceDone -> SettingsSubPage.NOTIFICATION_TARGET to "حدد الإشعارات أو رسائل SMS"
        !destDone -> SettingsSubPage.DESTINATIONS to "أضف بوت تليجرام أو رقم الاستقبال"
        else -> null
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(
            1.dp,
            if (completedSteps == 3) EmeraldPrimary.copy(alpha = 0.45f) else ObsidianBorder
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_hub_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "إعدادات التطبيق السريعة",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (completedSteps == 3) {
                            "الإعدادات الأساسية مكتملة وجاهزة للعمل"
                        } else {
                            "اتبع الخطوات بالترتيب لضبط التطبيق بسهولة"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Surface(
                    color = if (completedSteps == 3) EmeraldContainer else AmberContainer,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        text = "$completedSteps / 3 جاهز",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (completedSteps == 3) EmeraldBright else AmberAccent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                color = if (completedSteps == 3) EmeraldPrimary else TelegramBlue,
                trackColor = ObsidianSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .testTag("settings_setup_progress_bar")
            )

            if (nextStep != null) {
                Button(
                    onClick = { onOpenPage(nextStep.first) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = EmeraldOnPrimary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("hub_next_step_button")
                ) {
                    Text(
                        text = nextStep.second,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Surface(
                    color = EmeraldContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = EmeraldBright,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "كل الخطوات الأساسية جاهزة ✓ يمكنك تعديل أي قسم بالضغط عليه.",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmeraldBright,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            SettingsHubRow(
                stepBadge = "1",
                icon = Icons.Filled.Security,
                title = "الصلاحيات وعدم الخمول",
                subtitle = if (permsDone) {
                    "مكتملة (${perms.readinessPercent}%) — التطبيق محمي في الخلفية"
                } else {
                    "الجاهزية ${perms.readinessPercent}% — اضغط لاستكمال الأذونات الناقصة"
                },
                statusOk = permsDone,
                statusText = "${perms.readinessPercent}%",
                testTag = "hub_permissions_row",
                onClick = { onOpenPage(SettingsSubPage.PERMISSIONS) }
            )

            SettingsHubRow(
                stepBadge = "2",
                icon = Icons.Filled.FilterAlt,
                title = "رسائل SMS",
                subtitle = when {
                    !cfg.smsForwardingEnabled -> "متوقف حالياً"
                    cfg.matchMode == SectionMatchMode.ALL_SMS -> "يلتقط كل رسائل SMS"
                    else -> "المرسل المستهدف: ${cfg.sectionName.ifBlank { "لم يُحدد بعد" }}"
                },
                statusOk = !cfg.smsForwardingEnabled || cfg.isSmsSourceReady,
                statusText = if (cfg.isSmsSourceReady) "جاهز" else if (!cfg.smsForwardingEnabled) "متوقف" else "ناقص",
                testTag = "hub_sms_source_row",
                onClick = { onOpenPage(SettingsSubPage.SMS_SOURCE) }
            )

            val effectiveNotifPkgs = cfg.effectiveNotificationPackages()
            SettingsHubRow(
                stepBadge = "2",
                icon = Icons.Filled.NotificationsActive,
                title = "إشعارات التطبيقات",
                subtitle = when {
                    !cfg.notificationForwardingEnabled -> "متوقف حالياً"
                    cfg.notificationCaptureAll -> {
                        if (scopedBotsCount > 0 && generalBotsCount == 0) {
                            "كل التطبيقات (تحتاج بوت عام)"
                        } else {
                            "كل التطبيقات مفعّلة"
                        }
                    }
                    effectiveNotifPkgs.isEmpty() -> "اضغط لاختيار التطبيقات"
                    else -> "مخصص لـ ${effectiveNotifPkgs.size} تطبيق"
                },
                statusOk = !cfg.notificationForwardingEnabled || cfg.isNotificationSourceReady,
                statusText = if (cfg.isNotificationSourceReady) "جاهز" else if (!cfg.notificationForwardingEnabled) "متوقف" else "ناقص",
                testTag = "hub_notif_target_row",
                onClick = { onOpenPage(SettingsSubPage.NOTIFICATION_TARGET) }
            )

            val botsDetail = when {
                activeBotsCount == 0 -> cfg.destinationLabel()
                scopedBotsCount > 0 && generalBotsCount > 0 ->
                    "$activeBotsCount بوت ($scopedBotsCount مخصص + $generalBotsCount عام)"
                scopedBotsCount > 0 -> "$activeBotsCount بوت (مخصص لتطبيقات محددة)"
                else -> "$activeBotsCount بوت مفعّل • ${cfg.destinationLabel()}"
            }
            SettingsHubRow(
                stepBadge = "3",
                icon = Icons.AutoMirrored.Filled.Send,
                title = "البوتات والوجهات",
                subtitle = botsDetail,
                statusOk = destDone,
                statusText = if (activeBotsCount > 0) "$activeBotsCount بوت" else if (destDone) "جاهز" else "ناقص",
                testTag = "hub_destinations_row",
                onClick = { onOpenPage(SettingsSubPage.DESTINATIONS) }
            )

            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.7f))

            SettingsHubRow(
                stepBadge = null,
                icon = Icons.Filled.CleaningServices,
                title = "التنظيف والأمان والرمز السري",
                subtitle = "حفظ السجل ${cfg.bodyRetentionDays} يوم • تغيير PIN والقفل",
                statusOk = true,
                statusText = "إدارة",
                testTag = "hub_maintenance_row",
                onClick = { onOpenPage(SettingsSubPage.MAINTENANCE) }
            )

            if (activeBotsCount > 0 && onSendHealthReportToBots != null) {
                OutlinedButton(
                    onClick = onSendHealthReportToBots,
                    border = BorderStroke(1.dp, TelegramBlue.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("hub_wake_bots_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = null,
                        tint = TelegramBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "تنشيط البوتات وإرسال حالة التطبيق الآن",
                        color = TelegramBlue,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsHubRow(
    stepBadge: String?,
    icon: ImageVector,
    title: String,
    subtitle: String,
    statusOk: Boolean,
    statusText: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        color = ObsidianBg,
        border = BorderStroke(
            1.dp,
            if (statusOk) ObsidianBorder else AmberAccent.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = if (statusOk) EmeraldContainer else AmberContainer,
                shape = CircleShape,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (stepBadge != null) {
                        Text(
                            text = stepBadge,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (statusOk) EmeraldBright else AmberAccent
                        )
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (statusOk) EmeraldBright else AmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (statusOk) EmeraldBright else AmberAccent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                color = if (statusOk) EmeraldContainer else AmberContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (statusOk) EmeraldBright else AmberAccent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun UserSettingsSubPageScreen(
    page: SettingsSubPage,
    state: MainUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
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
    onSendHealthReportToBots: () -> Unit = {},
    onRunLiveSimTest: (String?, Int?) -> Unit,
    onDismissDiagnostic: () -> Unit,
    onEndSession: () -> Unit,
    onLockApp: () -> Unit = {},
    onChangePin: (String, String, String, (Boolean, String) -> Unit) -> Unit = { _, _, _, cb -> cb(false, "غير متاح") },
    onSwitchPage: (SettingsSubPage) -> Unit = {}
) {
    BackHandler { onBack() }

    val pageTitle = when (page) {
        SettingsSubPage.SMS_SOURCE -> "صندوق SMS والمرسل المستهدف"
        SettingsSubPage.NOTIFICATION_TARGET -> "التطبيق المستهدف والإشعارات"
        SettingsSubPage.DESTINATIONS -> "الوجهات وقنوات الإرسال"
        SettingsSubPage.PERMISSIONS -> "الصلاحيات ومنع التقييد"
        SettingsSubPage.MAINTENANCE -> "الحفظ والتنظيف والأمان"
        SettingsSubPage.HUB -> stringResource(R.string.app_name)
    }

    Scaffold(
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 10.dp)
            ) {
            Surface(
                color = ObsidianSurface,
                border = BorderStroke(1.dp, ObsidianBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("settings_subpage_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = TextPrimary
                        )
                    }
                    Text(
                        text = pageTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onRefreshPermissions,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("settings_subpage_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.action_refresh),
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (page != SettingsSubPage.MAINTENANCE) {
                val quickTabs = listOf(
                    SettingsSubPage.PERMISSIONS to "1. الصلاحيات",
                    SettingsSubPage.SMS_SOURCE to "2. SMS",
                    SettingsSubPage.NOTIFICATION_TARGET to "2. الإشعارات",
                    SettingsSubPage.DESTINATIONS to "3. البوتات"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickTabs.forEach { (tabPage, label) ->
                        val selected = tabPage == page
                        Surface(
                            color = if (selected) EmeraldPrimary else ObsidianSurface,
                            border = BorderStroke(
                                1.dp,
                                if (selected) EmeraldPrimary else ObsidianBorder
                            ),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { onSwitchPage(tabPage) }
                                .testTag("subpage_step_${tabPage.name.lowercase()}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) EmeraldOnPrimary else TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 18.dp)
            ) {
                if (state.settingsFrozen) {
                    item(key = "subpage_frozen") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AmberContainer),
                            border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_frozen_banner")
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("الإعدادات مقفولة", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                Text(
                                    text = "التطبيق اشتغل وبعت رسالة، فالتعديل اتقفل. الرسائل بتتحوّل زي ما هي والسجل شغال.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AmberAccent
                                )
                            }
                        }
                    }
                }

                val diag = state.settingsDiagnostic
                if (diag != null) {
                    item(key = "subpage_diag") {
                        SettingsDiagnosticBanner(
                            diagnostic = diag,
                            onDismiss = onDismissDiagnostic,
                            onRefreshPermissions = onRefreshPermissions
                        )
                    }
                }

                when (page) {
                    SettingsSubPage.SMS_SOURCE -> {
                        item(key = "sms_strict_note") {
                            InfoCalloutCard(
                                title = "التقاط فوري بدون تكرار",
                                body = "يرصد SMS مباشرة حتى لو تطبيق الرسائل مفتوح، وبنفس الفلتر والشريحة المحددة فقط."
                            )
                        }
                        item(key = "sms_rule_page") {
                            CompactSmsRuleCard(
                                state = state,
                                onAnalyzeSection = onAnalyzeSection,
                                onSaveAndTestSmsRule = onSaveAndTestSmsRule,
                                onSetReceiveSubscriptionId = onSetReceiveSubscriptionId,
                                onRefreshPermissions = onRefreshPermissions
                            )
                        }
                    }

                    SettingsSubPage.NOTIFICATION_TARGET -> {
                        item(key = "notif_strict_note") {
                            val cfg = state.forwardingConfig
                            val effectiveNotifPkgs = cfg.effectiveNotificationPackages()
                            InfoCalloutCard(
                                title = if (!cfg.notificationCaptureAll && effectiveNotifPkgs.isNotEmpty()) {
                                    "مقيد بـ ${effectiveNotifPkgs.size} تطبيق • بدون تكرار"
                                } else {
                                    "منع تكرار دائم للإشعارات"
                                },
                                body = "لا يعيد إرسال الإشعار نفسه حتى بعد إعادة تشغيل التطبيق. لتخصيص تطبيق لكل بوت، افتح «البوتات والوجهات»."
                            )
                        }
                        item(key = "notif_rule_page") {
                            CompactNotificationRuleCard(
                                state = state,
                                onLoadInstalledApps = onLoadInstalledApps,
                                onSaveAndTestNotificationRule = onSaveAndTestNotificationRule
                            )
                        }
                    }

                    SettingsSubPage.DESTINATIONS -> {
                        item(key = "destinations_routing_note") {
                            InfoCalloutCard(
                                title = "تعدد البوتات ونسخ الأرقام وزر التنشيط",
                                body = "خصّص لكل بوت تطبيقاته أو صندوق SMS الخاص به. الأرقام في تليجرام تظهر بالأزرق وتُنسخ بضغطة واحدة، وزر «حالة التطبيق / تنشيط» داخل البوت يوقظه إن نام أو يعيد لك حالة التطبيق."
                            )
                        }
                        item(key = "target_sim_page") {
                            CompactTargetAndBalanceCard(
                                state = state,
                                onSaveTargetPhoneAndSim = onSaveTargetPhoneAndSim,
                                onRunLiveSimTest = onRunLiveSimTest
                            )
                        }
                        item(key = "destinations_page") {
                            CompactDestinationsCard(
                                state = state,
                                onDestinationCommand = onDestinationCommand,
                                onLoadInstalledApps = onLoadInstalledApps,
                                onSendHealthReportToBots = onSendHealthReportToBots,
                                onTestTelegram = onTestTelegram
                            )
                        }
                        item(key = "telegram_channel_page") {
                            CompactTelegramChannelCard(
                                state = state,
                                onSetChannelSelection = onSetChannelSelection,
                                onConnectTelegram = onConnectTelegram,
                                onConnectTelegramDirect = onConnectTelegramDirect,
                                onTestTelegram = onTestTelegram
                            )
                        }
                    }

                    SettingsSubPage.PERMISSIONS -> {
                        item(key = "permissions_page") {
                            CompactPermissionsCard(
                                state = state,
                                onRefreshPermissions = onRefreshPermissions,
                                forceExpanded = true
                            )
                        }
                    }

                    SettingsSubPage.MAINTENANCE -> {
                        item(key = "app_pin_security_page") {
                            AppPinSecurityCard(
                                onLockApp = onLockApp,
                                onChangePin = onChangePin
                            )
                        }
                        item(key = "retention_page") {
                            CompactRetentionCard(
                                state = state,
                                onSetRetentionDays = onSetRetentionDays
                            )
                        }
                        item(key = "maintenance_cleanup_page") {
                            MaintenanceCleanupCard()
                        }
                        item(key = "emergency_plan_page") {
                            EmergencyPlanCard()
                        }
                        if (BuildConfig.LICENSE_GATE_ENABLED) {
                            item(key = "end_session_page") {
                                CompactEndSessionCard(onEndSession = onEndSession)
                            }
                        }
                    }

                    SettingsSubPage.HUB -> Unit
                }

                val prevNext = when (page) {
                    SettingsSubPage.PERMISSIONS -> null to (SettingsSubPage.SMS_SOURCE to "التالي: SMS")
                    SettingsSubPage.SMS_SOURCE ->
                        (SettingsSubPage.PERMISSIONS to "السابق: الصلاحيات") to (SettingsSubPage.NOTIFICATION_TARGET to "التالي: الإشعارات")
                    SettingsSubPage.NOTIFICATION_TARGET ->
                        (SettingsSubPage.SMS_SOURCE to "السابق: SMS") to (SettingsSubPage.DESTINATIONS to "التالي: البوتات")
                    SettingsSubPage.DESTINATIONS ->
                        (SettingsSubPage.NOTIFICATION_TARGET to "السابق: الإشعارات") to null
                    else -> null
                }
                if (prevNext != null) {
                    item(key = "subpage_step_footer") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            prevNext.first?.let { (target, label) ->
                                OutlinedButton(
                                    onClick = { onSwitchPage(target) },
                                    border = BorderStroke(1.dp, ObsidianBorder),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("subpage_prev_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(label, color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            prevNext.second?.let { (target, label) ->
                                Button(
                                    onClick = { onSwitchPage(target) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = EmeraldOnPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("subpage_next_button")
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelLarge)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } ?: run {
                                Button(
                                    onClick = onBack,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = EmeraldOnPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("subpage_done_button")
                                ) {
                                    Text("إنهاء والعودة للرئيسية", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun InfoCalloutCard(title: String, body: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = EmeraldContainer.copy(alpha = 0.65f)),
        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = EmeraldBright, fontWeight = FontWeight.Bold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
        }
    }
}

@Composable
private fun AppPinSecurityCard(
    onLockApp: () -> Unit,
    onChangePin: (String, String, String, (Boolean, String) -> Unit) -> Unit
) {
    var showChangeDialog by remember { mutableStateOf(false) }
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var pinFeedback by remember { mutableStateOf<String?>(null) }

    if (showChangeDialog) {
        AlertDialog(
            onDismissRequest = { showChangeDialog = false },
            containerColor = ObsidianSurface,
            title = {
                Text("تغيير الرقم السري", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = currentPin,
                        onValueChange = { currentPin = it.filter(Char::isDigit).take(6); pinFeedback = null },
                        label = { Text("الرقم السري الحالي") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("current_pin_input")
                    )
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it.filter(Char::isDigit).take(6); pinFeedback = null },
                        label = { Text("الرقم السري الجديد (٦ أرقام)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_pin_input")
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { confirmPin = it.filter(Char::isDigit).take(6); pinFeedback = null },
                        label = { Text("تأكيد الرقم الجديد") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("confirm_new_pin_input")
                    )
                    pinFeedback?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = CrimsonAlert)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onChangePin(currentPin, newPin, confirmPin) { ok, message ->
                            if (ok) {
                                currentPin = ""
                                newPin = ""
                                confirmPin = ""
                                pinFeedback = null
                                showChangeDialog = false
                            } else {
                                pinFeedback = message
                            }
                        }
                    },
                    enabled = currentPin.length == 6 && newPin.length == 6 && confirmPin.length == 6,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("confirm_change_pin_button")
                ) {
                    Text("حفظ الرقم")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showChangeDialog = false },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("cancel_change_pin_button")
                ) {
                    Text("إلغاء", color = TextSecondary)
                }
            }
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_pin_security_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(18.dp))
                Text("حماية التطبيق بالرقم السري", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }
            Text(
                text = "التطبيق محمي برقم سري مكون من ٦ أرقام من إنشائك. خدمة الالتقاط بالخلفية تستمر بالعمل حتى عند قفل الواجهة.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            OutlinedButton(
                onClick = {
                    currentPin = ""
                    newPin = ""
                    confirmPin = ""
                    pinFeedback = null
                    showChangeDialog = true
                },
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_change_pin_button")
            ) {
                Text("تغيير الرقم السري", color = EmeraldBright, style = MaterialTheme.typography.labelLarge)
            }
            Button(
                onClick = onLockApp,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_lock_now_button")
            ) {
                Text("قفل التطبيق الآن", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun MaintenanceCleanupCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusText by remember { mutableStateOf<String?>(null) }
    val copiedMsg = stringResource(R.string.gate_termux_copied)

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("maintenance_cleanup_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("تنظيف الملفات المؤقتة", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(
                text = com.example.core.StorageFootprint.read(
                    context,
                    rows = 0L
                ).arabic + " — مفيش أي رسالة بتتمسح.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Button(
                onClick = {
                    scope.launch {
                        val freed = withContext(Dispatchers.IO) {
                            SetupCommandHelper.clearTemporaryCache(context)
                        }
                        statusText = SetupCommandHelper.formatFreedBytesArabic(freed)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("maintenance_clear_cache_button")
            ) {
                Text("تنظيف الملفات المؤقتة الآن", style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(
                onClick = {
                    val ok = SetupCommandHelper.copyCommandToClipboard(context)
                    statusText = if (ok) copiedMsg else "تعذر النسخ إلى الحافظة."
                },
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("maintenance_copy_termux_button")
            ) {
                Text(stringResource(R.string.gate_copy_termux_cmd), color = EmeraldBright, style = MaterialTheme.typography.labelMedium)
            }
            if (statusText != null) {
                Text(
                    text = statusText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = EmeraldBright,
                    modifier = Modifier.testTag("maintenance_status_text")
                )
            }
        }
    }
}


/**
 * The emergency screen: what the app does after a failure, what stopped, and how to bring it back.
 *
 * She asked for the plan to be visible in the app rather than promised in a message, so the same
 * [RecoveryPlan] the code follows is rendered here, next to the live state of every feature the fault
 * guard can stop.
 */
@Composable
private fun EmergencyPlanCard() {
    val context = LocalContext.current
    var disabled by remember { mutableStateOf(com.example.core.FaultGuard.disabled(context)) }
    var lastCrash by remember { mutableStateOf(com.example.core.CrashGuard.lastCrash(context)) }
    var showPlan by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("emergency_plan_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("خطة الطوارئ", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(
                text = if (disabled.isEmpty()) {
                    "كل الأجزاء شغالة دلوقتي. مفيش جزء متوقف."
                } else {
                    "أجزاء متوقفة مؤقتاً: " + disabled.joinToString("، ") {
                        com.example.core.FaultGuard.Feature.arabic(it.feature)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (disabled.isEmpty()) EmeraldBright else AmberAccent,
                modifier = Modifier.testTag("emergency_state_text")
            )
            disabled.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = com.example.core.FaultGuard.Feature.arabic(item.feature) + ": " +
                            item.reason.ifBlank { "بدون تفصيل" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            com.example.core.FaultGuard.reEnable(context, item.feature, notify = false)
                            disabled = com.example.core.FaultGuard.disabled(context)
                        },
                        modifier = Modifier.testTag("emergency_reenable_${item.feature}")
                    ) {
                        Text("رجّعها", color = EmeraldBright)
                    }
                }
            }
            Text(
                text = com.example.core.BotHealth.arabic(context),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.testTag("emergency_bot_health_text")
            )
            val crash = lastCrash
            Text(
                text = if (crash == null) {
                    "مفيش وقوع مسجل للتطبيق."
                } else {
                    "آخر وقوع: " + java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US)
                        .format(java.util.Date(crash.atMs)) + " — " + crash.text
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.testTag("emergency_last_crash_text")
            )
            if (crash != null && crash.detail.isNotBlank()) {
                Text(
                    text = crash.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.testTag("emergency_last_crash_detail")
                )
            }
            TextButton(
                onClick = {
                    showPlan = !showPlan
                    disabled = com.example.core.FaultGuard.disabled(context)
                    lastCrash = com.example.core.CrashGuard.lastCrash(context)
                },
                modifier = Modifier.testTag("emergency_plan_toggle")
            ) {
                Text(
                    if (showPlan) "اخفاء الخطوات" else "اعرض الخطوات (٧ خطوات)",
                    color = EmeraldBright
                )
            }
            if (showPlan) {
                com.example.core.RecoveryPlan.steps.forEach { step ->
                    Column(modifier = Modifier.testTag("emergency_step")) {
                        Text(step.title, style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        Text(step.detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
        }
    }
}

