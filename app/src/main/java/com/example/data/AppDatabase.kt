package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SmsDispatchEntity::class,
        MissedInboundEntity::class,
        SmsPartReceipt::class,
        MoneyMovementEntity::class,
        MoneyBaselineEntity::class
    ],
    version = 10,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun smsDispatchDao(): SmsDispatchDao

    abstract fun missedInboundDao(): MissedInboundDao

    abstract fun smsPartReceiptDao(): SmsPartReceiptDao

    abstract fun moneyLedgerDao(): MoneyLedgerDao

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

        /**
         * Splits "which SIM received this" from "which SIM to send on". Existing rows keep their
         * history in subscriptionId and send on the phone default until the next message arrives,
         * which is the safe reading: the old code sent on the receiving SIM, and that was the bug.
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_dispatches ADD COLUMN sendSubscriptionId INTEGER NOT NULL DEFAULT -1")
            }
        }

        /**
         * One row per message per destination. Rows written before this migration were per channel,
         * so their destination is the channel they went out on: their history stays readable and
         * their dedupe window keeps working.
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_dispatches ADD COLUMN destinationId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sms_dispatches ADD COLUMN destinationLabel TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE sms_dispatches SET destinationId = LOWER(channel) WHERE destinationId = ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS sms_part_receipts (" +
                        "dispatchId INTEGER NOT NULL, attempt INTEGER NOT NULL, kind TEXT NOT NULL, partIndex INTEGER NOT NULL, " +
                        "PRIMARY KEY(dispatchId, attempt, kind, partIndex), " +
                        "FOREIGN KEY(dispatchId) REFERENCES sms_dispatches(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        /**
         * The money ledger. Amounts are piastres in whole numbers, the provider row is the unique key,
         * and a reset is a baseline row rather than a delete, so nothing is ever removed here.
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `money_movements` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`providerIdentity` TEXT NOT NULL, " +
                        "`operationNumber` TEXT, " +
                        "`direction` TEXT NOT NULL, " +
                        "`amountMinor` INTEGER NOT NULL, " +
                        "`feeMinor` INTEGER, " +
                        "`currency` TEXT NOT NULL, " +
                        "`occurredAtMs` INTEGER NOT NULL, " +
                        "`capturedAtMs` INTEGER NOT NULL, " +
                        "`counterparty` TEXT, " +
                        "`counterpartyPhone` TEXT, " +
                        "`walletPhone` TEXT, " +
                        "`skipReason` TEXT)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_money_movements_providerIdentity` " +
                        "ON `money_movements` (`providerIdentity`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_money_movements_occurredAtMs` " +
                        "ON `money_movements` (`occurredAtMs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_money_movements_operationNumber` " +
                        "ON `money_movements` (`operationNumber`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `money_baselines` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`direction` TEXT NOT NULL, " +
                        "`baselineMs` INTEGER NOT NULL, " +
                        "`createdAtMs` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_money_baselines_direction_createdAtMs` " +
                        "ON `money_baselines` (`direction`, `createdAtMs`)"
                )
            }
        }

        /**
         * Adds composite indices for 50k-row queue scans, per-destination dedupe, and ordering,
         * then runs ANALYZE so SQLite picks the right query plan immediately on upgrade.
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sms_dispatches_status_createdAtMs` " +
                        "ON `sms_dispatches` (`status`, `createdAtMs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sms_dispatches_dedupeHash_destinationId_status` " +
                        "ON `sms_dispatches` (`dedupeHash`, `destinationId`, `status`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sms_dispatches_destinationId_channel_status_createdAtMs` " +
                        "ON `sms_dispatches` (`destinationId`, `channel`, `status`, `createdAtMs`)"
                )
                db.execSQL("ANALYZE")
            }
        }

        /** Every migration, in order. Exposed so the instrumented tests can prove an upgrade. */
        val migrations: Array<Migration>
            get() = arrayOf(
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10
            )

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "hisn_sms_vault.db"
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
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
