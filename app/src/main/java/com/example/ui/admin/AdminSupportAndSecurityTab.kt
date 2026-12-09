package com.example.ui.admin

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.cloud.SupportConfigModel
import com.example.ui.MainUiState
import com.example.ui.components.HisnSwitch
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun AdminSupportAndSecurityTab(
    state: MainUiState,
    onSaveCloudBackendUrl: (String) -> Unit,
    onSaveSupportConfig: (String, String, String, Boolean) -> Unit,
    onRefreshAudit: () -> Unit,
    onSaveAlias: (String) -> Unit,
    onClearAlias: () -> Unit,
    onToggleScreenProtection: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var backendUrlInput by rememberSaveable(state.cloudBackendUrl) { mutableStateOf(state.cloudBackendUrl) }
    var tgUrlInput by rememberSaveable(state.supportConfig.telegramUrl) { mutableStateOf(state.supportConfig.telegramUrl) }
    var tgTitleInput by rememberSaveable(state.supportConfig.buttonTitle) {
        mutableStateOf(state.supportConfig.buttonTitle.ifBlank { "تواصل مع الدعم" })
    }
    var tgHelperInput by rememberSaveable(state.supportConfig.helperMessage) { mutableStateOf(state.supportConfig.helperMessage) }
    var tgEnabled by rememberSaveable(state.supportConfig.enabled) { mutableStateOf(state.supportConfig.enabled) }
    var aliasInput by remember { mutableStateOf("") }
    val audit = state.securityAudit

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
                border = BorderStroke(
                    1.dp,
                    if (state.isServerConfigured) EmeraldPrimary.copy(alpha = 0.55f) else AmberAccent.copy(alpha = 0.55f)
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.Filled.Cloud, null, tint = if (state.isServerConfigured) EmeraldBright else AmberAccent, modifier = Modifier.size(16.dp))
                            Text("سيرفر Firebase (اختياري)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        }
                        Text(
                            text = if (state.isServerConfigured) "متصل ✓" else "تلقائي بدون سيرفر",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (state.isServerConfigured) EmeraldBright else AmberAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = backendUrlInput,
                            onValueChange = { backendUrlInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_backend_url_input"),
                            label = { Text("https://region-project.cloudfunctions.net/api", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldPrimary,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }

                    Button(
                        onClick = { onSaveCloudBackendUrl(backendUrlInput) },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("admin_save_backend_url_button")
                    ) {
                        Text("حفظ رابط السيرفر", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(1.dp, TelegramBlue.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.AutoMirrored.Filled.Send, null, tint = TelegramBlue, modifier = Modifier.size(16.dp))
                            Text("زر دعم تليجرام", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        }
                        HisnSwitch(
                            checked = tgEnabled,
                            onCheckedChange = { tgEnabled = it },
                            accentTrackColor = TelegramBlue,
                            accentBorderColor = TelegramBlue,
                            modifier = Modifier.testTag("admin_tg_enabled_switch")
                        )
                    }

                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = tgUrlInput,
                            onValueChange = { tgUrlInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_tg_url_input"),
                            label = { Text("https://t.me/... أو @username", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TelegramBlue,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = tgTitleInput,
                            onValueChange = { tgTitleInput = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_tg_title_input"),
                            label = { Text("نص الزر", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TelegramBlue,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                        OutlinedTextField(
                            value = tgHelperInput,
                            onValueChange = { tgHelperInput = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_tg_helper_input"),
                            label = { Text("ملاحظة قصيرة", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TelegramBlue,
                                unfocusedBorderColor = ObsidianBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { onSaveSupportConfig(tgUrlInput, tgTitleInput, tgHelperInput, tgEnabled) },
                            enabled = !state.isSavingSupportConfig,
                            colors = ButtonDefaults.buttonColors(containerColor = TelegramBlue, contentColor = TextPrimary),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_save_tg_button")
                        ) {
                            if (state.isSavingSupportConfig) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = TextPrimary)
                            } else {
                                Text("حفظ ونشر", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        val previewUrl = SupportConfigModel.normalizeTelegramUrl(tgUrlInput)
                        if (previewUrl.isNotBlank() && SupportConfigModel.isValidTelegramUrl(previewUrl)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(previewUrl)).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                },
                                border = BorderStroke(1.dp, TelegramBlue),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, "تجربة", tint = TelegramBlue, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(1.dp, ObsidianBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("فحص النزاهة والحماية", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        TextButton(onClick = onRefreshAudit) {
                            Text("فحص", color = EmeraldBright, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    if (audit != null) {
                        CompactAuditRow("مكافحة التتبع (Debugger)", !audit.isDebuggerDetected)
                        CompactAuditRow("كاشف الحقن (Frida / Hook)", !audit.isHookFrameworkDetected)
                        CompactAuditRow("حظر الاستنساخ والبيئة الوهمية", !audit.isCloneOrVirtualDetected)
                        CompactAuditRow("فحص Proxy / VPN", !audit.isProxyOrVpnDetected)
                        CompactAuditRow("كسر الحماية (Root)", !audit.isRootDetected)
                        CompactAuditRow("تثبيت توقيع APK", !audit.isSignatureMismatch)
                        CompactAuditRow("ساعة النظام", !audit.isClockTampered)
                        CompactAuditRow("خزنة المفاتيح (Keystore)", audit.isKeystoreBacked)
                        HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "منع لقطات الشاشة (FLAG_SECURE)",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            HisnSwitch(checked = state.screenCaptureProtectionEnabled, onCheckedChange = onToggleScreenProtection)
                        }
                        Text("SHA-256: ${audit.apkSignatureSha256}", style = MaterialTheme.typography.labelMedium, color = TextMuted)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(1.dp, ObsidianBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.VerifiedUser, null, tint = AmberAccent, modifier = Modifier.size(16.dp))
                        Text("رمز دخول سريع للأدمن", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    }
                    OutlinedTextField(
                        value = aliasInput,
                        onValueChange = { aliasInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("رمز مخصص (6 أحرف+)", style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberAccent,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                onSaveAlias(aliasInput)
                                aliasInput = ""
                            },
                            enabled = aliasInput.length >= 6,
                            colors = ButtonDefaults.buttonColors(containerColor = AmberAccent, contentColor = ObsidianBg),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("حفظ الرمز", style = MaterialTheme.typography.labelLarge)
                        }
                        if (state.hasLocalAdminAlias) {
                            OutlinedButton(
                                onClick = onClearAlias,
                                border = BorderStroke(1.dp, CrimsonAlert),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("حذف", color = CrimsonAlert, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactAuditRow(title: String, secure: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(
                imageVector = if (secure) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = null,
                tint = if (secure) EmeraldBright else CrimsonAlert,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = if (secure) "آمن" else "تحذير",
                style = MaterialTheme.typography.labelMedium,
                color = if (secure) EmeraldBright else CrimsonAlert,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
