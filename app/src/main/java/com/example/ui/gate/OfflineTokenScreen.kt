package com.example.ui.gate

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.MainUiState
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The offline token, on a screen of its own.
 *
 * The gated build asks for this token on its activation screen, which also carries the server
 * licence controls. The ungated build has no server, so it gets this instead: one field, one button,
 * and nothing else. The same screen comes back when the token has lapsed, because renewal is then
 * the only way forwarding returns.
 *
 * A screen that carries a lock is not finished until it has been looked at: the screenshot test in
 * androidTest renders this and photographs it.
 */
@Composable
fun OfflineTokenScreen(
    state: MainUiState,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit
) {
    val renewal = state.offlineRenewalDue
    val canSubmit = state.activationInput.isNotBlank() && !state.isActivating

    BackHandler(onBack = onCancel)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
                    .padding(horizontal = 18.dp, vertical = 24.dp)
                    .widthIn(max = 620.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (renewal) "صلاحية التوكين خلصت" else "نسخة التوكين (أوفلاين)",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.padding(top = 10.dp))
                Text(
                    text = if (renewal) {
                        "الصق التوكين الجديد اللي وصلك. الرسائل والسجل والفلوس زي ما هي، " +
                            "والتحويل هيرجع يشتغل بعد التوكين."
                    } else {
                        "الصق التوكين اللي وصلك، وبعد كده هتختار رقم سري ٦ أرقام. " +
                            "بعد التفعيل الإعدادات بتتقفل، فظبّط كل حاجة قبل كده."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.padding(top = 18.dp))
                OutlinedTextField(
                    value = state.activationInput,
                    onValueChange = onInputChange,
                    label = { Text("التوكين") },
                    singleLine = false,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        keyboardType = KeyboardType.Ascii
                    ),
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_token_input")
                )
                if (!state.activationError.isNullOrBlank()) {
                    Spacer(Modifier.padding(top = 8.dp))
                    Text(
                        text = state.activationError,
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonAlert,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.padding(top = 14.dp))
                Button(
                    onClick = onSubmit,
                    enabled = canSubmit,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("offline_token_submit")
                ) {
                    Text(if (renewal) "جدّد التوكين" else "فعّل التوكين")
                }
                Spacer(Modifier.padding(top = 6.dp))
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("offline_token_cancel")
                ) {
                    Text("رجوع", color = TextSecondary)
                }
            }
        }
    }
}
