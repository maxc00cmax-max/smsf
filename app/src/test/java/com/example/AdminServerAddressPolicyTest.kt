package com.example

import com.example.data.AdminServerAddressPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether the admin login screen shows the server address field.
 *
 * What would have to break for these tests to fail: the pilot build putting the address field and its
 * save button back in front of a shop owner who has nothing to do with them, or a build with no baked
 * address losing the only way to point that phone at a server.
 */
class AdminServerAddressPolicyTest {

    @Test
    fun `the pilot build hides the field`() {
        assertFalse(AdminServerAddressPolicy.showServerField("https://hisn-sms-api.hisn-sms.workers.dev"))
    }

    @Test
    fun `a build with no baked address shows it`() {
        assertTrue(AdminServerAddressPolicy.showServerField(""))
        assertTrue(AdminServerAddressPolicy.showServerField("   "))
    }

    @Test
    fun `a baked value that is not a usable https address still shows the field`() {
        // If the baked value is not something the app would accept, the field is the only way back.
        assertTrue(AdminServerAddressPolicy.showServerField("http://hisn-sms-api.hisn-sms.workers.dev"))
        assertTrue(AdminServerAddressPolicy.showServerField("not a url"))
    }
}
