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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.security.HeartbeatDecision
import com.example.security.LicenseHeartbeatPolicy
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.InstalledAppsHelper
import com.example.sms.PermissionsHelper
import com.example.ui.FormatUtils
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
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

fun LazyListScope.userHeroSection(
    state: MainUiState,
    successCount: Int,
    pendingCount: Int,
    onToggleForwarding: (Boolean) -> Unit,
    onRunLiveSimTest: (String?, Int?) -> Unit,
    onDismissUrgentAlert: () -> Unit,
    onRetryDispatch: (Long) -> Unit,
    readinessPercent: Int? = null
) {
    val alert = state.urgentFailureAlert
    if (alert != null) {
        item(key = "urgent_alert") {
            Card(
                colors = CardDefaults.cardColors(containerColor = CrimsonContainer),
                border = BorderStroke(1.2.dp, CrimsonAlert),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("urgent_failure_banner")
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
                            Icon(Icons.Filled.Error, stringResource(R.string.status_icon_failed), tint = CrimsonAlert, modifier = Modifier.size(16.dp))
                            Text(
                                text = alert.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(onClick = onDismissUrgentAlert, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, stringResource(R.string.action_close), tint = TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }

                    Text(text = alert.reasonArabic, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    Text(
                        text = "${alert.targetPhone.ifBlank { "—" }} • ${FormatUtils.formatDateTime(alert.timestampMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )

                    val context = LocalContext.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!alert.isSimTest && alert.dispatchId > 0L) {
                            OutlinedButton(
                                onClick = { onRetryDispatch(alert.dispatchId) },
                                border = BorderStroke(1.dp, CrimsonAlert),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_retry), color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Button(
                            onClick = {
                                onRunLiveSimTest(
                                    state.forwardingConfig.targetPhoneNumber,
                                    state.forwardingConfig.preferredSubscriptionId
                                )
                            },
                            // White on this red measures 3.44:1, under the 4.5:1 the rest of the
                            // palette holds to. The near-black background colour measures 5.08:1.
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CrimsonAlert,
                                contentColor = ObsidianBg
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.status_check_balance), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (!state.permissions.allSystemImmunityGranted) {
                        OutlinedButton(
                            onClick = {
                                val perms = state.permissions
                                when {
                                    !perms.notificationAccessGranted ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildNotificationListenerDetailIntent(context),
                                            notificationListFallback = true
                                        )
                                    !perms.accessibilityCaptureGranted ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            InstalledAppsHelper.buildAccessibilitySettingsIntent()
                                        )
                                    !perms.notificationPolicyGranted ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildNotificationPolicyAccessIntent(),
                                            notificationListFallback = true
                                        )
                                    !perms.batteryOptimizationIgnored ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context),
                                            batteryFallback = true
                                        )
                                    !perms.backgroundDataAllowed ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildBackgroundDataWhitelistIntent(context)
                                        )
                                    !perms.usageStatsGranted ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildUsageAccessSettingsIntent(context)
                                        )
                                    !perms.writeSettingsGranted ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildWriteSettingsIntent(context)
                                        )
                                    !perms.overlayAllowed ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildOverlayPermissionIntent(context)
                                        )
                                    !perms.exactAlarmAllowed ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildExactAlarmSettingsIntent(context)
                                        )
                                    !perms.fullScreenIntentAllowed ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            BackgroundImmunityHelper.buildFullScreenIntentSettingsIntent(context)
                                        )
                                    else ->
                                        PermissionsHelper.openSettingsWithFallback(
                                            context,
                                            PermissionsHelper.buildAppDetailsSettingsIntent(context)
                                        )
                                }
                            },
                            border = BorderStroke(1.dp, AmberAccent),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("urgent_alert_fix_permission_button")
                        ) {
                            Text(
                                text = stringResource(R.string.status_fix_permission),
                                color = AmberAccent,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }

    item(key = "hero_control") {
        val cfg = state.forwardingConfig
        val intentOn = cfg.isForwardingEnabled
        // The card reports the service, not the switch. A green card over a stopped service is the
        // one thing that would make her stop believing the screen.
        val serviceUp = state.serviceRunning
        val isRunning = com.example.core.RelayState.showsWorking(intentOn, serviceUp)
        val perms = state.permissions

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isRunning) EmeraldContainer else ObsidianSurface
            ),
            border = BorderStroke(1.dp, if (isRunning) EmeraldPrimary else ObsidianBorder),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                            color = if (isRunning) EmeraldBright else TextMuted,
                            modifier = Modifier.size(9.dp)
                        ) {}
                        Column {
                            val headline = when (
                                com.example.core.RelayState.headline(intentOn, serviceUp)
                            ) {
                                com.example.core.RelayState.Headline.ACTIVE ->
                                    stringResource(R.string.status_relay_active)
                                com.example.core.RelayState.Headline.RUNNING_SWITCH_OFF ->
                                    stringResource(R.string.status_relay_running_switch_off)
                                com.example.core.RelayState.Headline.WANTED_SERVICE_DOWN ->
                                    stringResource(R.string.status_relay_on_service_down)
                                com.example.core.RelayState.Headline.STOPPED ->
                                    stringResource(R.string.status_relay_stopped)
                            }
                            Text(
                                text = headline,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            val routeSummary = if (cfg.isReadyToForward) {
                                val sources = buildList {
                                    if (cfg.isSmsSourceReady) add("SMS")
                                    if (cfg.isNotificationSourceReady) add(cfg.notificationScopeLabel())
                                }.joinToString(" + ")
                                "$sources ← ${cfg.destinationLabel()}"
                            } else {
                                stringResource(R.string.status_configure_hint)
                            }
                            Text(
                                text = routeSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isRunning) EmeraldBright else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!serviceUp) {
                                Text(
                                    text = stringResource(R.string.status_service_stopped_reason),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberAccent,
                                    modifier = Modifier.testTag("status_service_down_reason")
                                )
                            }
                            val heartbeatDecision = LicenseHeartbeatPolicy.decide(
                                state.licenseHeartbeat,
                                System.currentTimeMillis(),
                                BuildConfig.LICENSE_GATE_ENABLED &&
                                    !state.offlineEdition &&
                                    state.isServerConfigured
                            )
                            if (heartbeatDecision != HeartbeatDecision.PROCEED) {
                                Text(
                                    text = LicenseHeartbeatPolicy.reasonArabic(heartbeatDecision),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (LicenseHeartbeatPolicy.stopsForwarding(heartbeatDecision)) {
                                        CrimsonAlert
                                    } else {
                                        AmberAccent
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = stringResource(R.string.status_intent_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                            Text(
                                text = stringResource(if (intentOn) R.string.status_working else R.string.status_stopped),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (intentOn) EmeraldBright else TextMuted,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        HisnSwitch(
                            checked = intentOn,
                            onCheckedChange = onToggleForwarding,
                            modifier = Modifier.testTag("toggle_forwarding_button")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MiniMetricPill(
                        label = stringResource(R.string.metric_sent),
                        value = successCount.toString(),
                        accent = EmeraldBright,
                        modifier = Modifier.weight(1f)
                    )
                    MiniMetricPill(
                        label = stringResource(R.string.metric_pending),
                        value = pendingCount.toString(),
                        accent = AmberAccent,
                        modifier = Modifier.weight(1f)
                    )
                    val shownReadiness = readinessPercent ?: perms.readinessPercent
                    MiniMetricPill(
                        label = stringResource(R.string.metric_readiness),
                        value = "$shownReadiness%",
                        accent = if (shownReadiness >= 100) EmeraldBright else AmberAccent,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (isRunning && !perms.batteryOptimizationIgnored) {
                    val context = LocalContext.current
                    Surface(
                        color = AmberContainer,
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.Warning, null, tint = AmberAccent, modifier = Modifier.size(14.dp))
                            Text(
                                stringResource(R.string.status_battery_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = AmberAccent,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    PermissionsHelper.openSettingsWithFallback(
                                        context,
                                        BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context),
                                        batteryFallback = true
                                    )
                                },
                                modifier = Modifier.testTag("hero_battery_fix_button")
                            ) {
                                Text(
                                    stringResource(R.string.status_open_battery),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AmberAccent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniMetricPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = ObsidianBg.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // One line each. At the largest system text size the label used to wrap its colon onto a
            // second line inside the pill, which reads as two separate labels.
            Text(
                text = "$label:",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
