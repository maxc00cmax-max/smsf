package com.example.sms

/**
 * A ledger write that keeps failing must be said out loud once, not swallowed.
 *
 * The write is wrapped so it can never cost a forward, which also means its failure is invisible.
 * Three failures in a row is a pattern, not a blip: the app status says so once, and the warning comes
 * back only after the ledger has written successfully and broken again.
 */
object LedgerWriteHealth {

    const val FAILURES_BEFORE_WARNING = 3

    private var consecutiveFailures = 0
    private var reported = false
    private var pendingWarning: String? = null

    @Synchronized
    fun recordFailure() {
        consecutiveFailures++
        if (consecutiveFailures >= FAILURES_BEFORE_WARNING && !reported) {
            reported = true
            pendingWarning = WARNING
        }
    }

    @Synchronized
    fun recordSuccess() {
        consecutiveFailures = 0
        reported = false
    }

    /** Hands the warning over exactly once; a second read returns null. */
    @Synchronized
    fun takeWarning(): String? {
        val warning = pendingWarning
        pendingWarning = null
        return warning
    }

    @Synchronized
    fun resetForTest() {
        consecutiveFailures = 0
        reported = false
        pendingWarning = null
    }

    const val WARNING = "الرسائل بتتسجل للتحويل، لكن سجل الفلوس مش بيتكتب. الأرقام ممكن تكون ناقصة."
}
