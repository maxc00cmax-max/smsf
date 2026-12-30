package com.example.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * The three things a tapped status line owes the shop: what is in the way, why the message did not
 * go out because of it, and the single step that clears it.
 *
 * The button only appears when there is somewhere to go. A line with no repair still opens this
 * dialog, and its last line says plainly that there is nothing to tap.
 */
@Composable
fun StatusFixDialog(
    fix: StatusFix,
    onAction: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("status_fix_dialog"),
        title = {
            Text(
                text = fix.title,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = fix.cause,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
                Text(
                    text = fix.suggestion,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        },
        confirmButton = {
            if (fix.hasAction) {
                TextButton(
                    onClick = {
                        onAction()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("status_fix_dialog_action")
                ) {
                    Text(
                        text = "افتح مكان الإصلاح",
                        style = MaterialTheme.typography.labelLarge,
                        color = AmberAccent
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("status_fix_dialog_close")
            ) {
                Text(text = "تمام", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            }
        }
    )
}
