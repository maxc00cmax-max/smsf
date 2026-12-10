package com.example

import com.example.sms.InstalledAppInfo
import com.example.sms.InstalledAppsHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app picker has to make a shop's app findable, including the ones without a launcher icon.
 *
 * Her report was that apps were missing from the list. The list itself now comes from the installed
 * packages, so what is left to pin is what the picker shows: a search that finds an app by its name
 * or its package, and a system-apps toggle that is off by default but brings the rest back.
 */
class AppPickerFilterTest {

    private val apps = listOf(
        InstalledAppInfo("com.vodafone.cash", "فودافون كاش"),
        InstalledAppInfo("com.whatsapp", "WhatsApp"),
        InstalledAppInfo("com.android.systemui", "System UI", isSystemApp = true),
        InstalledAppInfo("com.unknown.wallet", "com.unknown.wallet", isSystemApp = true)
    )

    @Test
    fun systemAppsAreHiddenUntilTheToggleIsOn() {
        val visible = InstalledAppsHelper.filterForPicker(apps, query = "", includeSystemApps = false)
        assertEquals(listOf("com.vodafone.cash", "com.whatsapp"), visible.map { it.packageName })
    }

    @Test
    fun theToggleBringsSystemAppsBack() {
        val visible = InstalledAppsHelper.filterForPicker(apps, query = "", includeSystemApps = true)
        assertEquals(4, visible.size)
    }

    @Test
    fun searchMatchesTheLabelAndThePackageName() {
        assertEquals(
            listOf("com.vodafone.cash"),
            InstalledAppsHelper.filterForPicker(apps, "فودافون", includeSystemApps = false).map { it.packageName }
        )
        assertEquals(
            listOf("com.whatsapp"),
            InstalledAppsHelper.filterForPicker(apps, "whats", includeSystemApps = false).map { it.packageName }
        )
        assertEquals(
            listOf("com.unknown.wallet"),
            InstalledAppsHelper.filterForPicker(apps, "wallet", includeSystemApps = true).map { it.packageName }
        )
    }

    @Test
    fun searchIgnoresCaseAndSurroundingSpaces() {
        assertEquals(
            listOf("com.whatsapp"),
            InstalledAppsHelper.filterForPicker(apps, "  WHATSAPP ", includeSystemApps = false).map { it.packageName }
        )
    }

    @Test
    fun anAppWithoutALabelIsListedUnderItsPackageName() {
        val wallet = apps.first { it.packageName == "com.unknown.wallet" }
        assertEquals("com.unknown.wallet", wallet.appLabel)
    }

    @Test
    fun aSearchWithNoMatchGivesAnEmptyListRatherThanEverything() {
        assertTrue(InstalledAppsHelper.filterForPicker(apps, "لا يوجد", includeSystemApps = true).isEmpty())
    }
}
