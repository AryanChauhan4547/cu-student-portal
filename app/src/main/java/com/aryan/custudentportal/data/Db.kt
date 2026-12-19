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
    version = 3, exportSchema = true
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

        // Keep existing subject IDs and foreign keys. The old global unique
        // index made the empty string a collision between unrelated courses.
        internal val SUBJECT_CODE_MIGRATION = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_subjects_code")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_subjects_code ON subjects(code)")
                installSubjectCodeGuards(db)
            }
        }

        private fun installSubjectCodeGuards(db: SupportSQLiteDatabase) {
            // Room's @Index cannot express conditional uniqueness. Keep the
            // declared ordinary index and guard only reported, nonblank codes.
            // Ignore the conflicting statement; never REPLACE another subject
            // and cascade-delete its dependent timetable/attendance rows.
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS subjects_nonblank_code_insert
                BEFORE INSERT ON subjects
                WHEN trim(NEW.code) <> '' AND EXISTS (
                    SELECT 1 FROM subjects WHERE trim(code) = trim(NEW.code) COLLATE NOCASE AND id <> NEW.id
                )
                BEGIN SELECT RAISE(IGNORE); END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS subjects_nonblank_code_update
                BEFORE UPDATE OF code ON subjects
                WHEN NEW.code <> OLD.code AND trim(NEW.code) <> '' AND EXISTS (
                    SELECT 1 FROM subjects WHERE trim(code) = trim(NEW.code) COLLATE NOCASE AND id <> OLD.id
                )
                BEGIN SELECT RAISE(IGNORE); END
            """.trimIndent())
        }

        internal val DATABASE_CALLBACK = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                installSubjectCodeGuards(db)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA foreign_keys=ON")
                db.execSQL("PRAGMA synchronous=NORMAL")
            }
        }

        @Volatile private var instance: PortalDb? = null
        fun get(context: Context): PortalDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, PortalDb::class.java, "cu_portal.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(HISTORY_MIGRATION, SUBJECT_CODE_MIGRATION)
                .addCallback(DATABASE_CALLBACK)
                // No destructive fallback: future schema changes ship explicit migrations.
                .build().also { instance = it }
        }
    }
}
