package com.example

import com.example.security.PendingLicenseRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * When the app may reuse the request id of a licence issue it never got an answer for.
 *
 * Reusing it is the whole point: the server answers a repeated id with the licence it already
 * signed, so the admin's second tap on a dropped connection recovers the sale instead of charging
 * for a second licence.
 */
class PendingLicenseRequestTest {

    private var minted = 0
    private val mint: () -> String = { "req-${++minted}" }

    private fun pending(nowMs: Long = 1_000L) = PendingLicenseRequest(
        requestId = "req-old",
        label = "متجر النور",
        deviceBound = true,
        durationDays = 30,
        createdAtMs = nowMs
    )

    @Test
    fun reusesTheIdForTheSameOrderInsideTheWindow() {
        val resolved = PendingLicenseRequest.resolve(
            existing = pending(nowMs = 1_000L),
            label = "متجر النور",
            deviceBound = true,
            durationDays = 30,
            nowMs = 1_000L + PendingLicenseRequest.WINDOW_MS,
            newRequestId = mint
        )
        assertEquals("req-old", resolved.requestId)
        assertEquals(0, minted)
    }

    @Test
    fun mintsANewIdForADifferentOrder() {
        val differentLabel = PendingLicenseRequest.resolve(pending(), "متجر آخر", true, 30, 2_000L, mint)
        assertNotEquals("req-old", differentLabel.requestId)

        val differentDuration = PendingLicenseRequest.resolve(pending(), "متجر النور", true, 365, 2_000L, mint)
        assertNotEquals("req-old", differentDuration.requestId)

        val differentBinding = PendingLicenseRequest.resolve(pending(), "متجر النور", false, 30, 2_000L, mint)
        assertNotEquals("req-old", differentBinding.requestId)
    }

    @Test
    fun mintsANewIdOnceTheWindowHasPassed() {
        val stale = PendingLicenseRequest.resolve(
            existing = pending(nowMs = 1_000L),
            label = "متجر النور",
            deviceBound = true,
            durationDays = 30,
            nowMs = 1_000L + PendingLicenseRequest.WINDOW_MS + 1L,
            newRequestId = mint
        )
        assertNotEquals("req-old", stale.requestId)
        assertEquals(1, minted)
    }

    @Test
    fun aClockThatWentBackwardsDoesNotResurrectAnOldRequest() {
        val resolved = PendingLicenseRequest.resolve(
            existing = pending(nowMs = 10_000L),
            label = "متجر النور",
            deviceBound = true,
            durationDays = 30,
            nowMs = 5_000L,
            newRequestId = mint
        )
        assertNotEquals("req-old", resolved.requestId)
    }

    @Test
    fun roundTripsThroughTheVaultString() {
        val original = pending(nowMs = 42L)
        val decoded = PendingLicenseRequest.decode(original.encode())
        assertEquals(original, decoded)
    }

    @Test
    fun aLabelWithTheDelimiterStillRoundTrips() {
        val original = pending().copy(label = "متجر | فرع 2")
        val decoded = PendingLicenseRequest.decode(original.encode())
        assertEquals("متجر | فرع 2", decoded?.label)
        assertEquals(original.requestId, decoded?.requestId)
    }

    @Test
    fun refusesAnythingItCannotTrust() {
        assertNull(PendingLicenseRequest.decode(null))
        assertNull(PendingLicenseRequest.decode(""))
        assertNull(PendingLicenseRequest.decode("|1|30|1000|متجر"))
        assertNull(PendingLicenseRequest.decode("req|1|not-a-number|1000|متجر"))
        assertNull(PendingLicenseRequest.decode("req|1|30|not-a-time|متجر"))
        assertNull(PendingLicenseRequest.decode("req|1|30"))
    }
}
