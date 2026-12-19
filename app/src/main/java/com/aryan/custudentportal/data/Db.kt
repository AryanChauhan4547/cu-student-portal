package com.aryan.custudentportal.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Subject::class, Slot::class, AttendanceRecord::class, Assessment::class,
        SemesterResult::class, ModuleItem::class, SyncLog::class, OfficialAttendanceEvent::class],
    version = 2, exportSchema = true
)
abstract class PortalDb : RoomDatabase() {
    abstract fun dao(): PortalDao

    companion object {
        internal val HISTORY_MIGRATION = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS cuims_attendance_history (
                        subjectId INTEGER NOT NULL, date TEXT NOT NULL, sessionKey TEXT NOT NULL,
                        status TEXT NOT NULL, PRIMARY KEY(subjectId, date, sessionKey),
                        FOREIGN KEY(subjectId) REFERENCES subjects(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
            }
        }

        @Volatile private var instance: PortalDb? = null
        fun get(context: Context): PortalDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, PortalDb::class.java, "cu_portal.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(HISTORY_MIGRATION)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                        db.execSQL("PRAGMA synchronous=NORMAL")
                    }
                })
                // No destructive fallback: future schema changes ship explicit migrations.
                .build().also { instance = it }
        }
    }
}
