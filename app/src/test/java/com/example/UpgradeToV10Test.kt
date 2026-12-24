package com.example

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Verifies the v9 -> v10 migration on a real SQLite file holding 1,000 dispatch rows:
 * every row survives, all three composite indices are created, and queries work immediately.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpgradeToV10Test {

    private val name = "upgrade-9-to-10.db"

    private fun open(): AppDatabase = Room.databaseBuilder(
        RuntimeEnvironment.getApplication(),
        AppDatabase::class.java,
        name
    )
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .addMigrations(*AppDatabase.migrations)
        .build()

    @Test
    fun `migrating a thousand row v9 database to v10 keeps every row and creates composite indices`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(name)

        val seeded = open()
        val baseTime = 1_700_000_000_000L
        runBlocking {
            val dao = seeded.smsDispatchDao()
            repeat(1_000) { idx ->
                dao.insert(
                    SmsDispatchEntity(
                        originalSender = "VF-Cash",
                        matchedSection = "VF-Cash",
                        messageBody = "تم استلام ${idx + 1} جنيه",
                        targetPhone = "01000000000",
                        subscriptionId = 1,
                        dedupeHash = "row-$idx",
                        destinationId = if (idx % 2 == 0) "sms" else "tg-1",
                        channel = if (idx % 2 == 0) DispatchChannelNames.SMS else DispatchChannelNames.TELEGRAM,
                        status = if (idx < 25) DispatchStatus.PENDING else DispatchStatus.DELIVERED,
                        createdAtMs = baseTime + idx * 1_000L,
                        updatedAtMs = baseTime + idx * 1_000L
                    )
                )
            }
        }
        seeded.close()

        val path = context.getDatabasePath(name)
        val raw = SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE)
        raw.execSQL("DROP INDEX IF EXISTS `index_sms_dispatches_status_createdAtMs`")
        raw.execSQL("DROP INDEX IF EXISTS `index_sms_dispatches_dedupeHash_destinationId_status`")
        raw.execSQL("DROP INDEX IF EXISTS `index_sms_dispatches_destinationId_channel_status_createdAtMs`")
        raw.version = 9
        raw.close()

        val upgraded = open()
        try {
            val db = upgraded.openHelper.writableDatabase
            assertEquals("database must upgrade to v10", 10, db.version)

            val indexNames = mutableSetOf<String>()
            db.query("PRAGMA index_list('sms_dispatches')").use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) {
                    indexNames += cursor.getString(nameCol)
                }
            }
            assertTrue(indexNames.contains("index_sms_dispatches_status_createdAtMs"))
            assertTrue(indexNames.contains("index_sms_dispatches_dedupeHash_destinationId_status"))
            assertTrue(indexNames.contains("index_sms_dispatches_destinationId_channel_status_createdAtMs"))

            val totalRows = db.query("SELECT COUNT(*) FROM sms_dispatches").use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }
            assertEquals("all 1,000 rows must survive upgrade", 1_000, totalRows)

            val queued = runBlocking { upgraded.smsDispatchDao().countQueued() }
            assertEquals(25, queued)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }
}
