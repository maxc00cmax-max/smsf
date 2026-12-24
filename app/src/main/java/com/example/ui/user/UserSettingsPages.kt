package com.example.ui.user

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
    onOpenPage: (SettingsSubPage) -> Unit
) {
    val cfg = state.forwardingConfig
    val perms = state.permissions

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_hub_card")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "الإعدادات (كل قسم في صفحة مستقلة)",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
            SettingsHubRow(
                icon = Icons.Filled.FilterAlt,
                title = "صندوق SMS والمرسل المستهدف",
                subtitle = if (!cfg.smsForwardingEnabled) {
                    "متوقف"
                } else if (cfg.matchMode == SectionMatchMode.ALL_SMS) {
                    "كل الرسائل الواردة"
                } else {
                    cfg.sectionName.ifBlank { "اختر المرسل / الصندوق" }
                },
                statusOk = !cfg.smsForwardingEnabled || cfg.isSmsSourceReady,
                statusText = if (cfg.isSmsSourceReady) "جاهز" else if (!cfg.smsForwardingEnabled) "متوقف" else "يحتاج إعداد",
                testTag = "hub_sms_source_row",
                onClick = { onOpenPage(SettingsSubPage.SMS_SOURCE) }
            )
            SettingsHubRow(
                icon = Icons.Filled.NotificationsActive,
                title = "التطبيق المستهدف والإشعارات",
                subtitle = when {
                    !cfg.notificationForwardingEnabled -> "متوقف"
                    cfg.notificationCaptureAll -> "كل التطبيقات"
                    cfg.notificationPackages.isEmpty() -> "لم يُحدد تطبيق بعد"
                    else -> "مقيد بـ ${cfg.notificationPackages.size} تطبيق فقط"
                },
                statusOk = !cfg.notificationForwardingEnabled || cfg.isNotificationSourceReady,
                statusText = if (cfg.isNotificationSourceReady) "جاهز" else if (!cfg.notificationForwardingEnabled) "متوقف" else "يحتاج إعداد",
                testTag = "hub_notif_target_row",
                onClick = { onOpenPage(SettingsSubPage.NOTIFICATION_TARGET) }
            )
            SettingsHubRow(
                icon = Icons.AutoMirrored.Filled.Send,
                title = "الوجهات وقنوات الإرسال",
                subtitle = cfg.destinationLabel(),
                statusOk = cfg.isDestinationReady,
                statusText = if (cfg.isDestinationReady) "جاهز" else "يحتاج إعداد",
                testTag = "hub_destinations_row",
                onClick = { onOpenPage(SettingsSubPage.DESTINATIONS) }
            )
            SettingsHubRow(
                icon = Icons.Filled.Security,
                title = "الصلاحيات ومنع التقييد",
                subtitle = "الجاهزية ${perms.readinessPercent}%",
                statusOk = perms.allSystemImmunityGranted,
                statusText = "${perms.readinessPercent}%",
                testTag = "hub_permissions_row",
                onClick = { onOpenPage(SettingsSubPage.PERMISSIONS) }
            )
            SettingsHubRow(
                icon = Icons.Filled.CleaningServices,
                title = "الحفظ والتنظيف والأمان",
                subtitle = "احتفاظ ${cfg.bodyRetentionDays} يوم • تنظيف الملفات المؤقتة",
                statusOk = true,
                statusText = "إدارة",
                testTag = "hub_maintenance_row",
                onClick = { onOpenPage(SettingsSubPage.MAINTENANCE) }
            )
        }
    }
}

@Composable
private fun SettingsHubRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    statusOk: Boolean,
    statusText: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        color = ObsidianBg.copy(alpha = 0.55f),
        border = BorderStroke(
            1.dp,
            if (statusOk) ObsidianBorder else AmberAccent.copy(alpha = 0.55f)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (statusOk) EmeraldBright else AmberAccent,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                color = if (statusOk) EmeraldContainer else AmberContainer,
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusOk) EmeraldBright else AmberAccent,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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
    onEndSession: () -> Unit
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
                                title = "التقاط فوري حتى لو تطبيق الرسائل مفتوح",
                                body = "يرصد التطبيق صندوق الرسائل مباشرة بالإضافة للبث الفوري، مع منع تكرار أي رسالة بنفس المعرّف. عند اختيار شريحة أو مرسل/صندوق محدد فلن يُلتقط غيره."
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
                            InfoCalloutCard(
                                title = if (!cfg.notificationCaptureAll && cfg.notificationPackages.isNotEmpty()) {
                                    "وضع صارم: مقيد بـ ${cfg.notificationPackages.size} تطبيق فقط"
                                } else {
                                    "ملاحظة مهمة حول الإشعارات والتطبيقات المفتوحة"
                                },
                                body = "التقاط الإشعارات لا يكرّر نفس الإشعار ولا يعيد إرسال الرسائل القديمة في المحادثة. إذا كان تطبيق المحادثة مفتوحاً وأخفى النظام إشعاره من الستارة فلن يصل لأي قارئ إشعارات — أما رسائل SMS فتُلتقط مباشرة حتى لو تطبيق الرسائل مفتوح."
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
                                title = "توجيه مستقل لكل بوت + تنبيهات الحالة والفصل",
                                body = "يمكنك ربط كل بوت بمصدر محدد (مثلاً بوت لتطبيق معين وبوت آخر لصندوق SMS أو شريحة محددة). عند إيقاف أو حذف أي بوت تصله رسالة فصل أخيرة، وعند حدوث خطأ تصلك تنبيهات تلقائية أو عبر زر «حالة التطبيق» داخل البوت."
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
                                onSendHealthReportToBots = onSendHealthReportToBots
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
                        item(key = "retention_page") {
                            CompactRetentionCard(
                                state = state,
                                onSetRetentionDays = onSetRetentionDays
                            )
                        }
                        item(key = "maintenance_cleanup_page") {
                            MaintenanceCleanupCard()
                        }
                        if (BuildConfig.LICENSE_GATE_ENABLED) {
                            item(key = "end_session_page") {
                                CompactEndSessionCard(onEndSession = onEndSession)
                            }
                        }
                    }

                    SettingsSubPage.HUB -> Unit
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
                text = "يمسح ملفات الكاش المؤقتة فقط لتخفيف المساحة. لا يمس قاعدة البيانات أو الإعدادات أو السجل.",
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
