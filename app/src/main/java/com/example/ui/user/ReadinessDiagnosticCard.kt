package com.example.ui.user

import android.Manifest
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sms.AppReadinessReport
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.PermissionsHelper
import com.example.sms.ReadinessFixTarget
import com.example.sms.ReadinessSeverity
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Compact, honest readiness card showing every real reason messages might not arrive
 * (including lock-screen survival, live notification binding, rules, destinations, and internet)
 * with direct one-tap fixes and live rebind/recovery.
 */
@Composable
fun ReadinessDiagnosticCard(
    report: AppReadinessReport,
    isRunningDiagnostic: Boolean,
    onRunFullDiagnostic: () -> Unit,
    onToggleForwarding: (Boolean) -> Unit,
    onOpenPage: (SettingsSubPage) -> Unit,
    onRequestPermissions: (Array<String>) -> Unit,
    onRequeueNotDelivered: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onRunSelfTest: () -> Unit = onRunFullDiagnostic,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var fixDialogIssue by remember { mutableStateOf<com.example.sms.ReadinessIssue?>(null) }
    val container = when {
        report.hasCriticalBlocker -> CrimsonContainer
        report.issues.isNotEmpty() -> AmberContainer
        else -> EmeraldContainer
    }
    val borderColor = when {
        report.hasCriticalBlocker -> CrimsonAlert.copy(alpha = 0.65f)
        report.issues.isNotEmpty() -> AmberAccent.copy(alpha = 0.6f)
        else -> EmeraldPrimary.copy(alpha = 0.55f)
    }
    val accent = when {
        report.hasCriticalBlocker -> CrimsonAlert
        report.issues.isNotEmpty() -> AmberAccent
        else -> EmeraldBright
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("readiness_diagnostic_card")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = when {
                            report.hasCriticalBlocker -> Icons.Filled.Error
                            report.issues.isNotEmpty() -> Icons.Filled.Warning
                            else -> Icons.Filled.CheckCircle
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = if (report.hasCriticalBlocker) {
                                "أسباب تمنع وصول الرسائل (${report.criticalCount})"
                            } else if (report.issues.isNotEmpty()) {
                                "تنبيهات استقرار (${report.warningCount})"
                            } else {
                                "فحص التشغيل الشامل"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = report.summaryArabic,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (report.hasCriticalBlocker) CrimsonAlert else TextSecondary
                        )
                    }
                }
                OutlinedButton(
                    onClick = onRunFullDiagnostic,
                    enabled = !isRunningDiagnostic,
                    border = BorderStroke(1.dp, borderColor),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("run_full_diagnostic_button")
                ) {
                    Icon(Icons.Filled.Refresh, null, tint = accent, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isRunningDiagnostic) "جاري الفحص" else "فحص وإصلاح",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                }
            }

            report.issues.take(5).forEach { issue ->
                Surface(
                    color = ObsidianBg.copy(alpha = 0.78f),
                    border = BorderStroke(
                        1.dp,
                        if (issue.severity == ReadinessSeverity.CRITICAL) {
                            CrimsonAlert.copy(alpha = 0.45f)
                        } else {
                            AmberAccent.copy(alpha = 0.4f)
                        }
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("readiness_issue_${issue.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = issue.titleArabic,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (issue.severity == ReadinessSeverity.CRITICAL) CrimsonAlert else TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = issue.detailArabic,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        if (issue.fixTarget != ReadinessFixTarget.NONE) {
                            TextButton(
                                onClick = { fixDialogIssue = issue },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("readiness_fix_${issue.id}")
                            ) {
                                Text(
                                    text = issue.fixLabelArabic,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (issue.severity == ReadinessSeverity.CRITICAL) CrimsonAlert else AmberAccent,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else {
                            // No one-tap repair for this line: it says so instead of offering a button
                            // that would jump somewhere unrelated.
                            Text(
                                text = StatusFixPolicy.NO_ACTION_SUFFIX,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                modifier = Modifier.testTag("readiness_nofix_${issue.id}")
                            )
                        }
                    }
                }
            }
            if (report.issues.size > 5) {
                Text(
                    text = "توجد ${report.issues.size - 5} ملاحظة إضافية — أصلح العناصر بالأعلى أولاً ثم اضغط فحص وإصلاح.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        }
    }

    // The tap explains first, then jumps: what is in the way, why the message did not go out
    // because of it, and the one step that clears it.
    fixDialogIssue?.let { issue ->
        StatusFixDialog(
            fix = StatusFixPolicy.forIssue(issue),
            onAction = {
                when (issue.fixTarget) {
                                    ReadinessFixTarget.ENABLE_FORWARDING -> onToggleForwarding(true)
                                    ReadinessFixTarget.SMS_SOURCE_PAGE -> onOpenPage(SettingsSubPage.SMS_SOURCE)
                                    ReadinessFixTarget.NOTIFICATION_TARGET_PAGE -> onOpenPage(SettingsSubPage.NOTIFICATION_TARGET)
                                    ReadinessFixTarget.DESTINATIONS_PAGE -> onOpenPage(SettingsSubPage.DESTINATIONS)
                                    ReadinessFixTarget.PERMISSIONS_PAGE -> onOpenPage(SettingsSubPage.PERMISSIONS)
                                    ReadinessFixTarget.GRANT_SMS_PERMISSIONS -> onRequestPermissions(
                                        arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
                                    )
                                    ReadinessFixTarget.GRANT_SEND_SMS -> onRequestPermissions(
                                        arrayOf(Manifest.permission.SEND_SMS)
                                    )
                                    ReadinessFixTarget.GRANT_PHONE_STATE -> onRequestPermissions(
                                        arrayOf(Manifest.permission.READ_PHONE_STATE)
                                    )
                                    ReadinessFixTarget.OPEN_NOTIFICATION_ACCESS ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildNotificationListenerDetailIntent(context),
                                            notificationListFallback = true
                                        )
                                    ReadinessFixTarget.REBIND_LISTENER -> onRunFullDiagnostic()
                                    ReadinessFixTarget.OPEN_APP_INFO ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildAppDetailsSettingsIntent(context)
                                        )
                                    ReadinessFixTarget.OPEN_BATTERY_EXEMPT ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context),
                                            batteryFallback = true
                                        )
                                    ReadinessFixTarget.OPEN_BACKGROUND_DATA ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildBackgroundDataWhitelistIntent(context)
                                        )
                                    ReadinessFixTarget.OPEN_AUTO_REVOKE ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildAutoRevokeWhitelistIntent(context)
                                        )
                                    ReadinessFixTarget.OPEN_OEM_AUTOSTART ->
                                        BackgroundImmunityHelper.openOemBackgroundSettings(context)
                                    ReadinessFixTarget.OPEN_DATE_SETTINGS ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildDateSettingsIntent()
                                        )
                                    ReadinessFixTarget.RETRY_DROPPED -> onRequeueNotDelivered()
                                    ReadinessFixTarget.RUN_SELF_TEST -> onRunSelfTest()
                                    ReadinessFixTarget.NONE -> onRefreshPermissions()
                }
            },
            onDismiss = { fixDialogIssue = null }
        )
    }
}
