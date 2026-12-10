package com.example.security

/**
 * The last licence issue the admin asked the server for, kept until it is answered.
 *
 * The server deduplicates on the request id: a second request carrying the same id is answered
 * with the token it already signed. That only protects a shop when the app sends the same id
 * twice, and the app used to mint a fresh id on every tap, so a reply lost in transit ended with
 * the admin issuing a second licence for the same sale. Keeping the pending request here makes the
 * retry actually a retry.
 */
data class PendingLicenseRequest(
    val requestId: String,
    val label: String,
    val deviceBound: Boolean,
    val durationDays: Int,
    val createdAtMs: Long
) {

    fun matches(label: String, deviceBound: Boolean, durationDays: Int): Boolean =
        this.label == label && this.deviceBound == deviceBound && this.durationDays == durationDays

    fun isFresh(nowMs: Long): Boolean = nowMs - createdAtMs in 0..WINDOW_MS

    /** Stored as one delimited string so it fits the vault's plain string values. */
    fun encode(): String = listOf(
        requestId,
        if (deviceBound) "1" else "0",
        durationDays.toString(),
        createdAtMs.toString(),
        // The label is last and decode splits with a limit, so a label that contains the
        // delimiter still round-trips exactly.
        label
    ).joinToString("|")

    companion object {
        /** Long enough to cover a retry, short enough that yesterday's intent cannot be reused. */
        const val WINDOW_MS: Long = 15L * 60L * 1000L

        fun decode(raw: String?): PendingLicenseRequest? {
            val parts = raw?.split("|", limit = 5) ?: return null
            if (parts.size != 5) return null
            val requestId = parts[0].trim()
            if (requestId.isEmpty()) return null
            val durationDays = parts[2].toIntOrNull() ?: return null
            val createdAtMs = parts[3].toLongOrNull() ?: return null
            return PendingLicenseRequest(
                requestId = requestId,
                label = parts[4],
                deviceBound = parts[1] == "1",
                durationDays = durationDays,
                createdAtMs = createdAtMs
            )
        }

        /**
         * The request to send: the pending one when it is the same order and still recent, and a
         * new one otherwise. A different label, device or duration is a different licence, so it
         * gets its own id.
         */
        fun resolve(
            existing: PendingLicenseRequest?,
            label: String,
            deviceBound: Boolean,
            durationDays: Int,
            nowMs: Long,
            newRequestId: () -> String
        ): PendingLicenseRequest {
            val reusable = existing?.takeIf {
                it.isFresh(nowMs) && it.matches(label, deviceBound, durationDays)
            }
            return reusable ?: PendingLicenseRequest(
                requestId = newRequestId(),
                label = label,
                deviceBound = deviceBound,
                durationDays = durationDays,
                createdAtMs = nowMs
            )
        }
    }
}
