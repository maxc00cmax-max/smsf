package com.example.data

/**
 * What the panel says about a token's one login.
 *
 * She reads this to decide whether a customer needs a new token, so it has to be exact: a token that
 * has never been used, one that is in use right now, and one that was used and then logged out are
 * three different situations with three different answers.
 */
object LicenseUseStatePolicy {

    const val NEVER_USED = "لم يُستخدم بعد"
    const val IN_USE = "مستخدم الآن"
    const val USED_AND_LOGGED_OUT = "استُخدم وتم تسجيل الخروج — يحتاج توكين جديد"

    fun label(firstUsedAtMs: Long, loggedOutAtMs: Long): String = when {
        firstUsedAtMs <= 0L -> NEVER_USED
        loggedOutAtMs > 0L -> USED_AND_LOGGED_OUT
        else -> IN_USE
    }
}
