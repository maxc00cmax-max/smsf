package com.example.sms

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.app.NotificationManagerCompat
import com.example.ui.theme.HisnSmsTheme

/**
 * The trampoline that actually turns the display on.
 *
 * It draws nothing she has to read: it asks the window to turn the screen on and to show over the
 * lock screen, clears its own wake notification, and closes itself. Everything visible after that is
 * the app she was already in.
 */
class ScreenWakeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching {
            NotificationManagerCompat.from(this).cancel(ScreenWake.NOTIFICATION_ID)
        }
        // Nothing to compose: the window is translucent and this activity exists only to light the
        // display. Closing it at once would let the screen fall back asleep, so it stays for a
        // moment and then goes.
        setContent { HisnSmsTheme { } }
        window.decorView.postDelayed({ finish() }, HOLD_MS)
    }

    private companion object {
        const val HOLD_MS = 2_000L
    }
}
