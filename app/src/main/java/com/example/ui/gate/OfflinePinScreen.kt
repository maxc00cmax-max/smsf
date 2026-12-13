package com.example.ui.gate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ui.AppScreen
import com.example.ui.MainUiState
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The six digit PIN, in front of everything the offline edition shows.
 *
 * Two jobs, one screen: first run asks for it twice so a typo cannot lock her out of her own app, and
 * every later launch asks once. The screen only collects digits; the counting, the waits and the
 * admin-token threshold are decided in OfflinePinGate, so the screen cannot disagree with the rules.
 */
@Composable
fun OfflinePinScreen(
    state: MainUiState,
    onPinChange: (String, Boolean) -> Unit,
    onSubmit: () -> Unit,
    onAdminRecovery: () -> Unit
) {
    val settingUp = state.currentScreen == AppScreen.PIN_SETUP
    val complete = state.offlinePin.length == PIN_LENGTH &&
        (!settingUp || state.offlinePinConfirm.length == PIN_LENGTH)

    Surface(modifier = Modifier.fillMaxSize(), color = ObsidianBg) {
        // This screen is the only way into the app, so its button has to stay reachable on a small
        // phone, with the keyboard open, and at the largest system text size. It used to be a fixed
        // column: content taller than the screen was clipped, and the button went with it.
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
                Text(
                    text = if (settingUp) "اختار رقم سري ٦ أرقام" else "ادخل الرقم السري",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Text(
                    text = if (settingUp) {
                        "الرقم ده هيتطلب كل مرة تفتح فيها التطبيق. احفظه كويس، ومفيش طريقة ترجعه غير توكين الأدمن."
                    } else {
                        "التطبيق مش هيفتح غير بالرقم ده."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                OutlinedTextField(
                    value = state.offlinePin,
                    onValueChange = { onPinChange(it, false) },
                    label = { Text("الرقم السري") },
                    singleLine = true,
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
                        label = { Text("تأكيد الرقم") },
                        singleLine = true,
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
                        modifier = Modifier.testTag("offline_pin_error")
                    )
                }

                if (state.offlineNeedsAdmin) {
                    Text(
                        text = "افتح بتوكين الأدمن من شاشة التوكين. الرسائل المحوّلة شغالة زي ما هي.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                // Only where a PIN already exists: offering to recover a PIN she has not set yet reads
                // like a bug. It appears on entry, and on a re-setup after the admin token opened the lock.
                if (!settingUp || state.offlinePinRecoverable) {
                    TextButton(
                        onClick = onAdminRecovery,
                        modifier = Modifier.testTag("offline_pin_admin_recovery")
                    ) {
                        Text("نسيت الرقم؟ افتح بتوكين الأدمن", color = TextSecondary)
                    }
                }

                Button(
                    onClick = onSubmit,
                    enabled = complete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = EmeraldOnPrimary,
                        disabledContainerColor = ObsidianSurfaceElevated,
                        disabledContentColor = TextMuted
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_pin_submit")
                ) {
                    Text(if (settingUp) "حفظ الرقم" else "دخول")
                }
            }
        }
    }
}

private const val PIN_LENGTH = 6
