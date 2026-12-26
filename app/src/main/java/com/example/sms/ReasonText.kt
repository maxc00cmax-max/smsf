package com.example.sms

/**
 * Every failure text she reads is a plain sentence.
 *
 * A reason is assembled in several places - the channel's classifier, the carrier's error map, the
 * queue - and one of them shipped a placeholder that was never filled, so her dialog showed "{{}"
 * where the error code should be. Rather than trust each call site, the text is cleaned once on the
 * way out, and a test checks every code the app can produce.
 */
object ReasonText {

    private val ARTIFACTS = listOf(
        "{{}", "{}", "%1\$s", "%2\$s", "%3\$s", "%4\$s", "%d", "%s", "%1\$d", "%2\$d"
    )

    fun clean(raw: String): String {
        var text = raw
        // A data-class dump can reach a text field through a bad interpolation; cut it off.
        val debugAt = text.indexOf("Input(")
        if (debugAt >= 0) text = text.substring(0, debugAt)
        for (artifact in ARTIFACTS) {
            text = text.replace(artifact, "")
        }
        text = text.replace("()", "").replace("  ", " ").replace(" :", ":").trim()
        return text.ifBlank { "تعذر الإرسال — راجع سجل الرسائل للتفاصيل" }
    }
}
