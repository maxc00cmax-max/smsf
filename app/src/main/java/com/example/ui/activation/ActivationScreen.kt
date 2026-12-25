package com.example.ui.activation

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.LicenseSessionState
import com.example.ui.MainUiState
import com.example.ui.components.TelegramSupportCard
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
import kotlinx.coroutines.delay

@Composable
fun ActivationScreen(
    state: MainUiState,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSaveBackendUrl: (String) -> Unit,
    onCancelOfflineRecovery: () -> Unit = {}
) {
    BackHandler(enabled = state.offlineRecoveringAdmin) {
        onCancelOfflineRecovery()
    }
    val context = LocalContext.current
    var copiedBanner by remember { mutableStateOf(false) }
    var revealToken by remember { mutableStateOf(true) }

    LaunchedEffect(copiedBanner) {
        if (copiedBanner) {
            delay(2000L)
            copiedBanner = false
        }
    }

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

    Scaffold(
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(EmeraldPrimary.copy(alpha = 0.14f), Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.10f),
                            radius = size.width * 0.70f
                        )
                    )
                }
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .widthIn(max = 520.dp)
                    .align(Alignment.TopCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = EmeraldContainer,
                        border = BorderStroke(1.2.dp, EmeraldPrimary.copy(alpha = 0.75f)),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = "حصن الرسائل",
                                tint = EmeraldBright,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "حصن الرسائل",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "توجيه الرسائل والإشعارات 24/7",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmeraldBright
                        )
                    }
                }

                if (state.offlineRecoveringAdmin) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AmberContainer),
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("offline_admin_recovery_banner")
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "استرجاع الرقم السري بتوكين الأدمن",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "أدخل توكين الأدمن لإعادة تعيين الرقم السري دون مسح الإعدادات أو السجل.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            OutlinedButton(
                                onClick = onCancelOfflineRecovery,
                                border = BorderStroke(1.dp, ObsidianBorder),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("cancel_admin_recovery_button")
                            ) {
                                Text("رجوع لشاشة الرقم السري", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                val isClockTampered = state.licenseState is LicenseSessionState.ClockTampered
                val hasCriticalTamper = state.securityAudit?.hasCriticalThreat == true
                AnimatedVisibility(visible = isClockTampered || hasCriticalTamper) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CrimsonContainer),
                        border = BorderStroke(1.dp, CrimsonAlert),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.Warning, "تحذير", tint = CrimsonAlert, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (isClockTampered) "تم تغيير وقت الجهاز — أعد ضبط الساعة." else "بيئة غير قياسية مكتشفة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                        }
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                    border = BorderStroke(1.dp, ObsidianBorder),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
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
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Filled.VerifiedUser, null, tint = EmeraldPrimary, modifier = Modifier.size(15.dp))
                                Text("معرف الجهاز", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            }
                            if (copiedBanner) {
                                Text("تم النسخ ✓", style = MaterialTheme.typography.labelMedium, color = EmeraldBright)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                color = ObsidianSurfaceElevated,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = state.deviceId.ifBlank { "..." },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = EmeraldBright,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 8.dp)
                                        .testTag("device_id_text")
                                )
                            }

                            IconButton(
                                onClick = {
                                    if (state.deviceId.isNotBlank()) {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("ID", state.deviceId))
                                        copiedBanner = true
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("copy_device_id_button")
                            ) {
                                Icon(Icons.Filled.ContentCopy, "نسخ", tint = EmeraldBright, modifier = Modifier.size(16.dp))
                            }

                            IconButton(
                                onClick = {
                                    if (state.deviceId.isNotBlank()) {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, state.deviceId)
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, "مشاركة"))
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("share_device_id_button")
                            ) {
                                Icon(Icons.Filled.Share, "مشاركة", tint = TextPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Filled.Key, null, tint = AmberAccent, modifier = Modifier.size(15.dp))
                                Text("التوكين", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            }
                            if (state.activationInput.isNotBlank()) {
                                Text(
                                    text = if (state.activationInput.trim().startsWith("HF1.")) "مستخدم" else "خاص",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmeraldBright
                                )
                            }
                        }

                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            OutlinedTextField(
                                value = state.activationInput,
                                onValueChange = onInputChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("activation_token_input"),
                                label = { Text("أدخل التوكين", style = MaterialTheme.typography.bodySmall) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Characters,
                                    autoCorrectEnabled = false,
                                    keyboardType = KeyboardType.Ascii
                                ),
                                visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (state.activationInput.isNotEmpty()) {
                                            IconButton(onClick = { onInputChange("") }) {
                                                Icon(Icons.Filled.Clear, "مسح", tint = TextMuted, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        IconButton(onClick = { revealToken = !revealToken }) {
                                            Icon(
                                                imageVector = if (revealToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                contentDescription = "عرض",
                                                tint = TextSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                if (clipText.isNotBlank()) onInputChange(clipText.trim())
                                            },
                                            modifier = Modifier.testTag("paste_token_button")
                                        ) {
                                            Icon(Icons.Filled.ContentPaste, "لصق", tint = EmeraldBright, modifier = Modifier.size(16.dp))
                                        }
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

                        if (state.activationError != null) {
                            Surface(
                                color = CrimsonContainer,
                                border = BorderStroke(1.dp, CrimsonAlert.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = state.activationError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CrimsonAlert,
                                    modifier = Modifier
                                        .padding(8.dp)
                                        .testTag("activation_error_text")
                                )
                            }
                        }

                        if (state.cooldownSeconds > 0L) {
                            Surface(
                                color = AmberContainer,
                                border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "انتظر ${state.cooldownSeconds} ث",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AmberAccent,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }

                        Button(
                            onClick = onSubmit,
                            enabled = !state.isActivating && state.activationInput.isNotBlank() && state.cooldownSeconds == 0L,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldPrimary,
                                contentColor = ObsidianBg,
                                disabledContainerColor = ObsidianSurfaceElevated,
                                disabledContentColor = TextMuted
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("activate_button")
                        ) {
                            if (state.isActivating) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = EmeraldBright)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("جاري التحقق...", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Icon(Icons.Filled.Lock, null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تفعيل ودخول", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                ServerConfigCard(
                    configuredUrl = state.cloudBackendUrl,
                    isConfigured = state.isServerConfigured,
                    onSave = onSaveBackendUrl
                )

                TelegramSupportCard(supportConfig = state.supportConfig)
            }
        }
    }
}

// The backend URL has to be settable here, before anyone is logged in.
//
// It used to live only inside the admin panel, and opening that panel needs a backend URL, so a
// fresh install could not reach the field that would have made the panel work. This card is the
// one home for the setting; the copy in the admin panel is gone.
@Composable
private fun ServerConfigCard(
    configuredUrl: String,
    isConfigured: Boolean,
    onSave: (String) -> Unit
) {
    var urlInput by rememberSaveable(configuredUrl) { mutableStateOf(configuredUrl) }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(
            1.dp,
            if (isConfigured) EmeraldPrimary.copy(alpha = 0.55f) else AmberAccent.copy(alpha = 0.55f)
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
                    Icon(
                        Icons.Filled.Cloud,
                        null,
                        tint = if (isConfigured) EmeraldBright else AmberAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text("رابط السيرفر", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                }
                Text(
                    text = if (isConfigured) "مضبوط ✓" else "غير مضبوط",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isConfigured) EmeraldBright else AmberAccent,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "افتح لوحة الأدمن برابط السيرفر هذا. يُحفظ على هذا الجهاز فقط.",
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted
            )

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activation_backend_url_input"),
                    label = { Text("https://example.workers.dev", style = MaterialTheme.typography.bodySmall) },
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
                onClick = { onSave(urlInput) },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("activation_save_backend_url_button")
            ) {
                Text("حفظ رابط السيرفر", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
