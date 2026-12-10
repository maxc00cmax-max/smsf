package com.example

import com.example.sms.SmsMirrorPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The notification is a second copy only when the SMS path already holds the same message for that
 * same destination. Getting this wrong in either direction is expensive: a false match drops a real
 * message, and a missed match sends the shop the same payment twice.
 */
class SmsMirrorPolicyTest {

    private val identity = "inbox:1700000000000:42:1"

    private fun context(
        smsSourceReady: Boolean = true,
        hasSmsReadPermission: Boolean = true,
        isDefaultSmsPackage: Boolean = true,
        identities: List<String> = listOf(identity),
        destinationIds: List<String> = listOf("bot-main", "sms-shop")
    ) = SmsMirrorPolicy.Context(smsSourceReady, hasSmsReadPermission, isDefaultSmsPackage, identities, destinationIds)

    @Test
    fun anSmsAlreadyQueuedMakesTheNotificationADuplicate() = runBlocking {
        val mirrored = SmsMirrorPolicy.mirroredDestinations(context()) { id, _ -> id == identity }
        assertEquals(setOf("bot-main", "sms-shop"), mirrored)
    }

    @Test
    fun aNotificationThatArrivesBeforeTheSmsLandsIsNotYetADuplicate() = runBlocking {
        // The listener rechecks; this is the first pass, where the inbox row does not exist yet.
        assertTrue(SmsMirrorPolicy.mirroredDestinations(context(identities = emptyList())) { _, _ -> true }.isEmpty())
    }

    @Test
    fun aNotificationFromAnotherAppIsNeverMirrored() = runBlocking {
        assertTrue(SmsMirrorPolicy.mirroredDestinations(context(isDefaultSmsPackage = false)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun nothingIsMirroredWhenTheShopTurnedTheSmsSourceOff() = runBlocking {
        assertTrue(SmsMirrorPolicy.mirroredDestinations(context(smsSourceReady = false)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun nothingIsMirroredWithoutSmsReadPermission() = runBlocking {
        assertTrue(SmsMirrorPolicy.mirroredDestinations(context(hasSmsReadPermission = false)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun onlyTheDestinationThatHoldsTheSmsIsSkipped() = runBlocking {
        val mirrored = SmsMirrorPolicy.mirroredDestinations(context()) { _, destinationId ->
            destinationId == "bot-main"
        }
        assertEquals(setOf("bot-main"), mirrored)
    }

    @Test
    fun noDestinationsMeansNothingToSkip() = runBlocking {
        assertTrue(
            SmsMirrorPolicy.mirroredDestinations(context(destinationIds = emptyList())) { _, _ -> true }.isEmpty()
        )
    }

    @Test
    fun theSameRowIsNotCountedForADestinationThatHasNoCopy() = runBlocking {
        val mirrored = SmsMirrorPolicy.mirroredDestinations(
            context(identities = listOf(identity, "inbox:1700000000001:43:1"))
        ) { id, destinationId -> id == "inbox:1700000000001:43:1" && destinationId == "sms-shop" }
        assertEquals(setOf("sms-shop"), mirrored)
    }
}
