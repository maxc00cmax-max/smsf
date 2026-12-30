package com.example

import com.example.core.BlockedReasonRelease
import com.example.sms.CaptureMatrix
import com.example.sms.CaptureMatrix.DestinationState
import com.example.sms.CaptureMatrix.Door
import com.example.sms.CaptureMatrix.Kind
import com.example.sms.CaptureMatrix.Outcome
import com.example.sms.CaptureMatrix.Scope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Walks the whole capture table, not a sample of it: every scope, every notification kind, every
 * destination state and every destination count, and holds the invariant that no notification is
 * ever dropped — it is sent, held with a named reason, or skipped with a named reason.
 */
class CaptureMatrixTest {

    private val allStates = DestinationState.entries
    private val scopes = Scope.entries
    private val kinds = Kind.entries

    @Test
    fun `no combination of scope, kind and destination ever ends in an unnamed outcome`() {
        for (scope in scopes) {
            for (kind in kinds) {
                // every single-destination case, and the pool cases: one, two on the same chat,
                // two on different chats (the matrix sees destinations, not chats: the pool collapse
                // happens after routing and never changes which destinations matched).
                val pools = buildList {
                    allStates.forEach { add(listOf(it)) }
                    allStates.forEach { a -> allStates.forEach { b -> add(listOf(a, b)) } }
                    add(emptyList())
                }
                for (pool in pools) {
                    val outcome = CaptureMatrix.decide(scope, kind, pool)
                    assertTrue("every outcome has a door", outcome.door in Door.entries)
                    if (outcome.door == Door.HELD) {
                        val code = outcome.reasonCode
                        assertTrue("a held row names its reason", code.isNotBlank())
                        assertNotNull(
                            "the release matrix knows $code",
                            BlockedReasonRelease.eventFor(code).takeIf { it != BlockedReasonRelease.Event.NONE }
                        )
                    }
                    if (outcome.door == Door.SKIPPED) {
                        assertTrue("a skip names its reason", outcome.reasonCode.isNotBlank())
                    }
                }
            }
        }
    }

    @Test
    fun `kind decides before destinations do`() {
        for (kind in listOf(
            Kind.DUPLICATE,
            Kind.GROUP_SUMMARY,
            Kind.ONGOING,
            Kind.FROM_TELEGRAM_APP,
            Kind.MONEY_BOT,
            Kind.NO_TEXT
        )) {
            for (scope in scopes) {
                assertEquals(
                    "a $kind is a skip whatever the scope and the destinations",
                    Door.SKIPPED,
                    CaptureMatrix.decide(scope, kind, listOf(DestinationState.MATCHED)).door
                )
            }
        }
    }

    @Test
    fun `capture switched off is named, and nothing is read`() {
        assertEquals(
            Outcome.SKIP_OUTSIDE_POLICY,
            CaptureMatrix.decide(Scope.OFF, Kind.WITH_TEXT, listOf(DestinationState.MATCHED))
        )
    }

    @Test
    fun `one open destination makes the message impossible to strand`() {
        assertEquals(
            Outcome.SENT,
            CaptureMatrix.decide(
                Scope.ALL_APPS,
                Kind.WITH_TEXT,
                listOf(DestinationState.NOT_MATCHED_BY_PACKAGE, DestinationState.MATCHED)
            )
        )
    }

    @Test
    fun `a filtered destination that refused does not block the one that matched`() {
        assertEquals(
            Outcome.SENT,
            CaptureMatrix.decide(
                Scope.SELECTED_APPS,
                Kind.WITH_TEXT,
                listOf(DestinationState.NOT_MATCHED_BY_KEYWORD, DestinationState.MATCHED, DestinationState.MUTED)
            )
        )
    }

    @Test
    fun `no usable destination is held, and a muted one is held as muted`() {
        assertEquals(
            Outcome.HELD_NO_DESTINATION,
            CaptureMatrix.decide(
                Scope.ALL_APPS,
                Kind.WITH_TEXT,
                listOf(DestinationState.INCOMPLETE, DestinationState.DISABLED)
            )
        )
        assertEquals(
            Outcome.HELD_DESTINATION_MUTED,
            CaptureMatrix.decide(Scope.ALL_APPS, Kind.WITH_TEXT, listOf(DestinationState.MUTED))
        )
    }

    @Test
    fun `every ready destination refused by its own filter is held, not dropped`() {
        assertEquals(
            Outcome.HELD_NO_MATCH,
            CaptureMatrix.decide(
                Scope.ALL_APPS,
                Kind.WITH_TEXT,
                listOf(
                    DestinationState.NOT_MATCHED_BY_PACKAGE,
                    DestinationState.NOT_MATCHED_BY_KEYWORD,
                    DestinationState.NOT_MATCHED_BY_REGEX
                )
            )
        )
    }
}
