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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sms.GateRow
import com.example.sms.PermissionGatePolicy
import com.example.sms.PermissionsHelper
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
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
    onContinueAnyway: () -> Unit
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { onRecheck() }

    fun open(row: GateRow) {
        val runtime = PermissionsHelper.runtimePermissionFor(row.item)
        if (runtime != null) {
            permissionLauncher.launch(runtime)
            return
        }
        val intent = PermissionsHelper.settingsIntentFor(context, row.item)
        if (intent != null) {
            runCatching { context.startActivity(intent) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 18.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "صلاحيات مطلوبة",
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
            "اضغط على كل صلاحية ناقصة، وامنحها من الشاشة التي تُفتح. التطبيق يعيد الفحص تلقائياً عند عودتك.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )

        rows.forEach { row ->
            GateRowCard(row = row, onClick = { open(row) })
        }

        Button(
            onClick = onRecheck,
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBg),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("gate_recheck_button")
        ) {
            Text("تحقق مرة أخرى", style = MaterialTheme.typography.labelLarge)
        }

        TextButton(
            onClick = {
                runCatching {
                    context.startActivity(PermissionsHelper.buildAppDetailsSettingsIntent(context))
                }
            },
            modifier = Modifier.testTag("gate_app_settings_button")
        ) {
            Text(
                "لم تظهر نافذة الطلب؟ افتح إعدادات التطبيق",
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted
            )
        }

        TextButton(
            onClick = onContinueAnyway,
            modifier = Modifier.testTag("gate_continue_anyway_button")
        ) {
            Text(
                "متابعة مؤقتاً بدون الصلاحيات الناقصة",
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted
            )
        }
        Text(
            "لن يعمل الالتقاط والتوجيه قبل منحها، وسيظهر نقصها في شاشة الحالة.",
            style = MaterialTheme.typography.labelMedium,
            color = TextMuted
        )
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
                    text = if (row.granted) "ممنوحة" else row.whyArabic,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (row.granted) TextSecondary else AmberAccent
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (row.granted) "✓" else "منح",
                style = MaterialTheme.typography.labelLarge,
                color = if (row.granted) EmeraldBright else AmberAccent
            )
        }
    }
}
