package com.example.ui.user

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.sms.GlobalScopeBotPrompt
import com.example.ui.components.HisnSwitch
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TelegramContainer
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Smart conflict-resolution dialog displayed when the user attempts to enable global "All Apps"
 * notification capture while existing Telegram notification bot(s) are pinned to specific apps.
 */
@Composable
fun GlobalScopeBotPromptDialog(
    prompt: GlobalScopeBotPrompt,
    onDismiss: () -> Unit,
    onConfirmAddBot: (botName: String, botToken: String, chatId: String, acceptSms: Boolean) -> Unit
) {
    var botName by rememberSaveable(prompt.scopedBotLabels) { mutableStateOf("بوت الإعدادات العامة") }
    var botToken by rememberSaveable { mutableStateOf("") }
    var chatId by rememberSaveable { mutableStateOf("") }
    var acceptSms by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!prompt.isBusy) onDismiss() },
        containerColor = ObsidianSurface,
        shape = RoundedCornerShape(16.dp),
        icon = {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = AmberAccent,
                modifier = Modifier.size(26.dp)
            )
        },
        title = {
            Text(
                text = "تخصيص بوت مستقل للإعدادات العامة",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = AmberContainer,
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = prompt.reasonArabic,
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberAccent
                        )
                        if (prompt.scopedBotLabels.isNotEmpty()) {
                            Text(
                                text = "البوتات المخصصة الحالية: ${prompt.scopedBotLabels.joinToString("، ")} (${prompt.scopedAppsCount} تطبيق)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                    }
                }

                Surface(
                    color = TelegramContainer,
                    border = BorderStroke(1.dp, TelegramBlue.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = TelegramBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "ستبقى البوتات المخصصة على تطبيقاتها، وسيستقبل البوت الجديد كل الإشعارات حسب الإعدادات العامة.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TelegramBlue
                        )
                    }
                }

                OutlinedTextField(
                    value = botName,
                    onValueChange = { botName = it },
                    enabled = !prompt.isBusy,
                    singleLine = true,
                    label = { Text("اسم البوت الجديد") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TelegramBlue,
                        unfocusedBorderColor = ObsidianBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_scope_bot_name_input")
                )

                OutlinedTextField(
                    value = botToken,
                    onValueChange = { botToken = it },
                    enabled = !prompt.isBusy,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("توكن البوت الجديد (من BotFather)") },
                    placeholder = { Text("123456789:AAH...") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TelegramBlue,
                        unfocusedBorderColor = ObsidianBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_scope_bot_token_input")
                )

                OutlinedTextField(
                    value = chatId,
                    onValueChange = { chatId = it },
                    enabled = !prompt.isBusy,
                    singleLine = true,
                    label = { Text("معرّف المحادثة Chat ID (اختياري)") },
                    placeholder = { Text("اتركه فارغاً للاكتشاف التلقائي") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TelegramBlue,
                        unfocusedBorderColor = ObsidianBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_scope_bot_chat_id_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "استقبال رسائل SMS أيضاً",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "افتراضياً هذا البوت للإشعارات العامة فقط.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                    HisnSwitch(
                        checked = acceptSms,
                        onCheckedChange = { if (!prompt.isBusy) acceptSms = it },
                        modifier = Modifier.testTag("global_scope_bot_accept_sms_switch")
                    )
                }

                if (!prompt.errorArabic.isNullOrBlank()) {
                    Surface(
                        color = CrimsonContainer,
                        border = BorderStroke(1.dp, CrimsonAlert.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("global_scope_bot_error_banner")
                    ) {
                        Text(
                            text = prompt.errorArabic,
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonAlert,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmAddBot(
                        botName.trim().ifBlank { "بوت الإعدادات العامة" },
                        botToken.trim(),
                        chatId.trim(),
                        acceptSms
                    )
                },
                enabled = !prompt.isBusy && botToken.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldPrimary,
                    contentColor = EmeraldOnPrimary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("global_scope_bot_confirm_button")
            ) {
                if (prompt.isBusy) {
                    CircularProgressIndicator(
                        color = EmeraldOnPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("جاري التحقق...")
                } else {
                    Icon(
                        imageVector = Icons.Filled.AddCircleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("إضافة البوت وحفظ الإعدادات")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !prompt.isBusy,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("global_scope_bot_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel), color = TextSecondary)
            }
        },
        modifier = Modifier.testTag("global_scope_bot_prompt_dialog")
    )
}
