package com.example

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.DispatchDestinationStore
import com.example.data.channel.TelegramCredentials
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The destination list, and the one thing she must never have to do again: paste the bot token.
 *
 * An older build stored a single bot. Upgrading must turn that into the first entry of the list
 * with the token intact, exactly once, and adding a second bot must leave the first one alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DispatchDestinationStoreTest {

    private class FakeVault : VaultStore {
        val values = mutableMapOf<String, String>()

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getString(key: String): String? = values[key]
        override fun putLong(key: String, value: Long) = Unit
        override fun getLong(key: String, defaultValue: Long): Long = defaultValue
        override fun putInt(key: String, value: Int) = Unit
        override fun getInt(key: String, defaultValue: Int): Int = defaultValue
        override fun putBoolean(key: String, value: Boolean) = Unit
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = defaultValue
        override fun remove(key: String) {
            values.remove(key)
        }
        override fun flushWrites(): Boolean = true
    }

    private val legacy = TelegramCredentials(
        botToken = "123456:legacy-token",
        chatId = "-100999",
        chatType = "supergroup",
        chatTitle = "محل الحصن"
    )

    @Test
    fun theListSurvivesTheVaultRoundTrip() {
        val store = DispatchDestinationStore(FakeVault())
        val bot = DispatchDestination.telegram(botToken = "1:abc", chatId = "55", label = "بوت")
        store.save(listOf(bot, DispatchDestination.sms("01012345678")))

        val loaded = store.load()
        assertEquals(2, loaded.size)
        assertEquals("1:abc", loaded.first().botToken)
        assertEquals("بوت", loaded.first().displayLabel())
        assertEquals(DestinationKind.SMS, loaded.last().kind)
    }

    @Test
    fun theSingleBotOfTheOlderBuildIsMigratedWithoutAskingForTheTokenAgain() {
        val store = DispatchDestinationStore(FakeVault())

        val migrated = store.migrateLegacyIfEmpty(phone = "01012345678", legacyTelegram = legacy)

        assertEquals(2, migrated.size)
        val bot = migrated.single { it.kind == DestinationKind.TELEGRAM }
        assertEquals("the token is copied, never re-typed", "123456:legacy-token", bot.botToken)
        assertEquals("-100999", bot.chatId)
        assertEquals("محل الحصن", bot.displayLabel())
        assertTrue(bot.isComplete)
        assertEquals("01012345678", migrated.single { it.kind == DestinationKind.SMS }.phone)
    }

    @Test
    fun migratingTwiceDoesNotDuplicateAnything() {
        val store = DispatchDestinationStore(FakeVault())

        store.migrateLegacyIfEmpty("01012345678", legacy)
        val second = store.migrateLegacyIfEmpty("01012345678", legacy)

        assertEquals(2, second.size)
    }

    @Test
    fun addingASecondBotLeavesTheFirstOneInPlace() {
        val store = DispatchDestinationStore(FakeVault())
        store.migrateLegacyIfEmpty("01012345678", legacy)

        val after = store.upsert(
            DispatchDestination.telegram(botToken = "2:second", chatId = "-200", label = "بوت ثانٍ")
        )

        assertEquals(3, after.size)
        assertEquals("123456:legacy-token", after.single { it.chatId == "-100999" }.botToken)
        assertEquals("2:second", after.single { it.chatId == "-200" }.botToken)
    }

    @Test
    fun reAddingTheSameChatReplacesItInsteadOfDuplicating() {
        val store = DispatchDestinationStore(FakeVault())
        store.upsert(DispatchDestination.telegram(botToken = "1:old", chatId = "55", label = "قديم"))

        val after = store.upsert(DispatchDestination.telegram(botToken = "1:new", chatId = "55", label = "جديد"))

        assertEquals(1, after.size)
        assertEquals("1:new", after.single().botToken)
        assertEquals("جديد", after.single().label)
    }

    @Test
    fun aDestinationCanBeSwitchedOffAndRemoved() {
        val store = DispatchDestinationStore(FakeVault())
        val bot = DispatchDestination.telegram(botToken = "1:abc", chatId = "55", label = "بوت")
        store.upsert(bot)

        assertFalse(store.setEnabled(bot.id, false).single().enabled)
        assertTrue(store.load().single().enabled.not())
        assertTrue(store.remove(bot.id).isEmpty())
    }

    @Test
    fun anEmptyVaultMigratesToNothingRatherThanAnEmptyDestination() {
        val store = DispatchDestinationStore(FakeVault())
        assertTrue(store.migrateLegacyIfEmpty(phone = "", legacyTelegram = null).isEmpty())
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun removingTheOnlyBotDoesNotBringBackTheLegacyBot() {
        val store = DispatchDestinationStore(FakeVault())
        val destination = store.migrateLegacyIfEmpty("", legacy).single()
        store.remove(destination.id)
        assertTrue(store.migrateLegacyIfEmpty("", legacy).isEmpty())
    }
}
