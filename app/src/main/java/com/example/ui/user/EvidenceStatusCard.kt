package com.example.ui.user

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
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sms.ProofState
import com.example.sms.ProofVerdict
import com.example.sms.SelfTestReport
import com.example.sms.SelfTestStageResult
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * What actually happened, in four lines, and a button that makes it happen.
 *
 * This card exists because the app used to answer "is it working?" from the settings screen. Every
 * line here is a timestamp written by the pipeline itself: the last notification captured, the last
 * message Telegram accepted, the last failure with its reason, and whether the queue is moving. When
 * there is no timestamp the line says so - "لم يُثبت" - instead of borrowing the switch's optimism.
 */
@Composable
fun EvidenceStatusCard(
    capture: ProofVerdict,
    delivery: ProofVerdict,
    queue: ProofVerdict,
    isRunningSelfTest: Boolean,
    lastReport: SelfTestReport?,
    onRunSelfTest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val overall = when {
        capture.state == ProofState.FAILED || delivery.state == ProofState.FAILED -> ProofState.FAILED
        capture.proven && delivery.proven -> ProofState.PROVEN
        capture.state == ProofState.STALE || delivery.state == ProofState.STALE -> ProofState.STALE
        else -> ProofState.UNKNOWN
    }
    val accent = colorFor(overall)
    // "No proof yet" is not a failure and has no system screen behind it, so the tap explains what
    // the card is missing and runs the one thing that produces proof.
    var showFix by remember { mutableStateOf(false) }
    val fix = StatusFixPolicy.forEvidence(overall, capture, delivery)
    // A VPN is part of the path, so it is part of the picture: a slow send with the tunnel up reads
    // differently from a slow send without it.
    val vpnContext = LocalContext.current
    val vpnActive = remember(vpnContext) { com.example.core.VpnDetector.isActive(vpnContext) }
    val title = when (overall) {
        ProofState.PROVEN -> "الالتقاط والإرسال مُثبتان"
        ProofState.FAILED -> "هناك فشل مؤكد في المسار"
        ProofState.STALE -> "لا يوجد دليل حديث"
        ProofState.UNKNOWN -> "لا يوجد دليل بعد — لم يُثبت العمل"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("evidence_status_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(enabled = fix.clickable) { showFix = true }
                        .testTag("evidence_status_title"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = when (overall) {
                            ProofState.PROVEN -> Icons.Filled.CheckCircle
                            ProofState.FAILED -> Icons.Filled.Error
                            ProofState.STALE -> Icons.Filled.Warning
                            ProofState.UNKNOWN -> Icons.Filled.HelpOutline
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (vpnActive) "$title • VPN شغال" else title,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onRunSelfTest,
                    enabled = !isRunningSelfTest,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("run_self_test_button")
                ) {
                    Text(
                        text = if (isRunningSelfTest) "جاري الاختبار" else "اختبار شامل",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                }
            }

            EvidenceRow(
                label = "آخر إشعار تم التقاطه",
                verdict = capture,
                testTag = "evidence_capture"
            )
            EvidenceRow(
                label = "آخر إرسال ناجح",
                verdict = delivery,
                testTag = "evidence_delivery"
            )
            EvidenceRow(
                label = "الطابور",
                verdict = queue,
                testTag = "evidence_queue"
            )

            if (lastReport != null) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "نتيجة آخر اختبار شامل",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    lastReport.stages.forEach { result ->
                        StageRow(result)
                    }
                    Text(
                        text = lastReport.summaryArabic(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colorFor(
                            if (lastReport.allPassed) ProofState.PROVEN else ProofState.FAILED
                        )
                    )
                }
            }
        }
    }

    if (showFix) {
        StatusFixDialog(
            fix = fix,
            onAction = onRunSelfTest,
            onDismiss = { showFix = false }
        )
    }
}

@Composable
private fun EvidenceRow(label: String, verdict: ProofVerdict, testTag: String) {
    val accent = colorFor(verdict.state)
    Column(modifier = Modifier.fillMaxWidth().testTag(testTag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "$label: ",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
            Text(
                text = verdict.headlineArabic,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (verdict.detailArabic.isNotBlank()) {
            Text(
                text = verdict.detailArabic,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun StageRow(result: SelfTestStageResult) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (result.passed) Icons.Filled.CheckCircle else Icons.Filled.Error,
            contentDescription = null,
            tint = if (result.passed) EmeraldBright else CrimsonAlert,
            modifier = Modifier.size(12.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "${result.stage.labelArabic}: ${result.detailArabic}",
            style = MaterialTheme.typography.labelSmall,
            color = if (result.passed) TextSecondary else CrimsonAlert
        )
    }
}

private fun colorFor(state: ProofState): Color = when (state) {
    ProofState.PROVEN -> EmeraldBright
    ProofState.FAILED -> CrimsonAlert
    ProofState.STALE -> AmberAccent
    ProofState.UNKNOWN -> AmberAccent
}
