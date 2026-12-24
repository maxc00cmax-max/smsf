package com.example

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.MoneyDirection
import com.example.data.MoneyMovementEntity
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
 * The upgrade from version 8 to 9, on a real database file, not a fresh one.
 *
 * A shop's phone already holds a delivery log when it takes the update, and the money ledger arrives
 * with that update. This test builds the database the way the app builds it, steps the file back to
 * exactly the version 8 shape (version 9 minus the two money tables, which is all the migration
 * adds), then opens it again through the migration. It checks two things: the old log is still
 * there, and the ledger is usable.
 *
 * What would have to break for this test to fail: the migration SQL missing a table, an index or a
 * column Room expects; the migration throwing on an existing database; Room refusing to open the
 * file after the upgrade; or the version number not moving to 9.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpgradeToV9Test {

    private val name = "upgrade-8-to-9.db"

    private fun open(): AppDatabase = Room.databaseBuilder(
        RuntimeEnvironment.getApplication(),
        AppDatabase::class.java,
        name
    ).addMigrations(*AppDatabase.migrations).build()

    @Test
    fun `an install that upgrades keeps its log and gains the money ledger`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(name)

        // Build version 9 first, so every other table is exactly the schema Room expects.
        val seeded = open()
        val dispatchId = runBlocking {
            seeded.smsDispatchDao().insert(
                SmsDispatchEntity(
                    originalSender = "VodafoneCash",
                    matchedSection = "محفظة",
                    messageBody = "تم استلام مبلغ 50 جنيه",
                    targetPhone = "01000000000",
                    subscriptionId = 1,
                    dedupeHash = "upgrade-row",
                    channel = DispatchChannelNames.SMS,
                    status = DispatchStatus.SENT,
                    createdAtMs = 1_700_000_000_000L
                )
            )
        }
        assertTrue(dispatchId > 0)
        seeded.close()

        // Step the file back to version 8: drop what the migration creates, then lower the version.
        val path = context.getDatabasePath(name)
        val raw = SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE)
        raw.execSQL("DROP TABLE IF EXISTS `money_baselines`")
        raw.execSQL("DROP TABLE IF EXISTS `money_movements`")
        raw.version = 8
        raw.close()

        // Now upgrade the way a real phone does.
        val upgraded = open()
        try {
            assertEquals("the file must end up on version 10", 10, upgraded.openHelper.writableDatabase.version)

            val kept = runBlocking { upgraded.smsDispatchDao().getById(dispatchId) }
            assertEquals("upgrade-row", kept?.dedupeHash)

            val ledgerId = runBlocking {
                upgraded.moneyLedgerDao().insertMovement(
                    MoneyMovementEntity(
                        providerIdentity = "inbox:9:1:1",
                        direction = MoneyDirection.RECEIVED,
                        amountMinor = 50_00L,
                        occurredAtMs = 1_700_000_000_000L
                    )
                )
            }
            assertTrue("the ledger table must accept a row after the upgrade", ledgerId > 0)
            val total = runBlocking { upgraded.moneyLedgerDao().totalsBetween(0L, Long.MAX_VALUE) }
            assertEquals(50_00L, total.receivedMinor)
            assertEquals(1, total.receivedCount)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }
}
