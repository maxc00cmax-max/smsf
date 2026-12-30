package com.example.ui.gate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.ui.AppScreen
import com.example.ui.MainUiState
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The mandatory six-digit in-app PIN gate protecting all user screens.
 */
@Composable
fun OfflinePinScreen(
    state: MainUiState,
    onPinChange: (String, Boolean) -> Unit,
    onSubmit: () -> Unit,
    onAdminRecovery: () -> Unit
) {
    val settingUp = state.currentScreen == AppScreen.PIN_SETUP
    val coolingDown = !settingUp && state.offlinePinLockedSeconds > 0L
    val busy = state.offlinePinBusy
    val complete = state.offlinePin.length == PIN_LENGTH &&
        (!settingUp || state.offlinePinConfirm.length == PIN_LENGTH)
    val adminRecoveryAvailable = BuildConfig.LICENSE_GATE_ENABLED || state.offlineEdition

    Surface(modifier = Modifier.fillMaxSize(), color = ObsidianBg) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = EmeraldContainer,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = stringResource(R.string.app_name),
                            tint = EmeraldBright,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = EmeraldBright,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = if (settingUp) "أنشئ رقم سري ٦ أرقام" else "ادخل الرقم السري",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when {
                        settingUp && adminRecoveryAvailable ->
                            "الرقم ده هيتطلب كل مرة تفتح فيها التطبيق. احفظه كويس، ومفيش طريقة ترجعه غير توكين الأدمن."
                        settingUp ->
                            "أنشئ رقماً سرياً من ٦ أرقام من داخل التطبيق. لن يفتح التطبيق بدون إدخاله في كل مرة."
                        else ->
                            "التطبيق محمي برقم سري ولن يفتح إلا بعد التحقق."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )

                OutlinedTextField(
                    value = state.offlinePin,
                    onValueChange = { onPinChange(it, false) },
                    label = { Text("الرقم السري (٦ أرقام)") },
                    singleLine = true,
                    enabled = !coolingDown && !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = state.offlinePinError != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_pin_input")
                )

                if (settingUp) {
                    OutlinedTextField(
                        value = state.offlinePinConfirm,
                        onValueChange = { onPinChange(it, true) },
                        label = { Text("تأكيد الرقم السري") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        isError = state.offlinePinError != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("offline_pin_confirm_input")
                    )
                }

                state.offlinePinError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonAlert,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("offline_pin_error")
                    )
                }

                if (state.offlineNeedsAdmin && adminRecoveryAvailable) {
                    Text(
                        text = "افتح بتوكين الأدمن من شاشة التوكين. الرسائل المحوّلة شغالة زي ما هي.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }

                if (adminRecoveryAvailable && (!settingUp || state.offlinePinRecoverable)) {
                    TextButton(
                        onClick = onAdminRecovery,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("offline_pin_admin_recovery")
                    ) {
                        Text("نسيت الرقم؟ افتح بتوكين الأدمن", color = TextSecondary)
                    }
                }

                Button(
                    onClick = onSubmit,
                    enabled = complete && !coolingDown && !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = EmeraldOnPrimary,
                        disabledContainerColor = ObsidianSurfaceElevated,
                        disabledContentColor = TextMuted
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("offline_pin_submit")
                ) {
                    Text(
                        when {
                            busy -> "جاري التحقق..."
                            coolingDown -> "انتظر ${state.offlinePinLockedSeconds} ث"
                            settingUp -> "حفظ الرقم والدخول"
                            else -> "دخول"
                        }
                    )
                }
            }
        }
    }
}

private const val PIN_LENGTH = 6
