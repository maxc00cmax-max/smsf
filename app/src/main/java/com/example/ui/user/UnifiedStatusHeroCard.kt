package com.example.ui.user

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.sms.ReadinessIssue
import com.example.sms.UnifiedDashboardStatus
import com.example.sms.UnifiedPrimaryAction
import com.example.sms.UnifiedTone
import com.example.ui.components.HisnSwitch
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The ONE unified, honest status card on the Home tab.
 * Eliminates conflicting stacked banners: current live health owns the headline and accent,
 * while historical capture/delivery proof appears calmly as secondary context inside the card.
 */
@Composable
fun UnifiedStatusHeroCard(
    status: UnifiedDashboardStatus,
    forwardingEnabled: Boolean,
    successCount: Int,
    pendingCount: Int,
    undeliveredCount: Int,
    isBusy: Boolean,
    onToggleForwarding: (Boolean) -> Unit,
    onPrimaryAction: (UnifiedPrimaryAction) -> Unit,
    onFixIssue: ((ReadinessIssue) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showMoreIssues by remember { mutableStateOf(false) }
    var selectedIssue by remember { mutableStateOf<ReadinessIssue?>(null) }

    val targetContainer = when (status.tone) {
        UnifiedTone.HEALTHY_PROVEN -> EmeraldContainer
        UnifiedTone.ATTENTION -> AmberContainer
        UnifiedTone.CRITICAL -> CrimsonContainer
    }
    val targetAccent = when (status.tone) {
        UnifiedTone.HEALTHY_PROVEN -> EmeraldBright
        UnifiedTone.ATTENTION -> AmberAccent
        UnifiedTone.CRITICAL -> CrimsonAlert
    }
    val targetButtonBg = when (status.tone) {
        UnifiedTone.HEALTHY_PROVEN -> EmeraldPrimary
        UnifiedTone.ATTENTION -> AmberAccent
        UnifiedTone.CRITICAL -> CrimsonAlert
    }

    val containerColor by animateColorAsState(targetContainer, label = "hero_bg")
    val accentColor by animateColorAsState(targetAccent, label = "hero_accent")
    val buttonBg by animateColorAsState(targetButtonBg, label = "hero_btn")

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.42f)),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("unified_status_hero_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Tinted live status header
            Surface(
                color = containerColor,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = ObsidianSurface,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = when (status.tone) {
                                        UnifiedTone.HEALTHY_PROVEN -> Icons.Filled.Verified
                                        UnifiedTone.ATTENTION -> Icons.Filled.WarningAmber
                                        UnifiedTone.CRITICAL -> Icons.Filled.ErrorOutline
                                    },
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "${status.badgeArabic} • ${status.readinessPercent}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = accentColor
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (forwardingEnabled) "التحويل مفعل" else "متوقف",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (forwardingEnabled) EmeraldBright else TextSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                            HisnSwitch(
                                checked = forwardingEnabled,
                                onCheckedChange = onToggleForwarding,
                                modifier = Modifier.testTag("hero_forwarding_switch")
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = status.titleArabic,
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = status.summaryArabic,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }

                    Button(
                        onClick = { onPrimaryAction(status.primaryAction) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = buttonBg,
                            contentColor = EmeraldOnPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("hero_primary_action_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                color = EmeraldOnPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "جاري الفحص والإصلاح...",
                                style = MaterialTheme.typography.labelLarge
                            )
                        } else {
                            Icon(
                                imageVector = when (status.primaryAction) {
                                    UnifiedPrimaryAction.EnableForwarding -> Icons.Filled.PlayArrow
                                    UnifiedPrimaryAction.RunSelfTest -> Icons.Filled.CheckCircle
                                    else -> Icons.Filled.Build
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = status.primaryActionLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Clean metrics strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricCell(
                    label = "وصل",
                    value = successCount.toString(),
                    valueColor = EmeraldBright,
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "انتظار",
                    value = pendingCount.toString(),
                    valueColor = if (pendingCount > 0) AmberAccent else TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "لم يُسلّم",
                    value = undeliveredCount.toString(),
                    valueColor = if (undeliveredCount > 0) CrimsonAlert else TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "بوتات",
                    value = status.activeBotsCount.toString(),
                    valueColor = TelegramBlue,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.7f))

            // Calm historical proof line (never contradicts the headline!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = status.proofLineArabic,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (status.secondaryIssues.isNotEmpty()) {
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { showMoreIssues = !showMoreIssues }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("hero_more_issues_toggle"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ملاحظات إضافية (${status.secondaryIssues.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary
                    )
                    Icon(
                        imageVector = if (showMoreIssues) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                AnimatedVisibility(visible = showMoreIssues) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        status.secondaryIssues.forEach { issue ->
                            val issueFix = StatusFixPolicy.forIssue(issue)
                            Surface(
                                color = ObsidianSurfaceElevated,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ObsidianBorder.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { selectedIssue = issue }
                                    .testTag("hero_secondary_issue_${issue.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = issue.titleArabic,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = issue.detailArabic,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary
                                        )
                                    }
                                    if (issueFix.hasAction && onFixIssue != null) {
                                        Text(
                                            text = issue.fixLabelArabic,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = AmberAccent,
                                            fontWeight = FontWeight.Bold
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

    selectedIssue?.let { issue ->
        StatusFixDialog(
            fix = StatusFixPolicy.forIssue(issue),
            onAction = { onFixIssue?.invoke(issue) },
            onDismiss = { selectedIssue = null }
        )
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = ObsidianSurfaceElevated.copy(alpha = 0.7f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = valueColor,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted,
                maxLines = 1
            )
        }
    }
}
