package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SmsDispatchEntity::class, MissedInboundEntity::class],
    version = 5,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun smsDispatchDao(): SmsDispatchDao

    abstract fun missedInboundDao(): MissedInboundDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** Adds the delivery channel. Existing rows keep their history as SMS. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_dispatches ADD COLUMN channel TEXT NOT NULL DEFAULT 'SMS'")
            }
        }

        /**
         * Records what arrived while forwarding could not happen. Metadata only: sender, time and
         * reason, never the message body.
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `missed_inbound` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sender` TEXT NOT NULL, " +
                        "`reason` TEXT NOT NULL, " +
                        "`subscriptionId` INTEGER NOT NULL, " +
                        "`createdAtMs` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_missed_inbound_createdAtMs` " +
                        "ON `missed_inbound` (`createdAtMs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_missed_inbound_sender_reason_createdAtMs` " +
                        "ON `missed_inbound` (`sender`, `reason`, `createdAtMs`)"
                )
            }
        }

        /** Every migration, in order. Exposed so the instrumented tests can prove an upgrade. */
        val migrations: Array<Migration> get() = arrayOf(MIGRATION_3_4, MIGRATION_4_5)

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "hisn_sms_vault.db"
                )
                    .addMigrations(*migrations)
                    // Only the pre-release schemas may be dropped. A destructive fallback for every
                    // version meant that adding a column later would silently wipe the shop's
                    // delivery log on upgrade; a missing migration should now fail in the build
                    // and in tests instead of losing history on a customer's phone.
                    .fallbackToDestructiveMigrationFrom(true, 1, 2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
