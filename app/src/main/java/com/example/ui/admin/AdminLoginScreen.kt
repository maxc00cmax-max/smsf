package com.example.ui.admin

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.MainUiState
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The way into the admin panel on a build that has no activation screen.
 *
 * Two fields and two buttons: the server address, which is usually already baked into the build and
 * is only here so it can be changed without a new one, and the admin token. Submitting calls the same
 * admin session route the activation screen calls, so there is one gate and not two.
 */
@Composable
fun AdminLoginScreen(
    state: MainUiState,
    onTokenChange: (String) -> Unit,
    onServerUrlChange: (String) -> Unit,
    onSaveServerUrl: () -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current

    // The same protection the panel and the activation screen take: while this screen is open the
    // admin token is on it, and a screenshot or a recents thumbnail would carry it off the phone.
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

    val canSubmit = state.adminLoginInput.isNotBlank() && !state.isActivating
    val serverReady = state.isServerConfigured
    // Hidden by default: this is the credential that opens the panel, and a shoulder is cheaper to
    // avoid than to explain.
    var revealToken by rememberSaveable { mutableStateOf(false) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 18.dp, vertical = 24.dp)
                    .widthIn(max = 620.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "لوحة الأدمن",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.padding(top = 8.dp))
                Text(
                    text = "الصق توكين الأدمن اللي معاك. لو التوكين صح هتفتح اللوحة على طول.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.padding(top = 16.dp))
                OutlinedTextField(
                    value = state.adminLoginInput,
                    onValueChange = onTokenChange,
                    label = { Text("توكين الأدمن") },
                    singleLine = false,
                    maxLines = 4,
                    visualTransformation = if (revealToken) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { revealToken = !revealToken },
                            modifier = Modifier.testTag("admin_token_reveal")
                        ) {
                            Icon(
                                imageVector = if (revealToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (revealToken) "اخفي التوكين" else "اظهر التوكين"
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        keyboardType = KeyboardType.Ascii
                    ),
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_token_input")
                )
                if (!state.adminLoginError.isNullOrBlank()) {
                    Spacer(Modifier.padding(top = 8.dp))
                    Text(
                        text = state.adminLoginError,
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
                        .testTag("admin_token_submit")
                ) {
                    Text("دخول")
                }

                // On the pilot build the backend address is baked in and there is nothing here for
                // her to do, so the field, its save button and the line about it stay off the screen.
                // A build without a baked address keeps all three.
                if (state.adminServerFieldVisible) {
                    Spacer(Modifier.padding(top = 22.dp))
                    Text(
                        text = if (serverReady) "رابط السيرفر محفوظ" else "مفيش رابط سيرفر محفوظ على الجهاز ده",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (serverReady) EmeraldBright else CrimsonAlert,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.padding(top = 6.dp))
                    OutlinedTextField(
                        value = state.adminServerUrlDraft,
                        onValueChange = onServerUrlChange,
                        label = { Text("رابط السيرفر") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Uri
                        ),
                        textStyle = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_server_url_input")
                    )
                    Spacer(Modifier.padding(top = 6.dp))
                    OutlinedButton(
                        onClick = onSaveServerUrl,
                        enabled = state.adminServerUrlDraft.isNotBlank() && !state.isActivating,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("admin_server_url_save")
                    ) {
                        Text("احفظ الرابط", color = EmeraldBright)
                    }
                }

                Spacer(Modifier.padding(top = 10.dp))
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_login_cancel")
                ) {
                    Text("رجوع", color = TextSecondary)
                }
            }
        }
    }
}
