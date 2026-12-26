package com.example.core

/**
 * Text patterns written out instead of relying on a shorthand the two engines define differently.
 *
 * Android's ICU engine and the JDK's engine disagree about what `\s` and `\d` cover: ICU's `\s`
 * includes every Unicode space separator (a non-breaking space in a copied message, for one) and
 * its `\d` includes Arabic-Indic digits, while the JDK's are ASCII only. A pattern that leans on
 * either behaves one way in the tests and another on the phone - the same class of gap that let a
 * brace compile here and crash there.
 *
 * So the classes are spelled out once, and both engines read the same list.
 */
object TextPatterns {

    /** Every space separator plus the ASCII control whitespace, whichever engine compiles it. */
    val WHITESPACE: Regex = Regex(
        "[ \\t\\n\\x0B\\f\\r\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"
    )

    /** ASCII digits only, on both engines. */
    const val ASCII_DIGITS = "[0-9]"
}
