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
class LocalBackupMergeTest {
    private val official = ImportSource.CUIMS_AUTO
    private val networks = "Fixture Networks"
    private val code = "FX-211"
    private val date = "2026-12-15"
    private suspend fun withStores(block: suspend (PortalDb, PortalDb) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val older = Room.inMemoryDatabaseBuilder(app, PortalDb::class.java).build()
        val current = Room.inMemoryDatabaseBuilder(app, PortalDb::class.java).build()
        try { block(older, current) } finally { older.close(); current.close() }
    }
    private fun academicSnapshot(current: Boolean) = ParseResult(
        attendance = listOf(ParsedAttendance(networks, code, if (current) 20 else 15, 25, null)),
        attendanceHistory = listOf(ParsedAttendanceEvent(code, networks, date, "09:00", if (current) "P" else "A")),
        slots = listOf(ParsedSlot(1, 540, 600, networks, if (current) "New Lab" else "Old Lab", "", "", "Lecture")),
        marks = listOf(ParsedMark(networks, code, "Quiz", if (current) 9.0 else 6.0, 10.0)),
        results = listOf(ParsedResultRow(4, networks, code, if (current) "A" else "B", if (current) 8.0 else 6.0, 3)),
        moduleItems = listOf(ParsedModuleItem("notices", "Fixture notices", if (current) "Updated text" else "Old text", date))
    )

    @Test fun olderNormalBackupCannotClobberExistingOfficialRowsOrAdvanceTheImportTimestamp() = runBlocking {
        withStores { old, current ->
            assertEquals(6, Repo(old).importParsed(academicSnapshot(false), official))
            val repo = Repo(current)
            assertEquals(6, repo.importParsed(academicSnapshot(true), official))
            val dao = current.dao()
            val subject = dao.subjectsOnce().single()
            val mark = dao.assessmentsOnce().single()
            val slot = dao.slotsOnce().single()
            val result = dao.resultsOnce().single()
            val notice = dao.modulesOnce().single()
            val dated = dao.officialAttendanceHistory().first()
            val before = repo.lastSync.first()
            val receipt = repo.mergeJsonBackup(Repo(old).exportJson())
            assertEquals(BackupMergeReceipt(0, 5, 0), receipt)
            assertEquals(listOf(subject), dao.subjectsOnce())
            assertEquals(listOf(mark), dao.assessmentsOnce())
            assertEquals(listOf(slot), dao.slotsOnce())
            assertEquals(listOf(result), dao.resultsOnce())
            assertEquals(listOf(notice), dao.modulesOnce())
            assertEquals(dated, dao.officialAttendanceHistory().first())
            assertEquals(before, repo.lastSync.first())
        }
    }

    @Test fun localBackupAddsMissingRecordsOnceWithoutChangingPreferencesOrClaimingCuims() = runBlocking {
        withStores { old, fresh ->
            val app = ApplicationProvider.getApplicationContext<Application>()
            val prefs = Prefs(app)
            val profile = Profile(name = "Fixture Student", uid = "FIXTURE-ID", photoPath = "fixture-portrait",
                darkTheme = false, basicTarget = 87, cgpaHidden = true, loggedIn = false)
            try {
                prefs.save(profile)
                prefs.saveOfficialCgpa(0.0)
                assertEquals(6, Repo(old).importParsed(academicSnapshot(false), official))
                val backup = Repo(old).exportJson()
                val repo = Repo(fresh)
                assertEquals(BackupMergeReceipt(5, 0, 0), repo.mergeJsonBackup(backup))
                val start = repo.lastSync.first()
                val subjects = fresh.dao().subjectsOnce()
                val marks = fresh.dao().assessmentsOnce()
                val results = fresh.dao().resultsOnce()
                assertEquals(BACKUP_IMPORT_SOURCE,start?.source)
                assertEquals(5,start?.count)
                assertEquals(BACKUP_IMPORT_SOURCE, results.single().source)
                assertFalse(fresh.dao().subjectSummaries().first().single().hasOfficialAttendance)
                assertTrue(fresh.dao().officialAttendanceHistory().first().isEmpty())
                assertEquals(BackupMergeReceipt(0,5,0),repo.mergeJsonBackup(backup))
                assertEquals(start,repo.lastSync.first())
                assertEquals(subjects,fresh.dao().subjectsOnce()); assertEquals(marks,fresh.dao().assessmentsOnce())
                assertEquals(results,fresh.dao().resultsOnce())
                assertEquals(profile,prefs.profile.first())
                assertEquals(0.0,prefs.officialCgpa.first()!!,0.0)
                // An actual later CUIMS capture remains able to correct supported fields.
                assertEquals(6,repo.importParsed(academicSnapshot(true),official))
                assertEquals(9.0,fresh.dao().assessmentsOnce().single().marks,0.0)
                assertEquals("New Lab",fresh.dao().slotsOnce().single().room)
                assertEquals("A",fresh.dao().resultsOnce().single().grade)
                assertTrue(fresh.dao().subjectSummaries().first().single().hasOfficialAttendance)
                assertEquals(official.tag,repo.lastSync.first()?.source)
            } finally { prefs.clear() }
        }
    }

    @Test fun ambiguousOrMissingBackupKeysDoNotCreateOrAttachRecordsToAnUnverifiedCourse() = runBlocking {
        withStores { _, current ->
            val repo = Repo(current)
            assertEquals(6, repo.importParsed(academicSnapshot(true), official))
            val before = repo.lastSync.first()
            val receipt = repo.mergeJsonBackup("""
                {"subjects":[{"name":"Fixture Networks","code":"","credits":10}],
                 "slots":[{"subject":"Fixture Networks","day":2,"startMin":540,"endMin":600},
                    {"subject":"Unknown timed class","endMin":600},
                    {"subject":"Explicit orphan","subjectCode":"CS-300","day":2,"startMin":540,"endMin":600}],
                 "assessments":[{"subject":"Fixture Networks","name":"Practice","date":"","marks":3,"maxMarks":4},
                    {"subject":"Unknown assessment","date":"","marks":3,"maxMarks":4},
                    {"subject":"Fixture Networks","subjectCode":"FX-211","name":"No date exam","marks":3,"maxMarks":4}],
                 "results":[{"subjectName":"Networks without a term","code":"NO-201","grade":"A"},
                    {"semester":4,"subjectName":"","code":"ZZ-201","grade":"C"}],
                 "modules":[{"title":"This has no kind","date":""},{"kind":"notices","title":"No date"}]}
            """.trimIndent())
            assertEquals(BackupMergeReceipt(0,0,11),receipt)
            assertEquals(before,repo.lastSync.first())
            assertEquals(1,current.dao().subjectsOnce().size)
            assertEquals(1,current.dao().slotsOnce().size)
            assertEquals(1,current.dao().assessmentsOnce().size)
            assertEquals(1,current.dao().resultsOnce().size)
            assertEquals(1,current.dao().modulesOnce().size)
        }
    }

    @Test fun conflictingResultCopiesAndNameOnlyAliasesAreNotAddedAndIndependentCodesStaySeparate() = runBlocking {
        withStores { _, current ->
            val repo = Repo(current)
            val receipt = repo.mergeJsonBackup("""
                {"results":[
                  {"semester":4,"subjectName":"Shared name","grade":"C","credits":3,"gradePoint":4},
                  {"semester":4,"subjectName":"Shared name","code":"CS-211","grade":"C","credits":3,"gradePoint":4},
                  {"semester":4,"subjectName":"Shared name","code":"CS – 211","grade":"A","credits":3,"gradePoint":8},
                  {"semester":4,"subjectName":"Shared name","code":"MA-211","grade":"B","credits":3,"gradePoint":6},
                  {"semester":4,"subjectName":"Shared name","code":"PH-211","grade":"A","credits":3,"gradePoint":8}]}
            """.trimIndent())
            assertEquals(BackupMergeReceipt(2,0,3),receipt)
            assertEquals(mapOf("MA-211" to "B","PH-211" to "A"),current.dao().resultsOnce().associate { it.code to it.grade })
        }
    }

    @Test fun conflictingLegacyMarksAndNoticesDoNotPickAnArbitraryVersion() = runBlocking {
        withStores { _, current ->
            val repo = Repo(current)
            val receipt = repo.mergeJsonBackup("""
                {"assessments":[{"subject":"Fixture Networks","subjectCode":"FX-211","name":"Quiz","date":"2026-12-15","marks":9,"maxMarks":10},
                 {"subject":"Fixture Networks","subjectCode":"FX-211","name":"QUIZ","date":"2026-12-15","marks":6,"maxMarks":10}],
                "modules":[{"kind":"notices","title":"Fixture notice","date":"2026-12-15","body":"Different versions"},
                 {"kind":"notices","title":"FIXTURE NOTICE","date":"2026-12-15","body":"Conflicting body"},
                 {"kind":"notices","title":"Fixture notice","date":"2026-12-16","body":"Separate day"}]}
            """.trimIndent())
            assertEquals(BackupMergeReceipt(1,0,4),receipt)
            assertTrue(current.dao().subjectsOnce().isEmpty())
            assertTrue(current.dao().assessmentsOnce().isEmpty())
            assertEquals("2026-12-16",current.dao().modulesOnce().single().date)
        }
    }

    @Test fun aRestoredFutureStampDoesNotHideTheNextInsertedRealLocalImport() = runBlocking {
        withStores { _, current ->
            val repo = Repo(current)
            current.dao().insertSyncLog(SyncLog(at = Long.MAX_VALUE, source = official.tag, detail = "fixture", count = 1))
            assertEquals(Long.MAX_VALUE,repo.lastSync.first()?.at)
            assertEquals(1,repo.importJson("""{"modules":[{"kind":"notices","title":"Fixture new notice","date":""}]}"""))
            assertEquals(BACKUP_IMPORT_SOURCE,repo.lastSync.first()?.source)
        }
    }
}
