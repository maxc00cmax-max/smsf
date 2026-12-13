package com.example

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.sms.BootAndTimeReceiver
import com.example.sms.NotificationRelayService
import com.example.sms.SmsBroadcastReceiver
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Round five: the Android surface, asked of the package manager rather than read off the manifest.
 *
 * What would have to break for these tests to fail:
 * - the app becoming debuggable in a build that ships (which would expose the vault to anyone with
 *   adb), or backups being switched back on so the licence and admin state travel to another phone;
 * - cleartext HTTP becoming permitted, which would let the admin token leave the phone unencrypted;
 * - a component being exported with no permission to guard it, which is how another app gets to
 *   talk to the forwarding service or the notification listener.
 */
@RunWith(AndroidJUnit4::class)
class RoundFiveAndroidSurfaceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pm = context.packageManager

    @Test
    fun theAppCannotBeBackedUpOffThePhone() {
        val flags = context.applicationInfo.flags
        assertTrue(
            "allowBackup must stay off: the vault holds the admin session and the licence state",
            (flags and ApplicationInfo.FLAG_ALLOW_BACKUP) == 0
        )
    }

    // "Not debuggable" is not asserted here on purpose: these tests run against the debug build,
    // which is debuggable by definition, so the check would fail on every green run and pass on
    // nothing. The shipped build is proved where it exists - the release APK's own manifest is read
    // in the release step and its debuggable attribute is reported there.

    @Test
    fun cleartextHttpIsRefused() {
        assertFalse(
            "the admin token travels over HTTPS only; cleartext must be refused by the platform",
            NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted
        )
    }

    /**
     * Two components are exported with no permission, and both have to be:
     *
     * - MainActivity is the launcher, which the system starts by definition;
     * - BootAndTimeReceiver listens for boot and time broadcasts, which the system sends and an app
     *   cannot be asked to hold a permission for. It also accepts two OEM quickboot actions that are
     *   not protected, so another app could send one. What that reaches is [BootRearmPolicy]: a
     *   re-arm that only starts a service the shop's own configuration already says should run. It
     *   cannot read a message, change a setting or reach the vault, so it is accepted rather than
     *   locked, and this test is what keeps the list from growing quietly.
     */
    @Test
    fun nothingIsExportedWithoutAPermissionExceptTheTwoThatMustBe() {
        val allowed = setOf(
            "${context.packageName}.MainActivity",
            "${context.packageName}.sms.BootAndTimeReceiver"
        )
        // Only the app's own components: the debug build also merges components from compose
        // tooling and androidx, which the release APK does not carry, and the release manifest is
        // read separately when the artifact is checked.
        val info = pm.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES
        )
        val unguarded = buildList {
            val own = context.packageName + "."
            info.activities.orEmpty().forEach { component ->
                if (component.exported && component.permission == null && component.name !in allowed &&
                    component.name.startsWith(own)
                ) {
                    add("activity ${component.name}")
                }
            }
            info.receivers.orEmpty().forEach { component ->
                if (component.exported && component.permission == null && component.name !in allowed &&
                    component.name.startsWith(own)
                ) {
                    add("receiver ${component.name}")
                }
            }
            info.services.orEmpty().forEach { component ->
                if (component.exported && component.permission == null && component.name !in allowed &&
                    component.name.startsWith(own)
                ) {
                    add("service ${component.name}")
                }
            }
        }
        assertTrue("exported with no permission to guard it: $unguarded", unguarded.isEmpty())
    }

    @Test
    fun thePiecesTheAppCannotWorkWithoutAreStillDeclared() {
        // Present, and each of them either not exported or guarded by the system permission it needs.
        val sms = pm.getReceiverInfo(ComponentName(context, SmsBroadcastReceiver::class.java), 0)
        assertNotNull("the SMS receiver needs its system permission", sms.permission)

        val listener = pm.getServiceInfo(ComponentName(context, NotificationRelayService::class.java), 0)
        assertNotNull("the notification listener needs its system permission", listener.permission)

        pm.getReceiverInfo(ComponentName(context, BootAndTimeReceiver::class.java), 0)
    }
}
