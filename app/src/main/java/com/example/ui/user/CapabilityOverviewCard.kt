package com.example.ui.user

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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
    onToggle: (Capability, Boolean) -> Unit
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
                text = "القدرات الأربع",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = "كل قدرة بمفتاحها وحالتها الآن. الحالة تخبرك إن كانت تعمل فعلاً، لا إن كان المفتاح مفتوحاً فقط.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            states.forEach { state ->
                CapabilityRow(state = state, onToggle = { onToggle(state.capability, it) })
            }
        }
    }
}

@Composable
private fun CapabilityRow(state: CapabilityState, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("capability_row_${state.capability.name}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.padding(end = 8.dp)) {
            Text(
                text = arabicLabel(state.capability),
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary
            )
            Text(
                text = statusText(state),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor(state)
            )
        }
        Switch(
            checked = state.enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(checkedTrackColor = EmeraldBright),
            modifier = Modifier.testTag("capability_switch_${state.capability.name}")
        )
    }
}

private fun arabicLabel(capability: Capability): String = when (capability) {
    Capability.NOTIFICATIONS -> "قراءة الإشعارات من شريط الهاتف"
    Capability.SMS_INBOX -> "التقاط الرسائل الواردة"
    Capability.TELEGRAM -> "الإرسال إلى تيليجرام"
    Capability.SMS_DELIVERY -> "الإرسال برسالة SMS"
}

private fun statusText(state: CapabilityState): String = when {
    !state.enabled -> "متوقف"
    state.ready -> "جاهز ويعمل"
    else -> state.blockingReason ?: "غير جاهز"
}

@Composable
private fun statusColor(state: CapabilityState) = when {
    !state.enabled -> TextMuted
    state.ready -> EmeraldBright
    else -> AmberAccent
}
