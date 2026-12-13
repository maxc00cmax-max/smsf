package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.cloud.SupportConfigModel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TelegramContainer
import com.example.ui.theme.TextSecondary

@Composable
fun TelegramSupportCard(
    supportConfig: SupportConfigModel,
    modifier: Modifier = Modifier
) {
    if (!supportConfig.enabled || supportConfig.telegramUrl.isBlank()) return
    val context = LocalContext.current
    val iconDescription = stringResource(R.string.support_icon_desc)
    val defaultButtonTitle = stringResource(R.string.support_button_default)

    Card(
        colors = CardDefaults.cardColors(containerColor = TelegramContainer),
        border = BorderStroke(1.dp, TelegramBlue.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (supportConfig.helperMessage.isNotBlank()) {
                Text(
                    text = supportConfig.helperMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Button(
                onClick = {
                    val uri = Uri.parse(supportConfig.telegramUrl)
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                },
                // White on this blue measures 2.75:1. The near-black background colour
                // measures 6.34:1, so the label stays readable in a bright shop.
                colors = ButtonDefaults.buttonColors(
                    containerColor = TelegramBlue,
                    contentColor = ObsidianBg
                ),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("telegram_support_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = iconDescription,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = supportConfig.buttonTitle.ifBlank { defaultButtonTitle },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
