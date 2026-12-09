package com.example.security

/**
 * The rules an issue request has to satisfy before it is sent to the server, and the shape of
 * what goes out. Pure on purpose: sending needs a network, but these decisions do not, and a
 * wrong one here is a licence bound to the wrong phone or for the wrong length.
 */
object LicenseIssuePolicy {

    const val MIN_DURATION_DAYS = 1
    const val MAX_DURATION_DAYS = 3650
    const val ANY_DEVICE = "ANY-DEVICE"
    const val MAX_LABEL_LENGTH = 80
    private const val DAY_MS = 86_400_000L

    /** The admin screen still picks a duration in milliseconds; the server takes whole days. */
    fun durationDays(durationMillis: Long): Int {
        val days = durationMillis / DAY_MS
        return days.coerceIn(MIN_DURATION_DAYS.toLong(), MAX_DURATION_DAYS.toLong()).toInt()
    }

    /** A bound licence carries the normalised device id; an unbound one carries no device. */
    fun targetDeviceId(deviceBound: Boolean, rawDeviceId: String): String =
        if (deviceBound) DeviceFingerprintProvider.normalizeDeviceId(rawDeviceId) else ANY_DEVICE

    fun label(rawLabel: String): String = rawLabel.trim().take(MAX_LABEL_LENGTH).ifBlank { "عميل" }

    /**
     * What stops the request, in the words the admin screen shows, or null when it can go.
     * The device format is checked here because the server would only answer with a 400.
     */
    fun problem(deviceBound: Boolean, normalizedDeviceId: String, durationDays: Int): String? = when {
        deviceBound && !DeviceFingerprintProvider.isValidDeviceIdFormat(normalizedDeviceId) ->
            "معرف الجهاز غير صحيح"
        durationDays !in MIN_DURATION_DAYS..MAX_DURATION_DAYS ->
            "مدة الترخيص غير صحيحة"
        else -> null
    }
}
