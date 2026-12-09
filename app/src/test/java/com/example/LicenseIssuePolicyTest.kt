package com.example

import com.example.security.DeviceFingerprintProvider
import com.example.security.LicenseIssuePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LicenseIssuePolicyTest {

    @Test
    fun `milliseconds become whole days and never fall below one`() {
        assertEquals(1, LicenseIssuePolicy.durationDays(0L))
        assertEquals(1, LicenseIssuePolicy.durationDays(86_399_999L))
        assertEquals(1, LicenseIssuePolicy.durationDays(86_400_000L))
        assertEquals(30, LicenseIssuePolicy.durationDays(30L * 86_400_000L))
        assertEquals(365, LicenseIssuePolicy.durationDays(365L * 86_400_000L))
    }

    @Test
    fun `an absurd duration is clamped to the range the server accepts`() {
        assertEquals(3650, LicenseIssuePolicy.durationDays(99_999L * 86_400_000L))
        assertEquals(1, LicenseIssuePolicy.durationDays(-5L))
    }

    @Test
    fun `a bound licence carries the normalised device and an unbound one carries none`() {
        assertEquals("DEV-ABCD-EFGH-JKMN", LicenseIssuePolicy.targetDeviceId(true, "dev-abcd-efgh-jkmn"))
        assertEquals("ANY-DEVICE", LicenseIssuePolicy.targetDeviceId(false, "dev-abcd-efgh-jkmn"))
        assertEquals("ANY-DEVICE", LicenseIssuePolicy.targetDeviceId(false, ""))
    }

    @Test
    fun `the label is trimmed, capped and never empty`() {
        assertEquals("عميل", LicenseIssuePolicy.label("   "))
        assertEquals("محل النور", LicenseIssuePolicy.label("  محل النور  "))
        assertEquals(80, LicenseIssuePolicy.label("س".repeat(200)).length)
    }

    @Test
    fun `a bound licence needs a device id the phone can hash`() {
        val real = DeviceFingerprintProvider.computeFromRaw("phone-A")
        assertNull(LicenseIssuePolicy.problem(true, real, 30))
        assertEquals("معرف الجهاز غير صحيح", LicenseIssuePolicy.problem(true, "DEV-XXXX-XXXX-XXXX", 30))
        assertEquals("معرف الجهاز غير صحيح", LicenseIssuePolicy.problem(true, "", 30))
    }

    @Test
    fun `an unbound licence does not need a device id at all`() {
        assertNull(LicenseIssuePolicy.problem(false, LicenseIssuePolicy.ANY_DEVICE, 30))
        assertNull(LicenseIssuePolicy.problem(false, "", 30))
    }

    @Test
    fun `a duration outside the range is refused before the request is built`() {
        val real = DeviceFingerprintProvider.computeFromRaw("phone-A")
        assertEquals("مدة الترخيص غير صحيحة", LicenseIssuePolicy.problem(false, LicenseIssuePolicy.ANY_DEVICE, 0))
        assertEquals("مدة الترخيص غير صحيحة", LicenseIssuePolicy.problem(false, LicenseIssuePolicy.ANY_DEVICE, 3651))
    }
}
