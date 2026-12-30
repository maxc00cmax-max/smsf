package com.example.ui.user

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.sms.SetupStepId
import com.example.sms.SetupStepState
import com.example.sms.UnifiedDashboardStatus
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TelegramContainer
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Clean 4-step guided Setup Wizard when configuration is incomplete, collapsing into calm
 * grouped executive settings rows once all 4 steps are ready.
 */
@Composable
fun SetupWizardAndSettingsCard(
    status: UnifiedDashboardStatus,
    onOpenPage: (SettingsSubPage) -> Unit,
    onRunSelfTest: () -> Unit,
    onWakeBotsNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    var forceShowWizard by remember { mutableStateOf(false) }
    val showWizard = !status.isSetupComplete || forceShowWizard
    val progress by animateFloatAsState(
        targetValue = status.completedStepsCount / 4f,
        label = "wizard_progress"
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showWizard) {
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(
                    1.dp,
                    if (status.isSetupComplete) EmeraldPrimary.copy(alpha = 0.4f) else TelegramBlue.copy(alpha = 0.35f)
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("setup_wizard_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "معالج الإعداد السريع",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (status.isSetupComplete) {
                                    "اكتملت جميع الخطوات الأساسية — يمكنك مراجعة أي خطوة."
                                } else {
                                    "4 خطوات بسيطة لضمان عمل التطبيق بثبات 24/7."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Surface(
                            color = if (status.isSetupComplete) EmeraldContainer else TelegramContainer,
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Text(
                                text = "${status.completedStepsCount} / 4",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (status.isSetupComplete) EmeraldBright else TelegramBlue,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { progress },
                        color = if (status.isSetupComplete) EmeraldPrimary else TelegramBlue,
                        trackColor = ObsidianSurfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .testTag("wizard_progress_bar")
                    )

                    status.setupSteps.forEach { step ->
                        WizardStepRow(
                            step = step,
                            onClick = {
                                when (step.id) {
                                    SetupStepId.PERMISSIONS -> onOpenPage(SettingsSubPage.PERMISSIONS)
                                    SetupStepId.SOURCES -> onOpenPage(SettingsSubPage.NOTIFICATION_TARGET)
                                    SetupStepId.BOTS -> onOpenPage(SettingsSubPage.DESTINATIONS)
                                    SetupStepId.VERIFY -> onRunSelfTest()
                                }
                            }
                        )
                    }

                    val currentStep = status.setupSteps.firstOrNull { it.isCurrent }
                    if (currentStep != null) {
                        Button(
                            onClick = {
                                when (currentStep.id) {
                                    SetupStepId.PERMISSIONS -> onOpenPage(SettingsSubPage.PERMISSIONS)
                                    SetupStepId.SOURCES -> onOpenPage(SettingsSubPage.NOTIFICATION_TARGET)
                                    SetupStepId.BOTS -> onOpenPage(SettingsSubPage.DESTINATIONS)
                                    SetupStepId.VERIFY -> onRunSelfTest()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldPrimary,
                                contentColor = EmeraldOnPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("wizard_continue_button")
                        ) {
                            Text(
                                text = "متابعة: ${currentStep.id.titleArabic}",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else if (forceShowWizard) {
                        TextButton(
                            onClick = { forceShowWizard = false },
                            modifier = Modifier
                                .align(Alignment.End)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("إخفاء المعالج", color = EmeraldBright)
                        }
                    }
                }
            }
        } else {
            Surface(
                color = EmeraldContainer,
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Verified,
                            contentDescription = null,
                            tint = EmeraldBright,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "الإعداد الأساسي مكتمل (4 / 4)",
                            style = MaterialTheme.typography.titleSmall,
                            color = EmeraldBright
                        )
                    }
                    TextButton(
                        onClick = { forceShowWizard = true },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("عرض المعالج", color = EmeraldBright)
                    }
                }
            }
        }

        // Grouped Executive Settings Directory
        Card(
            colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
            border = BorderStroke(1.dp, ObsidianBorder),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "أقسام الإعدادات",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
                )

                SettingsDirectoryRow(
                    icon = Icons.Filled.Security,
                    title = "الأذونات والحماية من النوم",
                    subtitle = "وصول الإشعارات، SMS، البطارية، واستقرار الخلفية",
                    onClick = { onOpenPage(SettingsSubPage.PERMISSIONS) },
                    testTag = "settings_row_permissions"
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 16.dp))
                SettingsDirectoryRow(
                    icon = Icons.Filled.NotificationsActive,
                    title = "قواعد إشعارات التطبيقات",
                    subtitle = "اختيار التطبيقات أو كل التطبيقات وفلاتر الكلمات",
                    onClick = { onOpenPage(SettingsSubPage.NOTIFICATION_TARGET) },
                    testTag = "settings_row_notifications"
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 16.dp))
                SettingsDirectoryRow(
                    icon = Icons.Filled.Sms,
                    title = "قواعد رسائل SMS",
                    subtitle = "اختيار المرسل أو الكلمة أو استقبال كل الرسائل",
                    onClick = { onOpenPage(SettingsSubPage.SMS_SOURCE) },
                    testTag = "settings_row_sms"
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 16.dp))
                SettingsDirectoryRow(
                    icon = Icons.AutoMirrored.Filled.Send,
                    title = "البوتات والوجهات (${status.activeBotsCount})",
                    subtitle = if (status.scopedBotsCount > 0 && status.generalBotsCount > 0) {
                        "${status.scopedBotsCount} مخصص + ${status.generalBotsCount} عام لكل التطبيقات"
                    } else if (status.scopedBotsCount > 0) {
                        "${status.scopedBotsCount} بوت مخصص لتطبيقات محددة"
                    } else {
                        "إدارة بوتات تليجرام وقنوات الإرسال"
                    },
                    onClick = { onOpenPage(SettingsSubPage.DESTINATIONS) },
                    testTag = "settings_row_destinations"
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 16.dp))
                SettingsDirectoryRow(
                    icon = Icons.Filled.Settings,
                    title = "الأمان، رمز PIN والصيانة",
                    subtitle = "تغيير رمز PIN، مدة حفظ السجل، وفحص القاعدة",
                    onClick = { onOpenPage(SettingsSubPage.MAINTENANCE) },
                    testTag = "settings_row_maintenance"
                )
            }
        }

        // Quick helper row: wake bots & self-test
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onWakeBotsNow,
                border = BorderStroke(1.dp, TelegramBlue.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("settings_wake_bots_button")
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
                    style = MaterialTheme.typography.labelLarge,
                    color = TelegramBlue
                )
            }

            OutlinedButton(
                onClick = onRunSelfTest,
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("settings_selftest_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.FilterAlt,
                    contentDescription = null,
                    tint = EmeraldBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "اختبار شامل",
                    style = MaterialTheme.typography.labelLarge,
                    color = EmeraldBright
                )
            }
        }
    }
}

@Composable
private fun WizardStepRow(
    step: SetupStepState,
    onClick: () -> Unit
) {
    val bg = when {
        step.isCurrent -> TelegramContainer.copy(alpha = 0.65f)
        step.completed -> EmeraldContainer.copy(alpha = 0.5f)
        else -> ObsidianSurfaceElevated.copy(alpha = 0.6f)
    }
    val border = when {
        step.isCurrent -> TelegramBlue.copy(alpha = 0.5f)
        step.completed -> EmeraldPrimary.copy(alpha = 0.3f)
        else -> ObsidianBorder.copy(alpha = 0.7f)
    }
    val circleColor = when {
        step.completed -> EmeraldPrimary
        step.isCurrent -> TelegramBlue
        else -> TextMuted.copy(alpha = 0.25f)
    }

    Surface(
        color = bg,
        border = BorderStroke(1.dp, border),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .testTag("wizard_step_${step.id.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = circleColor,
                modifier = Modifier.size(28.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (step.completed) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = EmeraldOnPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Text(
                            text = step.id.number.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (step.isCurrent) EmeraldOnPrimary else TextPrimary
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = step.id.titleArabic,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = if (step.isCurrent) FontWeight.Bold else FontWeight.SemiBold
                )
                Text(
                    text = step.subtitleArabic,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = null,
                tint = if (step.isCurrent) TelegramBlue else TextMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsDirectoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            color = ObsidianSurfaceElevated,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = EmeraldPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(20.dp)
        )
    }
}
