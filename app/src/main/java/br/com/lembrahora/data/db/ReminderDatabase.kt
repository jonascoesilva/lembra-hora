package br.com.lembrahora.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.ReminderTombstone
import br.com.lembrahora.data.dao.ReminderDao

@Database(
    entities = [Reminder::class, ReminderTombstone::class],
    version = 2,
    exportSchema = true
)
abstract class ReminderDatabase : RoomDatabase() {
    abstract fun reminderDao(): ReminderDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reminders ADD COLUMN uuid TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    UPDATE reminders SET uuid = lower(
                        hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        substr('89ab', abs(random()) % 4 + 1, 1) ||
                        substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))
                    ) WHERE uuid = ''
                    """.trimIndent()
                )
                db.execSQL("ALTER TABLE reminders ADD COLUMN audioSha256 TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE reminders ADD COLUMN audioName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE reminders ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE reminders SET updatedAt = createdAt WHERE updatedAt = 0")
                db.execSQL("ALTER TABLE reminders ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE reminders ADD COLUMN syncedRevision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_reminders_uuid ON reminders(uuid)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS deleted_reminders (
                        uuid TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        revision INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        deletedAt INTEGER NOT NULL,
                        syncedRevision INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile private var instance: ReminderDatabase? = null
        fun get(context: Context): ReminderDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ReminderDatabase::class.java,
                "lembra-hora.db"
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}
