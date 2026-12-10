package com.example

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.ForwardingConfig
import com.example.sms.ReceiveSimPolicy
import com.example.sms.SimSlotInfo
import com.example.ui.MainUiState
import com.example.ui.theme.HisnSmsTheme
import com.example.ui.user.IncomingSimSelector
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IncomingSimSelectorTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun showsTheActiveChoiceInArabic() {
        val state = MainUiState()
        compose.setContent {
            var selected by remember { mutableIntStateOf(ReceiveSimPolicy.ALL) }
            HisnSmsTheme {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        IncomingSimSelector(
                            state = state.copy(
                                forwardingConfig = ForwardingConfig(receiveSubscriptionId = selected),
                                activeSims = listOf(SimSlotInfo(1, 1, "Vodafone", ""), SimSlotInfo(2, 2, "Orange", "")),
                                permissions = state.permissions.copy(readPhoneState = true)
                            ),
                            onSelect = { selected = it },
                            onRefreshPermissions = {}
                        )
                    }
                }
            }
        }
        val activeChoice = compose.onNodeWithTag("incoming_sim_active_choice")
        activeChoice.assertTextEquals("يتم التقاط رسائل كل الشرائح.")
        compose.onNodeWithText("شريحة 2: Orange").performClick()
        activeChoice.assertTextEquals("يتم التقاط رسائل شريحة 2 فقط (Orange).")
        val test = InstrumentationRegistry.getInstrumentation()
        val image = requireNotNull(test.uiAutomation.takeScreenshot())
        test.targetContext.openFileOutput("incoming-sim-verified.png", 0).use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        image.recycle()
        compose.onNodeWithText("كل الشرائح").performClick()
        activeChoice.assertTextEquals("يتم التقاط رسائل كل الشرائح.")
    }
}
