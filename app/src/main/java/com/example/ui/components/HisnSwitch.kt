package com.example.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.SwitchBorderOff
import com.example.ui.theme.SwitchIconOff
import com.example.ui.theme.SwitchThumbOff
import com.example.ui.theme.SwitchTrackOff

/**
 * High-contrast styled toggle switch that keeps right/left ON/OFF state unmistakable on dark surfaces.
 */
@Composable
fun HisnSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accentTrackColor: Color = EmeraldPrimary,
    accentBorderColor: Color = EmeraldBright,
    compactScale: Float = 0.88f
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .scale(compactScale),
        thumbContent = {
            Icon(
                imageVector = if (checked) Icons.Filled.Check else Icons.Filled.Close,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = TextThumbOn,
            checkedTrackColor = accentTrackColor,
            checkedBorderColor = accentBorderColor,
            checkedIconColor = EmeraldOnPrimary,
            uncheckedThumbColor = SwitchThumbOff,
            uncheckedTrackColor = SwitchTrackOff,
            uncheckedBorderColor = SwitchBorderOff,
            uncheckedIconColor = SwitchIconOff
        )
    )
}

private val TextThumbOn = Color.White
