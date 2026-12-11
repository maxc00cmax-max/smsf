package com.example

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.sms.BootAndTimeReceiver
import com.example.sms.SmsBroadcastReceiver
import com.example.sms.SmsForwardService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Round four: the Android surface the new work leans on.
 *
 * The money bot and the offline gate are useless if the pieces they ride on are not declared as this
 * build actually ships them, and a manifest mistake is invisible in a unit test. So this asks the
 * package manager what is really there.
 *
 * What would have to break for these tests to fail: the forwarding service becoming exported, the
 * boot receiver disappearing (which would leave forwarding dead after a restart), the money bot
 * losing INTERNET, the foreground service losing its special-use type, or an SMS permission going.
 */
@RunWith(AndroidJUnit4::class)
class Round4AndroidSurfaceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theForwardingServiceIsDeclaredAndNotExported() {
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, SmsForwardService::class.java),
            0
        )
        assertFalse("another app must not be able to start the forwarding service", info.exported)
    }

    @Test
    fun theReceiversThatKeepItAliveAreDeclared() {
        context.packageManager.getReceiverInfo(ComponentName(context, BootAndTimeReceiver::class.java), 0)
        context.packageManager.getReceiverInfo(ComponentName(context, SmsBroadcastReceiver::class.java), 0)
    }

    @Test
    fun everyPermissionTheWorkNeedsIsRequested() {
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
            .toSet()
        val needed = setOf(
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.FOREGROUND_SERVICE,
            Manifest.permission.RECEIVE_BOOT_COMPLETED,
            Manifest.permission.WAKE_LOCK,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val missing = needed - requested
        assertTrue("missing permissions: $missing", missing.isEmpty())
        assertTrue(
            "the special-use foreground type needs its permission on modern Android",
            requested.contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
        )
    }

    @Test
    fun theServiceKeepsItsSpecialUseForegroundType() {
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, SmsForwardService::class.java),
            0
        )
        assertEquals(
            "the forwarding service must keep the special-use foreground type it declares",
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
    }
}
