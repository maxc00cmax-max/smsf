package com.example.data

/**
 * The refusals an admin login can be given before any network call.
 *
 * Kept apart from the screen and from the client so every one of them is a test rather than a
 * sentence in a composable: the admin token is the only way into the panel, and a door that fails
 * silently or fails late is worse than one that says why.
 *
 * Anything this cannot settle locally goes to the server, and the server's own words are what she
 * sees: a wrong token is the server's refusal, not a guess made on the phone.
 */
object AdminLoginPolicy {

    const val REASON_EMPTY_TOKEN = "الصق توكين الأدمن الأول"
    const val REASON_NO_SERVER = "مفيش رابط سيرفر محفوظ على الجهاز ده. احفظ الرابط الأول."
    const val REASON_LICENCE_TOKEN = "ده توكين ترخيص، مش توكين أدمن"
    const val REASON_OFFLINE_TOKEN = "ده توكين النسخة الأوفلاين، مكانه شاشة النسخة مش هنا"
    const val REASON_SHAPE = "شكل التوكين مش صح — راجع إنك لصقت التوكين كله"

    sealed interface Verdict {
        data object Ready : Verdict

        data class Refused(val reason: String) : Verdict
    }

    /**
     * Local refusals only: everything that can be settled without touching the network.
     *
     * @param looksLikeLicenceToken true when what she pasted is a licence token (`HF1.`) or an
     * offline edition token (`smsf1.`). None of the three credentials are interchangeable, and
     * saying which one she is holding on the phone is better than a server round trip that comes
     * back "wrong token" and leaves her wondering.
     * @param tokenShaped false when the input cannot be an admin token at all after normalisation,
     * which the server would reject with the same reason after a wasted request.
     */
    fun check(
        token: String,
        serverConfigured: Boolean,
        looksLikeLicenceToken: Boolean = false,
        looksLikeOfflineToken: Boolean = false,
        tokenShaped: Boolean = true
    ): Verdict = when {
        token.isBlank() -> Verdict.Refused(REASON_EMPTY_TOKEN)
        looksLikeLicenceToken -> Verdict.Refused(REASON_LICENCE_TOKEN)
        looksLikeOfflineToken -> Verdict.Refused(REASON_OFFLINE_TOKEN)
        !tokenShaped -> Verdict.Refused(REASON_SHAPE)
        !serverConfigured -> Verdict.Refused(REASON_NO_SERVER)
        else -> Verdict.Ready
    }

    /**
     * Pasted tokens carry invisible format characters (zero-width space, right-to-left marks, byte
     * order marks) and stray spaces or newlines often enough that a token which looks right on
     * screen is refused by the server. A token has no spaces of any kind, so the field removes every
     * format character, every whitespace character and the non-breaking space, as it is typed.
     */
    fun sanitize(raw: String): String = raw.filterNot { char ->
        Character.getType(char) == Character.FORMAT.toInt() ||
            char.isWhitespace() ||
            char == '\u00A0'
    }
}
