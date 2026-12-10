package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppDatabase
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The table that explains a gap in the shop's deliveries.
 *
 * Two things are checked: the rules the app relies on (a chatty sender collapses into one row, the
 * retention window trims it), and the upgrade path, because a bad migration on a shop's phone
 * would crash the app that is supposed to be forwarding its payment messages.
 */
@RunWith(AndroidJUnit4::class)
class MissedInboundDatabaseTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: MissedInboundDao

    @Before
    fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        )
            .allowMainThreadQueries()
            .build()
        dao = db.missedInboundDao()
    }

    @After
    fun closeDatabase() {
        db.close()
    }

    @Test
    fun keepsNewestFirst() = runBlocking {
        dao.insert(MissedInboundEntity(sender = "+201000000001", reason = MissedReason.NOT_ACTIVATED, createdAtMs = 1_000L))
        dao.insert(MissedInboundEntity(sender = "+201000000002", reason = MissedReason.NOT_CONFIGURED, createdAtMs = 2_000L))

        val rows = dao.observeRecent().first()
        assertEquals(2, rows.size)
        assertEquals("+201000000002", rows[0].sender)
    }

    @Test
    fun countsOnlyTheDedupeWindow() = runBlocking {
        dao.insert(MissedInboundEntity(sender = "+2010", reason = MissedReason.NOT_ACTIVATED, createdAtMs = 10_000L))

        assertEquals(1, dao.countRecent("+2010", MissedReason.NOT_ACTIVATED, 5_000L))
        assertEquals(0, dao.countRecent("+2010", MissedReason.NOT_ACTIVATED, 20_000L))
        assertEquals(0, dao.countRecent("+2010", MissedReason.SECURITY_THREAT, 5_000L))
        assertEquals(0, dao.countRecent("+2011", MissedReason.NOT_ACTIVATED, 5_000L))
    }

    @Test
    fun trimsRowsPastTheRetentionWindow() = runBlocking {
        dao.insert(MissedInboundEntity(sender = "+2010", reason = MissedReason.NOT_ACTIVATED, createdAtMs = 1_000L))
        dao.insert(MissedInboundEntity(sender = "+2011", reason = MissedReason.NOT_ACTIVATED, createdAtMs = 9_000L))

        val deleted = dao.deleteOlderThan(5_000L)

        assertEquals(1, deleted)
        assertEquals(listOf("+2011"), dao.observeRecent().first().map { it.sender })
    }

    @Test
    fun clearRemovesEverything() = runBlocking {
        dao.insert(MissedInboundEntity(sender = "+2010", reason = MissedReason.VAULT_UNAVAILABLE, createdAtMs = 1_000L))
        dao.clearAll()
        assertTrue(dao.observeRecent().first().isEmpty())
    }

    @Test
    fun upgradesAVersionFourDatabaseWithoutLosingTheDispatchLog() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-4-5-test.db"
        context.deleteDatabase(name)

        // The schema a phone in the field is holding today.
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).also { it.parentFile?.mkdirs() }, null).use { legacy ->
            legacy.execSQL(
                "CREATE TABLE IF NOT EXISTS `sms_dispatches` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`originalSender` TEXT NOT NULL, " +
                    "`matchedSection` TEXT NOT NULL, " +
                    "`messageBody` TEXT NOT NULL, " +
                    "`targetPhone` TEXT NOT NULL, " +
                    "`subscriptionId` INTEGER NOT NULL, " +
                    "`dedupeHash` TEXT NOT NULL, " +
                    "`channel` TEXT NOT NULL, " +
                    "`status` TEXT NOT NULL, " +
                    "`retryCount` INTEGER NOT NULL, " +
                    "`nextRetryAtMs` INTEGER NOT NULL, " +
                    "`errorReason` TEXT, " +
                    "`createdAtMs` INTEGER NOT NULL, " +
                    "`updatedAtMs` INTEGER NOT NULL)"
            )
            legacy.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sms_dispatches_status_nextRetryAtMs` " +
                    "ON `sms_dispatches` (`status`, `nextRetryAtMs`)"
            )
            legacy.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sms_dispatches_dedupeHash_createdAtMs` " +
                    "ON `sms_dispatches` (`dedupeHash`, `createdAtMs`)"
            )
            legacy.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sms_dispatches_createdAtMs` ON `sms_dispatches` (`createdAtMs`)"
            )
            legacy.execSQL(
                "INSERT INTO sms_dispatches (originalSender, matchedSection, messageBody, targetPhone, " +
                    "subscriptionId, dedupeHash, channel, status, retryCount, nextRetryAtMs, createdAtMs, updatedAtMs) " +
                    "VALUES ('+2010', 'قسم', 'نص', '+2011', -1, 'hash', 'SMS', 'SENT', 0, 0, 1, 1)"
            )
            legacy.version = 4
        }

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*AppDatabase.migrations)
            .allowMainThreadQueries()
            .build()

        try {
            runBlocking {
                // Opening runs the migration; this query proves the log survived it.
                assertEquals(1, upgraded.smsDispatchDao().observeRecentDispatches().first().size)
                upgraded.missedInboundDao().insert(
                    MissedInboundEntity(sender = "+2012", reason = MissedReason.NOT_ACTIVATED, createdAtMs = 5L)
                )
                assertEquals(1, upgraded.missedInboundDao().observeRecent().first().size)
            }
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }
}
