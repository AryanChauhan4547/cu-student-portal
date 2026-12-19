package com.aryan.custudentportal

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.AttendanceRecord
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Repo
import com.aryan.custudentportal.data.Subject
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedAttendance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfficialAttendanceTest {
    private lateinit var db: PortalDb
    private lateinit var repo: Repo

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Application>(), PortalDb::class.java
        ).build()
        repo = Repo(db)
    }

    @After fun close() { db.close() }

    private fun attendance(attended: Int, total: Int, exact: Boolean = true) =
        ParseResult(attendance = listOf(ParsedAttendance("Databases", "26CAT-601", attended, total, null, exact)))

    @Test fun onlyVerifiedPortalCanChangeActualCounts() = runBlocking {
        repo.importParsed(attendance(20, 25), ImportSource.CUIMS_AUTO)
        val original = repo.summaries.first().single()
        assertTrue(original.hasOfficialAttendance)
        assertFalse(repo.upsertLocalSubject(Subject(id = original.id, name = original.name, code = original.code, baseAttended = 25)))
        assertFalse(repo.upsertLocalSubject(Subject(name = "Duplicate", code = original.code, baseAttended = 90)))
        assertFalse(repo.deleteLocalSubject(original.id))
        db.dao().upsertRecord(AttendanceRecord(subjectId = original.id, date = "2026-12-19", status = "P"))
        repo.importParsed(attendance(99, 100), ImportSource.PASTED_TEXT)
        repo.importJson("""{"subjects":[{"name":"Databases","code":"26CAT-601","baseAttended":99,"baseTotal":100}]}""")
        assertEquals(original, repo.summaries.first().single())

        repo.importParsed(attendance(18, 24), ImportSource.CUIMS_REVIEWED)
        val corrected = repo.summaries.first().single()
        assertEquals(original.id, corrected.id)
        assertEquals(18, corrected.attended)
        assertEquals(24, corrected.total)
        assertEquals(1, db.dao().recordsOnce().size)
    }

    @Test fun missingOrInferredCountsNeverBecomeOfficial() = runBlocking {
        repo.importParsed(attendance(89, 100, exact = false), ImportSource.CUIMS_AUTO)
        repo.importParsed(attendance(26, 25), ImportSource.CUIMS_AUTO)
        assertTrue(repo.summaries.first().isEmpty())
        repo.importJson("""{"subjects":[{"name":"Databases","code":"26CAT-601","baseAttended":99,"baseTotal":100}]}""")
        val local = repo.summaries.first().single()
        assertFalse(local.hasOfficialAttendance)
        assertEquals(0, local.total)
    }

    @Test fun blankCodeCollisionDoesNotReplaceAnOfficialSubject() = runBlocking {
        val data = ParseResult(attendance = listOf(ParsedAttendance("Databases", "", 20, 25, 80.0)))
        repo.importParsed(data, ImportSource.CUIMS_AUTO)
        assertFalse(repo.upsertLocalSubject(Subject(name = "Unrelated", code = "")))
        repo.importJson("""{"subjects":[{"name":"Another subject","code":"","baseAttended":3,"baseTotal":4}]}""")
        val saved = repo.summaries.first()
        val official = saved.first { it.name == "Databases" }
        val restored = saved.first { it.name == "Another subject" }
        assertEquals(20, official.attended)
        assertTrue(official.hasOfficialAttendance)
        assertFalse(restored.hasOfficialAttendance)
        assertEquals(0, restored.attended)
    }
}
