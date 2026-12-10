package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SmsDispatchEntity::class],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun smsDispatchDao(): SmsDispatchDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** Adds the delivery channel. Existing rows keep their history as SMS. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_dispatches ADD COLUMN channel TEXT NOT NULL DEFAULT 'SMS'")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "hisn_sms_vault.db"
                )
                    .addMigrations(MIGRATION_3_4)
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
