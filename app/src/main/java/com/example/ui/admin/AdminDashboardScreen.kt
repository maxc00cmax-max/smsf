package com.example.ui.admin

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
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
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private data class DurationPreset(@StringRes val labelRes: Int, val millis: Long)

private val DURATION_PRESETS = listOf(
    DurationPreset(R.string.duration_hour, 3_600_000L),
    DurationPreset(R.string.duration_hours_24, 86_400_000L),
    DurationPreset(R.string.duration_days_7, 7L * 86_400_000L),
    DurationPreset(R.string.duration_days_30, 30L * 86_400_000L),
    DurationPreset(R.string.duration_days_90, 90L * 86_400_000L),
    DurationPreset(R.string.duration_year, 365L * 86_400_000L)
)

@Composable
fun AdminDashboardScreen(
    state: MainUiState,
    onGenerateToken: (String, String, Boolean, Long, String) -> Unit,
    onAttachTelegramBot: (String, String) -> Unit,
    onCaptureTelegramChat: () -> Unit,
    onVerifyTelegramBot: () -> Unit,
    onInspectToken: (String, String) -> Unit,
    onSaveSupportConfig: (String, String, String, Boolean) -> Unit,
    onToggleScreenProtection: (Boolean) -> Unit,
    onRefreshAudit: () -> Unit,
    onResetClockAnchor: () -> Unit,
    onOpenUserPreview: () -> Unit,
    onLogout: () -> Unit,
    onBannerShown: () -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }

    BackHandler { onLogout() }

    DisposableEffect(state.screenCaptureProtectionEnabled) {
        val window = (context as? Activity)?.window
        if (state.screenCaptureProtectionEnabled) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    LaunchedEffect(state.statusBannerMessage) {
        val msg = state.statusBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onBannerShown()
        }
    }

    Scaffold(
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .align(Alignment.TopCenter)
            ) {
                Surface(
                    color = ObsidianSurface,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Filled.AdminPanelSettings, null, tint = AmberAccent, modifier = Modifier.size(20.dp))
                                Text(stringResource(R.string.admin_panel_title), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = onOpenUserPreview,
                                    modifier = Modifier.testTag("admin_user_preview_button")
                                ) {
                                    Text(stringResource(R.string.admin_operator), color = EmeraldBright, style = MaterialTheme.typography.labelMedium)
                                }
                                IconButton(
                                    onClick = onLogout,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("admin_logout_button")
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Logout,
                                        stringResource(R.string.admin_logout),
                                        tint = CrimsonAlert,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        TabRow(
                            selectedTabIndex = selectedTab,
                            containerColor = ObsidianSurface,
                            contentColor = EmeraldBright,
                            indicator = { tabPositions ->
                                TabRowDefaults.SecondaryIndicator(
                                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                                    color = EmeraldPrimary
                                )
                            }
                        ) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text(stringResource(R.string.admin_generate), style = MaterialTheme.typography.labelMedium) },
                                icon = { Icon(Icons.Filled.Key, null, modifier = Modifier.size(15.dp)) }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text(stringResource(R.string.admin_check), style = MaterialTheme.typography.labelMedium) },
                                icon = { Icon(Icons.AutoMirrored.Filled.ManageSearch, null, modifier = Modifier.size(15.dp)) }
                            )
                            Tab(
                                selected = selectedTab == 2,
                                onClick = {
                                    selectedTab = 2
                                    onRefreshAudit()
                                },
                                text = { Text(stringResource(R.string.admin_security_tab), style = MaterialTheme.typography.labelMedium) },
                                icon = { Icon(Icons.Filled.Shield, null, modifier = Modifier.size(15.dp)) }
                            )
                        }
                    }
                }

                when (selectedTab) {
                    0 -> GeneratorTab(
                        state = state,
                        onGenerateToken = onGenerateToken,
                        onAttachTelegramBot = onAttachTelegramBot,
                        onCaptureTelegramChat = onCaptureTelegramChat,
                        onVerifyTelegramBot = onVerifyTelegramBot,
                        onCopy = { copyText(context, it) },
                        onShare = { shareText(context, it) }
                    )
                    1 -> InspectorTab(
                        state = state,
                        onInspectToken = onInspectToken
                    )
                    2 -> AdminSupportAndSecurityTab(
                        state = state,
                        onSaveSupportConfig = onSaveSupportConfig,
                        onRefreshAudit = onRefreshAudit,
                        onToggleScreenProtection = onToggleScreenProtection,
                        onResetClockAnchor = onResetClockAnchor
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneratorTab(
    state: MainUiState,
    onGenerateToken: (String, String, Boolean, Long, String) -> Unit,
    onAttachTelegramBot: (String, String) -> Unit,
    onCaptureTelegramChat: () -> Unit,
    onVerifyTelegramBot: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit
) {
    var targetDeviceId by remember { mutableStateOf("") }
    var labelInput by remember { mutableStateOf("") }
    var deviceBound by remember { mutableStateOf(true) }
    var selectedPresetIdx by remember { mutableIntStateOf(3) }
    var useCustomDuration by remember { mutableStateOf(false) }
    var customHoursInput by remember { mutableStateOf("24") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(1.dp, ObsidianBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.admin_create_token), style = MaterialTheme.typography.titleMedium, color = TextPrimary)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.admin_bind_device), style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                        HisnSwitch(checked = deviceBound, onCheckedChange = { deviceBound = it })
                    }

                    if (deviceBound) {
                        OutlinedTextField(
                            value = targetDeviceId,
                            onValueChange = { targetDeviceId = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_target_device_input"),
                            label = { Text(stringResource(R.string.admin_device_id_label), style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            trailingIcon = {
                                TextButton(
                                    onClick = { targetDeviceId = state.deviceId },
                                    modifier = Modifier.testTag("fill_this_device_button")
                                ) {
                                    Text(stringResource(R.string.admin_this_device), color = EmeraldBright, style = MaterialTheme.typography.labelMedium)
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldPrimary,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }

                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_client_label_input"),
                        label = { Text(stringResource(R.string.admin_customer_label), style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DURATION_PRESETS.forEachIndexed { idx, preset ->
                            FilterChip(
                                selected = !useCustomDuration && selectedPresetIdx == idx,
                                onClick = {
                                    useCustomDuration = false
                                    selectedPresetIdx = idx
                                },
                                label = { Text(stringResource(preset.labelRes), style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmeraldContainer,
                                    selectedLabelColor = EmeraldBright,
                                    containerColor = ObsidianSurfaceElevated,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                        FilterChip(
                            selected = useCustomDuration,
                            onClick = { useCustomDuration = true },
                            label = { Text(stringResource(R.string.admin_custom), style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmberContainer,
                                selectedLabelColor = AmberAccent,
                                containerColor = ObsidianSurfaceElevated,
                                labelColor = TextSecondary
                            )
                        )
                    }

                    if (useCustomDuration) {
                        OutlinedTextField(
                            value = customHoursInput,
                            onValueChange = { customHoursInput = it.filter { ch -> ch.isDigit() } },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.admin_hours_label), style = MaterialTheme.typography.bodySmall) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AmberAccent,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }

                    val customHours = customHoursInput.toLongOrNull()?.coerceAtLeast(1L) ?: 24L
                    val customLabel = stringResource(R.string.duration_custom_hours, customHours)
                    val preset = DURATION_PRESETS[selectedPresetIdx]
                    val presetLabel = stringResource(preset.labelRes)
                    Button(
                        onClick = {
                            val (millis, label) = if (useCustomDuration) {
                                (customHours * 3_600_000L) to customLabel
                            } else {
                                preset.millis to presetLabel
                            }
                            onGenerateToken(targetDeviceId, labelInput, deviceBound, millis, label)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("admin_generate_token_button")
                    ) {
                        Icon(Icons.Filled.Key, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.admin_generate_token), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        item {
            val generated = state.adminGeneratedToken
            AnimatedVisibility(visible = !generated.isNullOrBlank()) {
                if (!generated.isNullOrBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = EmeraldContainer),
                        border = BorderStroke(1.dp, EmeraldPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.admin_issued_token), style = MaterialTheme.typography.titleMedium, color = EmeraldBright)
                            Surface(color = ObsidianBg, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = generated,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary,
                                    modifier = Modifier
                                        .padding(8.dp)
                                        .testTag("generated_token_output")
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = { onCopy(generated) },
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("copy_generated_token_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_copy), style = MaterialTheme.typography.labelLarge)
                                }
                                OutlinedButton(
                                    onClick = { onShare(generated) },
                                    border = BorderStroke(1.dp, EmeraldBright),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.Share, null, tint = EmeraldBright, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_share), color = EmeraldBright, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            if (!state.adminGeneratedToken.isNullOrBlank()) {
                TelegramBotAdminCard(
                    state = state,
                    onAttachBot = onAttachTelegramBot,
                    onCaptureChat = onCaptureTelegramChat,
                    onVerifyBot = onVerifyTelegramBot
                )
            }
        }
    }
}

/**
 * Attach the customer's own bot to the licence that was just generated, then record the
 * destination chat. The bot token never leaves the server after this step.
 */
@Composable
private fun TelegramBotAdminCard(
    state: MainUiState,
    onAttachBot: (String, String) -> Unit,
    onCaptureChat: () -> Unit,
    onVerifyBot: () -> Unit
) {
    var botTokenInput by remember { mutableStateOf("") }
    var chatIdInput by remember { mutableStateOf("") }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Cloud, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.admin_licence_bot_title), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }

            OutlinedTextField(
                value = botTokenInput,
                onValueChange = { botTokenInput = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.admin_bot_token_label), style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldPrimary,
                    unfocusedBorderColor = ObsidianBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )

            OutlinedTextField(
                value = chatIdInput,
                onValueChange = { chatIdInput = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.admin_chat_id_optional), style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldPrimary,
                    unfocusedBorderColor = ObsidianBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )

            Button(
                onClick = { onAttachBot(botTokenInput, chatIdInput) },
                enabled = botTokenInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.admin_verify_bind_bot), style = MaterialTheme.typography.labelLarge)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onCaptureChat,
                    border = BorderStroke(1.dp, EmeraldBright),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.admin_capture_chat), color = EmeraldBright, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onVerifyBot,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.admin_test_message), color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
            }

            if (state.adminTelegramLink.isNotBlank()) {
                Text(
                    text = stringResource(R.string.admin_start_link, state.adminTelegramLink),
                    style = MaterialTheme.typography.bodySmall,
                    color = EmeraldBright
                )
            }

            state.adminTelegramStatus?.let { status ->
                Text(status, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }

            Text(
                stringResource(R.string.admin_start_link_hint),
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun InspectorTab(
    state: MainUiState,
    onInspectToken: (String, String) -> Unit
) {
    var tokenInput by remember { mutableStateOf("") }
    var deviceCheckInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(1.dp, ObsidianBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.admin_inspect_token), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.admin_token_label), style = MaterialTheme.typography.bodySmall) },
                        maxLines = 3,
                        textStyle = MaterialTheme.typography.bodySmall,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )
                    OutlinedTextField(
                        value = deviceCheckInput,
                        onValueChange = { deviceCheckInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.admin_device_id_optional), style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )
                    Button(
                        onClick = { onInspectToken(tokenInput, deviceCheckInput) },
                        enabled = tokenInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.admin_check), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        item {
            val info = state.adminTokenInspection
            if (info != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (info.signatureValid && !info.isExpiredNow) EmeraldContainer else CrimsonContainer
                    ),
                    border = BorderStroke(1.dp, if (info.signatureValid) EmeraldPrimary else CrimsonAlert),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(if (info.signatureValid) R.string.admin_signature_valid else R.string.admin_signature_forged),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (info.signatureValid) EmeraldBright else CrimsonAlert
                        )
                        Text(
                            stringResource(R.string.admin_issued_at, FormatUtils.formatDateTime(info.issuedAtMs)),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Text(
                            text = stringResource(R.string.admin_expires_at, FormatUtils.formatDateTime(info.expiresAtMs)),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (info.isExpiredNow) CrimsonAlert else TextPrimary
                        )
                        Text(
                            text = if (info.isDeviceBound) {
                                stringResource(R.string.admin_bound_to_device, info.deviceHashHex)
                            } else {
                                stringResource(R.string.admin_open_to_all)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        info.matchesGivenDevice?.let { matched ->
                            Text(
                                text = stringResource(if (matched) R.string.admin_device_match_ok else R.string.admin_device_match_differs),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (matched) EmeraldBright else CrimsonAlert
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Hisn Token", text))
}

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, context.getString(R.string.admin_share_token)))
}
