package com.example.sms

/**
 * The capture decision table, as data.
 *
 * INVARIANT: no notification is ever dropped. Every notification leaves by exactly one of three
 * doors, and each door has a name:
 *  1. SENT — it went to at least one destination whose filter matched it.
 *  2. HELD — it is in the queue with a named reason and moves on its own when that reason clears.
 *  3. SKIPPED — a real skip (duplicate, group summary, ongoing, our own Telegram chat, the money
 *     bot), recorded as a line with its reason.
 *
 * The table below is the specification the relay follows. [CaptureMatrixTest] walks every row.
 */
object CaptureMatrix {

    /** How much of the phone the shop allowed us to read. */
    enum class Scope { ALL_APPS, SELECTED_APPS, OFF }

    /** What kind of notification arrived. */
    enum class Kind {
        WITH_TEXT,
        NO_TEXT,
        GROUP_SUMMARY,
        ONGOING,
        DUPLICATE,
        FROM_TELEGRAM_APP,
        MONEY_BOT
    }

    /**
     * One destination's verdict for THIS notification: ready-and-matching, ready-but-refused (with
     * which filter refused), or not usable at all.
     */
    enum class DestinationState {
        MATCHED,
        NOT_MATCHED_BY_PACKAGE,
        NOT_MATCHED_BY_KEYWORD,
        NOT_MATCHED_BY_REGEX,
        MUTED,
        INCOMPLETE,
        DISABLED
    }

    /** The door a notification leaves by. */
    enum class Door { SENT, HELD, SKIPPED }

    /** The named outcome. A HELD outcome always carries a reason the release matrix knows. */
    enum class Outcome(val door: Door, val reasonCode: String = "") {
        SENT(Door.SENT),
        HELD_NO_DESTINATION(Door.HELD, "no_destination"),
        HELD_NO_MATCH(Door.HELD, "no_matching_destination"),
        HELD_DESTINATION_MUTED(Door.HELD, "destination_muted"),
        HELD_CAPTURE_OFF(Door.HELD, "capture_off"),
        SKIP_NO_TEXT(Door.SKIPPED, "no_text"),
        SKIP_GROUP_SUMMARY(Door.SKIPPED, "group_summary"),
        SKIP_ONGOING(Door.SKIPPED, "ongoing"),
        SKIP_DUPLICATE(Door.SKIPPED, "duplicate"),
        SKIP_OWN_TELEGRAM(Door.SKIPPED, "own_telegram"),
        SKIP_MONEY_BOT(Door.SKIPPED, "money_bot"),
        SKIP_OUTSIDE_POLICY(Door.SKIPPED, "outside_capture_policy")
    }

    /**
     * What one notification does, given the scope it was read under, what kind it is, and the state
     * of every destination.
     *
     * The rules, in order:
     *  - The kind decides first: a duplicate, a summary, an ongoing post, our own Telegram chat and
     *    the money bot are skips, and they are skips whatever the destinations look like.
     *  - A notification with no text cannot be sent: it is a skip, not a hold.
     *  - Capture switched off means the notification was not read at all: skipped, and named.
     *  - Then the destinations decide. If at least one is ready and its filter matches, the message
     *    is SENT to every destination that matches, independently of the others. A muted, incomplete
     *    or disabled destination never blocks a ready one.
     *  - If no destination is ready at all, the message is held for want of a destination.
     *  - If every ready destination is muted, it is held as muted.
     *  - Otherwise the ready destinations exist but none matched: held, with the filters named.
     */
    fun decide(scope: Scope, kind: Kind, destinations: List<DestinationState>): Outcome {
        when (kind) {
            Kind.DUPLICATE -> return Outcome.SKIP_DUPLICATE
            Kind.GROUP_SUMMARY -> return Outcome.SKIP_GROUP_SUMMARY
            Kind.ONGOING -> return Outcome.SKIP_ONGOING
            Kind.FROM_TELEGRAM_APP -> return Outcome.SKIP_OWN_TELEGRAM
            Kind.MONEY_BOT -> return Outcome.SKIP_MONEY_BOT
            Kind.NO_TEXT -> return Outcome.SKIP_NO_TEXT
            Kind.WITH_TEXT -> Unit
        }
        if (scope == Scope.OFF) return Outcome.SKIP_OUTSIDE_POLICY

        val usable = destinations.filter {
            it == DestinationState.MATCHED ||
                it == DestinationState.NOT_MATCHED_BY_PACKAGE ||
                it == DestinationState.NOT_MATCHED_BY_KEYWORD ||
                it == DestinationState.NOT_MATCHED_BY_REGEX
        }
        if (usable.isEmpty()) {
            val muted = destinations.any { it == DestinationState.MUTED }
            return if (muted) Outcome.HELD_DESTINATION_MUTED else Outcome.HELD_NO_DESTINATION
        }
        // Independent destinations: one open one is enough, and a filtered one that refused the
        // message never blocks the one that matched it.
        return if (usable.any { it == DestinationState.MATCHED }) Outcome.SENT else Outcome.HELD_NO_MATCH
    }
}
