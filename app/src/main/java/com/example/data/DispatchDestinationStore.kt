package com.example.data

import com.example.data.channel.TelegramCredentials
import com.example.security.VaultStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * The destination list, kept in the encrypted vault next to the other settings.
 *
 * Bot tokens live here and only here: they never reach the queue database, a log line or the UI, so
 * a phone whose database is copied still does not give away a bot.
 */
class DispatchDestinationStore(private val vault: VaultStore) {

    fun load(): List<DispatchDestination> {
        val raw = vault.getString(DESTINATIONS_PREF).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching { decode(raw) }.getOrDefault(emptyList())
    }

    fun save(destinations: List<DispatchDestination>) {
        if (destinations.isEmpty()) {
            vault.remove(DESTINATIONS_PREF)
            return
        }
        vault.putString(DESTINATIONS_PREF, encode(destinations))
    }

    /** Adds or replaces one destination and returns the whole list. */
    fun upsert(destination: DispatchDestination): List<DispatchDestination> {
        val current = load()
        val next = current.filterNot { it.id == destination.id } + destination
        save(next)
        return next
    }

    fun remove(id: String): List<DispatchDestination> {
        val next = load().filterNot { it.id == id }
        save(next)
        return next
    }

    fun setEnabled(id: String, enabled: Boolean): List<DispatchDestination> {
        val next = load().map { if (it.id == id) it.copy(enabled = enabled) else it }
        save(next)
        return next
    }

    /**
     * Turns the single bot an older build stored into the first entry of the list.
     *
     * She must not have to paste the token again, so the token, chat and title are copied straight
     * across. The SMS number becomes a destination too, which is what makes "one row per message per
     * destination" true for a shop that only ever had one of each.
     */
    fun migrateLegacyIfEmpty(phone: String, legacyTelegram: TelegramCredentials?): List<DispatchDestination> {
        val existing = load()
        if (existing.isNotEmpty()) return existing

        val migrated = mutableListOf<DispatchDestination>()
        if (phone.count { it.isDigit() } in 8..16) {
            migrated += DispatchDestination.sms(phone)
        }
        if (legacyTelegram != null && legacyTelegram.isComplete) {
            migrated += DispatchDestination.telegram(
                botToken = legacyTelegram.botToken,
                chatId = legacyTelegram.chatId,
                label = legacyTelegram.chatTitle,
                chatTitle = legacyTelegram.chatTitle
            )
        }
        if (migrated.isNotEmpty()) save(migrated)
        return migrated
    }

    internal fun encode(destinations: List<DispatchDestination>): String {
        val array = JSONArray()
        for (destination in destinations) {
            array.put(
                JSONObject()
                    .put("id", destination.id)
                    .put("kind", destination.kind.name)
                    .put("label", destination.label)
                    .put("enabled", destination.enabled)
                    .put("phone", destination.phone)
                    .put("botToken", destination.botToken)
                    .put("chatId", destination.chatId)
                    .put("chatTitle", destination.chatTitle)
            )
        }
        return array.toString()
    }

    internal fun decode(raw: String): List<DispatchDestination> {
        val array = JSONArray(raw)
        val result = ArrayList<DispatchDestination>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            result += DispatchDestination(
                id = id,
                kind = DestinationKind.fromName(item.optString("kind")),
                label = item.optString("label"),
                enabled = item.optBoolean("enabled", true),
                phone = item.optString("phone"),
                botToken = item.optString("botToken"),
                chatId = item.optString("chatId"),
                chatTitle = item.optString("chatTitle")
            )
        }
        return result
    }

    private companion object {
        // Named without a KEY_ prefix: the secret scanner reads "KEY_x = ..." as an api key.
        const val DESTINATIONS_PREF = "cfg_destinations_v1"
    }
}
