package com.aryan.custudentportal

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.*
import com.aryan.custudentportal.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PortalSyncReceiptTest {
    private val official = ImportSource.CUIMS_AUTO
    private val day = "2026-12-15"

    private suspend fun withStore(block: suspend (PortalDb, Repo, Prefs) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, PortalDb::class.java)
            .addCallback(PortalDb.DATABASE_CALLBACK).build()
        val prefs = Prefs(app)
        try {
            prefs.clear()
            block(db, Repo(db), prefs)
        } finally {
            db.close()
        }
    }

    private suspend fun Repo.receipt(r: ParseResult, prefs: Prefs, origin: ImportSource = official): PortalSyncReceipt {
        val rows = importParsedRows(r, origin)
        return prefs.commitImportFields(r.profile, r.reportedCgpa, rows, origin)
    }
    private fun missing(label: String, receipt: PortalSyncReceipt, observed: ParseResult) =
        receipt.incompleteParts(AutoSync.steps.single { it.label == label }, observed)

    private fun dated(code: String, name: String = "Networks", time: String = "09:00",
                      status: String = "P", date: String = day) =
        ParsedAttendanceEvent(code, name, date, time, status)
    private fun mark(earned: Double = 8.0) = ParsedMark("Networks", "CS101", "Quiz", earned, 10.0)
    private fun slot(name: String) = ParsedSlot(1, 540, 600, name, "B101", "", "", "Lecture")
    private fun result(code: String = "CS101") = ParsedResultRow(2, "Networks", code, "A", 9.0, 3)

    @Test fun unmatchedAmbiguousAndInvalidDatedRowsDoNotBorrowMarksOrTimetableSuccess() = runBlocking {
        withStore { db, repo, prefs ->
            for (code in listOf("CS101", "CS102")) {
                db.dao().insertSubjectIfMissing(Subject(name = "Networks", code = code))
            }
            val r = ParseResult(
                attendanceHistory = listOf(dated(""), dated("UNKNOWN"), dated("CS101", date = "bad-date"),
                    dated("CS101", status = "?")),
                slots = listOf(slot("Numerical Methods")), marks = listOf(mark())
            )
            val receipt = repo.receipt(r, prefs)
            assertEquals(SavedImportRows(timetable = 1, marks = 1), receipt.rows)
            assertEquals(listOf("Attendance History"), missing("Attendance History", receipt, r))
            assertTrue(missing("Timetable", receipt, r).isEmpty())
            assertTrue(missing("Marks", receipt, r).isEmpty())
            assertTrue(db.dao().officialAttendanceHistory().first().isEmpty())
            assertEquals(1, db.dao().slotsOnce().size)
            assertEquals(1, db.dao().assessmentsOnce().size)
            assertEquals(2, repo.lastSync.first()!!.count)
        }
    }

    @Test fun exactDatedSessionsCanBeCompleteOrPartialWithinASubjectOnOneDay() = runBlocking {
        withStore { db, repo, prefs ->
            db.dao().insertSubjectIfMissing(Subject(name = "Networks", code = "CS101"))
            val a = dated("CS101")
            val b = dated("CS101", time = "11:00", status = "L")
            val both = ParseResult(attendanceHistory = listOf(a, b))
            val full = repo.receipt(both, prefs)
            assertTrue(missing("Attendance History", full, both).isEmpty())
            assertEquals(2, full.rows.history)
            val partial = both.copy(attendanceHistory = both.attendanceHistory + dated("CS999"))
            val receipt = repo.receipt(partial, prefs)
            assertEquals(listOf("Attendance History (2 of 3 saved)"), missing("Attendance History", receipt, partial))
            assertEquals(mapOf("09:00" to "P", "11:00" to "L"),
                db.dao().officialAttendanceHistory().first().associate { it.sessionKey to it.status })
        }
    }

    @Test fun noAcceptedRecordsKeepsPriorRowsLogAndStoredProfile() = runBlocking {
        withStore { db, repo, prefs ->
            val old = ParseResult(marks = listOf(mark()), results = listOf(result()), reportedCgpa = 6.75)
            repo.receipt(old, prefs)
            val history = repo.lastSync.first()
            val before = db.dao().resultsOnce()
            val profile = Profile(name = "Locally Chosen", uid = "SYNTHETIC", section = "B", loggedIn = true)
            prefs.save(profile)
            val rejected = ParseResult(attendanceHistory = listOf(dated("UNKNOWN")), results = listOf(result("")),
                profile = ParsedProfile(name = "Different Display Name"), reportedCgpa = Double.NaN)
            val receipt = repo.receipt(rejected, prefs)
            assertFalse(receipt.savedAnything)
            assertEquals(listOf("result rows", "CGPA"), missing("Result", receipt, rejected))
            assertEquals(before, db.dao().resultsOnce())
            assertEquals(history, repo.lastSync.first())
            assertEquals(profile, prefs.profile.first())
            assertEquals(6.75, prefs.officialCgpa.first()!!, 0.0)
        }
    }

    @Test fun resultRowsAndVerifiedZeroCgpaHaveIndependentReceiptsAndSources() = runBlocking {
        withStore { db, repo, prefs ->
            val rowOnly = ParseResult(results = listOf(result()))
            val first = repo.receipt(rowOnly, prefs)
            assertEquals(listOf("CGPA"), missing("Result", first, rowOnly))
            assertEquals(1, first.rows.results)
            assertNull(prefs.officialCgpa.first())
            val cgpaOnly = ParseResult(reportedCgpa = 0.0)
            val second = repo.receipt(cgpaOnly, prefs)
            assertEquals(listOf("result rows"), missing("Result", second, cgpaOnly))
            assertTrue(second.reportedCgpaSaved)
            assertEquals(0.0, prefs.officialCgpa.first()!!, 0.0)
            assertEquals(1, db.dao().resultsOnce().size)
            val pastedCgpa = ParseResult(reportedCgpa = 9.9)
            assertFalse(repo.receipt(pastedCgpa, prefs, ImportSource.PASTED_TEXT).savedAnything)
            assertEquals(0.0, prefs.officialCgpa.first()!!, 0.0)
        }
    }

    @Test fun preservedProfileFieldsAreNotMarkedRefreshedAndOtherSettingsStayUntouched() = runBlocking {
        withStore { _, repo, prefs ->
            val before = Profile(name = "My Display Name", section = "A", mentor = "Existing Mentor",
                uid = "LOCAL-FIXTURE", photoPath = "/fixture-only", darkTheme = false, basicTarget = 85)
            prefs.save(before)
            val r = ParseResult(profile = ParsedProfile(name = "Portal Display Name", course = "BTech",
                section = "B", mentor = "Observed Mentor"))
            val receipt = repo.receipt(r, prefs)
            assertEquals(setOf("course"), receipt.profileFields)
            assertEquals(listOf("name", "section", "mentor"), missing("Profile", receipt, r))
            assertEquals(before.copy(course = "BTech", loggedIn = true), prefs.profile.first())
        }
    }

    @Test fun twoObservationsThatReplaceTheSameStoredAssessmentCannotCountAsTwoSaved() = runBlocking {
        withStore { db, repo, prefs ->
            val merged = AutoSync.merge(listOf(ParseResult(marks = listOf(mark(8.0))),
                ParseResult(marks = listOf(mark(9.0)))), emptyList())
            assertEquals(2, merged.marks.size)
            val receipt = repo.receipt(merged, prefs)
            assertEquals(1, receipt.rows.marks)
            assertEquals(listOf("Marks (1 of 2 saved)"), missing("Marks", receipt, merged))
            assertEquals(1, db.dao().assessmentsOnce().size)
            assertEquals(1, repo.lastSync.first()!!.count)
        }
    }

    @Test fun reportedPercentWithoutCountsDoesNotTurnMixedAttendanceIntoFullSuccess() = runBlocking {
        withStore { _, repo, prefs ->
            val r = ParseResult(attendance = listOf(ParsedAttendance("Networks", "CS101", 4, 5, 80.0),
                ParsedAttendance("Analysis", "MA101", 0, 0, 78.0, exactCounts = false)))
            val receipt = repo.receipt(r, prefs)
            assertEquals(1, receipt.rows.attendance)
            assertEquals(listOf("Attendance (1 of 2 saved)"), missing("Attendance", receipt, r))
        }
    }

    @Test fun unrelatedModuleCannotRefreshMissingNoticesOrDateSheet() = runBlocking {
        withStore { _, repo, prefs ->
            val r = ParseResult(moduleItems = listOf(ParsedModuleItem("syllabus", "Fixture course plan")))
            val receipt = repo.receipt(r, prefs)
            assertEquals(mapOf("syllabus" to 1), receipt.rows.modulesByKind)
            assertTrue(missing("Syllabus", receipt, r).isEmpty())
            assertEquals(listOf("Notices"), missing("Notices", receipt, r))
            assertEquals(listOf("Date Sheet"), missing("Date Sheet", receipt, r))
        }
    }

    @Test fun absentTermAndThinnerLaterGradeCannotOverwriteCachedWeightedResult() = runBlocking {
        withStore { db, repo, prefs ->
            val complete = result()
            val base = ParseResult(results = listOf(complete), reportedCgpa = 8.55)
            assertEquals(1, repo.receipt(base, prefs).rows.results)
            val originally = db.dao().resultsOnce()
            val log = repo.lastSync.first()
            val absentTerm = ParseResult(results = listOf(complete.copy(semester=-1, grade="C", gradePoint=5.0)))
            assertEquals(0, repo.receipt(absentTerm, prefs).rows.results)
            val incomplete = ParseResult(results = listOf(complete.copy(grade="B",gradePoint=-1.0,credits=-1)))
            val rc = repo.receipt(incomplete, prefs)
            assertEquals(0, rc.rows.results)
            assertTrue(missing("Result", rc, incomplete).containsAll(listOf("result rows", "credits not reported","grade points not reported")))
            assertEquals(originally, db.dao().resultsOnce())
            assertEquals(log, repo.lastSync.first()); assertEquals(8.55, prefs.officialCgpa.first()!!,0.0)
        }
    }

    @Test fun newPartialGradeIsStoredWithoutFabricationAndExplicitZeroIsDifferent() = runBlocking {
        withStore { db, repo, prefs ->
            val r = ParseResult(results = listOf(
                result().copy(grade="B",gradePoint=-1.0,credits=-1),
                result("AUD-02").copy(subject="Audit Seminar", grade="P",gradePoint=0.0,credits=0)
            ), reportedCgpa=0.0)
            val receipt = repo.receipt(r,prefs)
            assertEquals(2,receipt.rows.results); assertTrue(receipt.reportedCgpaSaved)
            assertEquals(listOf("credits not reported","grade points not reported"),missing("Result",receipt,r))
            val saved = db.dao().resultsOnce().associateBy { it.code }
            assertEquals("B", saved.getValue("CS101").grade)
            assertEquals(-1, saved.getValue("CS101").credits); assertEquals(-1.0,saved.getValue("CS101").gradePoint,0.0)
            assertEquals(0, saved.getValue("AUD-02").credits); assertEquals(0.0,saved.getValue("AUD-02").gradePoint,0.0)
            val full = ParseResult(results = listOf(result().copy(grade = "B",gradePoint=6.0,credits=4)))
            assertEquals(1,repo.receipt(full,prefs).rows.results)
            assertEquals(4,db.dao().resultsOnce().first { it.code=="CS101" }.credits)
        }
    }

    @Test fun backupPreservesMissingWeightsAndNeverCreatesATermForMalformedInput() = runBlocking {
        withStore { db, repo, _ ->
            val backup = """{"results":[{"subjectName":"Wrong term","code":"X","grade":"A"},{"semester":0,"subjectName":"Explicit local term","code":"LOCAL","grade":"A","gradePoint":8,"credits":3},{"semester":3,"subjectName":"Grade only","code":"LOW","grade":"B"},{"semester":3,"subjectName":"Zero credit","code":"AUD","grade":"F","gradePoint":0.0,"credits":0}]}"""
            assertEquals(3, repo.importJson(backup))
            val before = db.dao().resultsOnce().associateBy { it.code }
            assertEquals(setOf("LOCAL","LOW","AUD"), before.keys)
            assertEquals(0, before.getValue("LOCAL").semester)
            assertEquals(-1, before.getValue("LOW").credits); assertEquals(-1.0,before.getValue("LOW").gradePoint,0.0)
            val export = repo.exportJson()
            db.dao().clearResults()
            assertEquals(3,repo.importJson(export))
            val restored=db.dao().resultsOnce().associateBy { it.code }
            for ((code, old) in before) {
                val new = restored.getValue(code)
                assertEquals(old.semester,new.semester); assertEquals(old.credits,new.credits); assertEquals(old.gradePoint,new.gradePoint,0.0)
            }
        }
    }
}
