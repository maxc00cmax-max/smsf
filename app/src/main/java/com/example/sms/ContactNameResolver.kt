package com.example.sms

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves saved contact display names for incoming phone numbers when READ_CONTACTS is granted.
 * Cached in memory so repeated SMS from the same customer never triggers redundant provider IPC.
 */
object ContactNameResolver {

    private val cache = ConcurrentHashMap<String, String>()
    private const val MAX_CACHE_SIZE = 256

    fun formatSenderWithContact(context: Context, sender: String): String {
        val clean = sender.trim()
        if (clean.isEmpty() || !PermissionsHelper.hasContactsPermission(context)) return clean
        // Skip alphanumeric brand shortcodes (e.g. VF-Cash, BankMisr) and non-SMS labels
        if (clean.any { it.isLetter() }) return clean
        val digits = clean.count { it.isDigit() }
        if (digits < 7) return clean

        val contactName = cache[clean] ?: lookupPhoneName(context, clean).also { resolved ->
            if (cache.size >= MAX_CACHE_SIZE) cache.clear()
            cache[clean] = resolved
        }
        return if (contactName.isNotBlank() && !contactName.equals(clean, ignoreCase = true)) {
            "$contactName ($clean)"
        } else {
            clean
        }
    }

    private fun lookupPhoneName(context: Context, phone: String): String {
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(phone)
        )
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty().trim() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    internal fun clearCache() {
        cache.clear()
    }
}
