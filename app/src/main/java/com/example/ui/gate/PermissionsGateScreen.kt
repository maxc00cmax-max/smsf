package com.example.ui.gate

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.GateItem
import com.example.sms.GateRow
import com.example.sms.PermissionGatePolicy
import com.example.sms.PermissionWizardPolicy
import com.example.sms.PermissionsHelper
import com.example.sms.SetupCommandHelper
import com.example.sms.WizardStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The card that stands between the app and everything it does.
 *
 * Every row is the live grant state, read from the system each time the screen appears, and every
 * row goes to the screen that actually grants it: the per-app notification-access page, the runtime
 * permission dialog, or the battery exemption. When the last row turns green the app opens itself,
 * because there is nothing left to do here.
 */
@Composable
fun PermissionsGateScreen(
    rows: List<GateRow>,
    onRecheck: () -> Unit,
    onContinueAnyway: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val oemGuide = remember(context) { BackgroundImmunityHelper.getOemGuide(context) }
    var triedNotificationAccess by rememberSaveable { mutableStateOf(false) }
    var utilityStatusMessage by remember { mutableStateOf<String?>(null) }
    val copiedMsg = stringResource(R.string.gate_termux_copied)

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { onRecheck() }

    val batchPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { onRecheck() }

    fun open(row: GateRow) {
        val runtime = PermissionsHelper.runtimePermissionFor(row.item)
        if (runtime != null) {
            permissionLauncher.launch(runtime)
            return
        }
        val intent = PermissionsHelper.settingsIntentFor(context, row.item)
        if (intent != null) {
            if (row.item == GateItem.NOTIFICATION_ACCESS) {
                triedNotificationAccess = true
            }
            PermissionsHelper.openSettingsWithFallback(
                context = context,
                primary = intent,
                batteryFallback = row.item == GateItem.BATTERY_EXEMPT,
                notificationListFallback = row.item == GateItem.NOTIFICATION_ACCESS || row.item == GateItem.NOTIFICATION_POLICY
            )
        }
    }

    val wizardStep = PermissionWizardPolicy.nextStep(rows, triedNotificationAccess)
    val completedCount = PermissionWizardPolicy.completedCount(rows)
    val totalCount = rows.size.coerceAtLeast(1)
    var autoPromptedRuntime by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(rows) {
        if (!autoPromptedRuntime) {
            val missingPerms = rows
                .filter { it.needsAction }
                .mapNotNull { PermissionsHelper.runtimePermissionFor(it.item) }
                .distinct()
            if (missingPerms.isNotEmpty()) {
                autoPromptedRuntime = true
                batchPermissionLauncher.launch(missingPerms.toTypedArray())
            } else {
                autoPromptedRuntime = true
            }
        }
    }

    fun runWizardStep(step: WizardStep) {
        when (step) {
            is WizardStep.RuntimeBatch -> {
                val perms = step.items.mapNotNull { PermissionsHelper.runtimePermissionFor(it) }
                if (perms.isNotEmpty()) {
                    batchPermissionLauncher.launch(perms.toTypedArray())
                } else {
                    onRecheck()
                }
            }
            is WizardStep.SettingsStep -> open(step.row)
            is WizardStep.NotificationRestrictedUnlock -> {
                triedNotificationAccess = false
                PermissionsHelper.openSettingsWithFallback(
                    context,
                    PermissionsHelper.buildAppDetailsSettingsIntent(context)
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 14.dp, vertical = 18.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(R.string.gate_title),
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold
        )
        Text(
            PermissionGatePolicy.summaryArabic(rows),
            style = MaterialTheme.typography.bodyMedium,
            color = AmberAccent,
            modifier = Modifier.testTag("gate_summary")
        )
        Text(
            stringResource(R.string.gate_hint),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )

        if (wizardStep != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = EmeraldContainer),
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gate_wizard_card")
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.gate_wizard_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = EmeraldBright,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.gate_wizard_progress, completedCount, totalCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { completedCount.toFloat() / totalCount.toFloat() },
                        color = EmeraldBright,
                        trackColor = ObsidianSurfaceElevated,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = wizardStep.titleArabic,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = wizardStep.hintArabic,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Text(
                        text = stringResource(R.string.gate_wizard_no_download_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Button(
                        onClick = { runWizardStep(wizardStep) },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("gate_wizard_next_button")
                    ) {
                        Text(wizardStep.actionLabelArabic, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        rows.forEach { row ->
            GateRowCard(row = row, onClick = { open(row) })
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
            border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("gate_restricted_help_card")
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.gate_restricted_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = AmberAccent,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.gate_restricted_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                OutlinedButton(
                    onClick = {
                        PermissionsHelper.openSettingsWithFallback(
                            context,
                            PermissionsHelper.buildNotificationListenerDetailIntent(context),
                            notificationListFallback = true
                        )
                    },
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("gate_restricted_step1_button")
                ) {
                    Text(
                        text = stringResource(R.string.gate_restricted_step1),
                        style = MaterialTheme.typography.labelLarge,
                        color = EmeraldBright
                    )
                }
                if (oemGuide.restrictedSettingsHintArabic.isNotBlank()) {
                    Text(
                        text = oemGuide.restrictedSettingsHintArabic,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                }
                OutlinedButton(
                    onClick = {
                        PermissionsHelper.openSettingsWithFallback(
                            context,
                            PermissionsHelper.buildAppDetailsSettingsIntent(context)
                        )
                    },
                    border = BorderStroke(1.dp, AmberAccent),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("gate_open_app_info_button")
                ) {
                    Text(
                        text = stringResource(R.string.gate_restricted_step2),
                        style = MaterialTheme.typography.labelLarge,
                        color = AmberAccent
                    )
                }
                Text(
                    text = stringResource(R.string.gate_restricted_step3),
                    style = MaterialTheme.typography.bodySmall,
                    color = EmeraldBright
                )
            }
        }

        OutlinedButton(
            onClick = { BackgroundImmunityHelper.openOemBackgroundSettings(context) },
            border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("gate_oem_autostart_button")
        ) {
            Text(
                text = stringResource(R.string.settings_auto_start, oemGuide.manufacturerDisplay) +
                    " • " + stringResource(R.string.gate_oem_hint, oemGuide.manufacturerDisplay),
                style = MaterialTheme.typography.labelMedium,
                color = EmeraldBright
            )
        }

        Button(
            onClick = {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) {
                        SetupCommandHelper.clearTemporaryCache(context)
                    }
                    utilityStatusMessage = SetupCommandHelper.formatFreedBytesArabic(freed)
                    onRecheck()
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("gate_recheck_button")
        ) {
            Text(stringResource(R.string.gate_clean_and_check), style = MaterialTheme.typography.labelLarge)
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
            border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("gate_termux_helper_card")
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.gate_termux_copy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                OutlinedButton(
                    onClick = {
                        val ok = SetupCommandHelper.copyCommandToClipboard(context)
                        utilityStatusMessage = if (ok) copiedMsg else "تعذر النسخ إلى الحافظة."
                    },
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("gate_copy_termux_cmd_button")
                ) {
                    Text(
                        text = stringResource(R.string.gate_copy_termux_cmd),
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldBright
                    )
                }
            }
        }

        if (utilityStatusMessage != null) {
            Text(
                text = utilityStatusMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = EmeraldBright,
                modifier = Modifier.testTag("gate_utility_status")
            )
        }

        if (onContinueAnyway != null) {
            TextButton(
                onClick = onContinueAnyway,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("gate_continue_anyway_button")
            ) {
                Text(
                    text = stringResource(R.string.gate_continue_anyway),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
private fun GateRowCard(row: GateRow, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(
            1.dp,
            if (row.granted) EmeraldPrimary.copy(alpha = 0.5f) else AmberAccent.copy(alpha = 0.7f)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("gate_row_${row.item.name}")
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (row.granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = null,
                tint = if (row.granted) EmeraldBright else AmberAccent,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    row.titleArabic,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Text(
                    text = if (row.granted) stringResource(R.string.gate_granted) else row.whyArabic,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (row.granted) TextSecondary else AmberAccent
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (row.granted) "✓" else stringResource(R.string.gate_grant_action),
                style = MaterialTheme.typography.labelLarge,
                color = if (row.granted) EmeraldBright else AmberAccent
            )
        }
    }
}
