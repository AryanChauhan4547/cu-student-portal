package com.aryan.custudentportal

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.AttendanceRecord
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Repo
import com.aryan.custudentportal.data.Subject
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedAttendanceEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfficialAttendanceHistoryTest {
    private fun event(date: String, session: String, status: String) =
        ParsedAttendanceEvent("CS101", "Databases", date, session, status)

    @Test fun officialDatedSessionsStaySeparateFromManualRecords() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, PortalDb::class.java).build()
        try {
            val repo = Repo(db)
            val id = db.dao().insertSubjectIfMissing(Subject(name = "Databases", code = "CS101"))
            db.dao().upsertRecord(AttendanceRecord(subjectId = id, date = "2026-12-15", status = "P"))
            assertTrue(repo.officialAttendanceRecords.first().isEmpty())
            val data = ParseResult(attendanceHistory = listOf(
                event("2026-12-15", "09:00", "P"),
                event("2026-12-15", "10:00", "L"),
                event("2026-12-14", "09:00", "A")
            ))
            repo.importParsed(data, ImportSource.PASTED_TEXT)
            assertTrue(repo.officialAttendanceRecords.first().isEmpty())
            repo.importParsed(data, ImportSource.CUIMS_AUTO)
            repo.importParsed(data, ImportSource.CUIMS_AUTO)
            assertEquals(listOf("L", "P", "A"), repo.officialAttendanceRecords.first().map { it.status })
            repo.importParsed(ParseResult(attendanceHistory = listOf(
                event("2026-12-15", "10:00", "Q"), event("2026-12-15", "10:00", "C")
            )), ImportSource.CUIMS_AUTO)
            assertEquals("L", repo.officialAttendanceRecords.first().first().status)
            repo.importParsed(ParseResult(attendanceHistory = listOf(event("2026-12-15", "10:00", "C"))),
                ImportSource.CUIMS_REVIEWED)
            assertEquals(listOf("C", "P", "A"), repo.officialAttendanceRecords.first().map { it.status })
            assertEquals(1, db.dao().recordsOnce().size)
        } finally {
            db.close()
        }
    }

    @Test fun upgradesVersionOneWithoutLosingSubjects() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val name = "history-upgrade-${UUID.randomUUID()}.db"
        val schema = JSONObject(File("schemas/com.aryan.custudentportal.data.PortalDb/1.json").readText())
            .getJSONObject("database")
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { legacy ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val table = entity.getString("tableName")
                    legacy.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                    val indices = entity.optJSONArray("indices") ?: org.json.JSONArray()
                    for (j in 0 until indices.length()) {
                        legacy.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) legacy.execSQL(setup.getString(i))
                legacy.execSQL("""INSERT INTO subjects(id,name,code,credits,teacher,leaves,baseAttended,baseTotal,source,updatedAt)
                    VALUES(1,'Databases','CS101',3,'',0,20,25,'cuims-attendance',1)""".trimIndent())
                legacy.version = 1
            }
            val db = Room.databaseBuilder(context, PortalDb::class.java, name)
                .addMigrations(PortalDb.HISTORY_MIGRATION, PortalDb.SUBJECT_CODE_MIGRATION).build()
            try {
                    val repo = Repo(db)
                    assertEquals(20, repo.summaries.first().single().attended)
                    assertTrue(repo.officialAttendanceRecords.first().isEmpty())
                    repo.importParsed(ParseResult(attendanceHistory = listOf(event("2026-12-15", "09:00", "L"))),
                        ImportSource.CUIMS_AUTO)
                    assertEquals("L", repo.officialAttendanceRecords.first().single().status)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
