package com.example.ui.user

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The four capabilities on one screen, each with its switch and its live state.
 *
 * A switch alone lies: it says "on" while a revoked permission means nothing is going out. Every
 * row therefore shows one of three things - stopped, ready, or the single reason it is not working
 * yet - so a shop owner can see the difference between "I turned it off" and "it is broken".
 */
@Composable
fun CapabilityOverviewCard(
    states: List<CapabilityState>,
    onToggle: (Capability, Boolean) -> Unit,
    onFix: ((Capability) -> Unit)? = null,
    settingsLocked: Boolean = false
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("capability_overview_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.capability_card_title),
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = stringResource(R.string.capability_card_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            if (settingsLocked) {
                Text(
                    text = "الإعدادات مقفولة (النسخة الأوفلاين) — تعديل المفاتيح يتطلب توكين الأدمن.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberAccent
                )
            }
            states.forEach { state ->
                CapabilityRow(
                    state = state,
                    onToggle = { onToggle(state.capability, it) },
                    onFix = onFix?.let { handler -> { handler(state.capability) } }
                )
            }
        }
    }
}

@Composable
private fun CapabilityRow(
    state: CapabilityState,
    onToggle: (Boolean) -> Unit,
    onFix: (() -> Unit)? = null
) {
    var showFix by remember { mutableStateOf(false) }
    val label = arabicLabel(state.capability)
    val status = statusText(state)
    val fix = StatusFixPolicy.forCapability(label, status, state.display)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("capability_row_${state.capability.name}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .padding(end = 8.dp)
                .clickable(enabled = fix.clickable) { showFix = true }
                .testTag("capability_status_${state.capability.name}"),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary
            )
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                color = statusColor(state),
                maxLines = 3
            )
        }
        if (state.needsAttention && onFix != null) {
            TextButton(
                onClick = onFix,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("capability_fix_${state.capability.name}")
            ) {
                Text(
                    text = stringResource(R.string.action_fix),
                    style = MaterialTheme.typography.labelMedium,
                    color = AmberAccent
                )
            }
        }
        Switch(
            checked = state.enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(checkedTrackColor = EmeraldBright),
            modifier = Modifier.testTag("capability_switch_${state.capability.name}")
        )
    }

    if (showFix) {
        StatusFixDialog(
            fix = fix,
            onAction = { onFix?.invoke() },
            onDismiss = { showFix = false }
        )
    }
}

@Composable
private fun arabicLabel(capability: Capability): String = when (capability) {
    Capability.NOTIFICATIONS -> stringResource(R.string.capability_notifications)
    Capability.SMS_INBOX -> stringResource(R.string.capability_sms_inbox)
    Capability.TELEGRAM -> stringResource(R.string.capability_telegram)
    Capability.SMS_DELIVERY -> stringResource(R.string.capability_sms_delivery)
}

@Composable
private fun statusText(state: CapabilityState): String {
    val detail = state.proofDetailArabic.orEmpty()
    return when (state.display) {
        CapabilityDisplay.OFF -> stringResource(R.string.capability_state_off)
        CapabilityDisplay.BLOCKED -> state.blockingReason
            ?: state.proofDetailArabic
            ?: stringResource(R.string.capability_state_unknown)
        CapabilityDisplay.PROVEN -> join(
            stringResource(R.string.capability_state_proven),
            detail
        )
        CapabilityDisplay.UNPROVEN -> join(
            stringResource(R.string.capability_state_unproven),
            detail
        )
    }
}

private fun join(head: String, detail: String): String =
    if (detail.isBlank()) head else "$head • $detail"

@Composable
private fun statusColor(state: CapabilityState) = when (state.display) {
    CapabilityDisplay.OFF -> TextMuted
    CapabilityDisplay.PROVEN -> EmeraldBright
    CapabilityDisplay.BLOCKED, CapabilityDisplay.UNPROVEN -> AmberAccent

}
