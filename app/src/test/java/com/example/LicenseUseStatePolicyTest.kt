package com.example

import com.example.data.LicenseUseStatePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one line the panel shows about a token's login.
 *
 * What would have to break for these tests to fail: a token that was never used reading as in use, a
 * logged-out token reading as still in use (which would stop her issuing the replacement the
 * customer needs), or a token in use reading as never used.
 */
class LicenseUseStatePolicyTest {

    @Test
    fun `a fresh token has not been used`() {
        assertEquals(LicenseUseStatePolicy.NEVER_USED, LicenseUseStatePolicy.label(0L, 0L))
    }

    @Test
    fun `a token in use says so`() {
        assertEquals(LicenseUseStatePolicy.IN_USE, LicenseUseStatePolicy.label(1_800_000_000_000L, 0L))
    }

    @Test
    fun `a logged-out token needs a new one`() {
        assertEquals(
            LicenseUseStatePolicy.USED_AND_LOGGED_OUT,
            LicenseUseStatePolicy.label(1_800_000_000_000L, 1_800_000_100_000L)
        )
    }
}
