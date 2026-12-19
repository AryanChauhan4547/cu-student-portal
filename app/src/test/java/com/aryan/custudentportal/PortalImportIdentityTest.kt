package com.aryan.custudentportal

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.*
import com.aryan.custudentportal.domain.*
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
class PortalImportIdentityTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private suspend fun withDatabase(check: suspend (PortalDb, Repo) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(context, PortalDb::class.java)
            .addCallback(PortalDb.DATABASE_CALLBACK).build()
        try {
            check(db, Repo(db))
        } finally {
            db.close()
        }
    }

    private fun slot(name: String, startMin: Int) =
        ParsedSlot(1, startMin, startMin + 50, name, "B-15", "", "", "Lecture")

    private fun totals(name: String, code: String, attended: Int = 7) =
        ParsedAttendance(name, code, attended, 10, null)

    @Test fun distinctTimetableSubjectsSurviveRepeatImportWithoutInventingCodes() = runBlocking {
        withDatabase { db, repo ->
            val schedule = ParseResult(slots = listOf(slot("Databases Lab", 540), slot("Calculus", 600)))

            assertEquals(2, repo.importParsed(schedule, ImportSource.CUIMS_AUTO))
            val ids = db.dao().subjectsOnce().associate { it.name to it.id }
            assertEquals(setOf("Databases Lab", "Calculus"), ids.keys)
            assertTrue(db.dao().subjectsOnce().all { it.code.isEmpty() })
            assertEquals(ids.values.toSet(), db.dao().slotsOnce().map { it.subjectId }.toSet())

            assertEquals(2, repo.importParsed(schedule, ImportSource.CUIMS_AUTO))
            assertEquals(ids, db.dao().subjectsOnce().associate { it.name to it.id })
            assertEquals(2, db.dao().slotsOnce().size)
        }
    }

    @Test fun verifiedCodePromotesInPlaceAndLinksDatedEvents() = runBlocking {
        withDatabase { db, repo ->
            repo.importParsed(ParseResult(slots = listOf(slot("Databases Lab", 540), slot("Calculus", 600))),
                ImportSource.CUIMS_AUTO)
            val previous = db.dao().subjectsOnce().first { it.name == "Databases Lab" }
            val update = ParseResult(
                attendance = listOf(totals("Databases Lab", "CS-101")),
                attendanceHistory = listOf(
                    ParsedAttendanceEvent("CS-101", "Databases Lab", "2026-12-19", "time:09:00", "P"),
                    ParsedAttendanceEvent("CS-101", "Databases Lab", "2026-12-19", "time:10:00", "L")
                )
            )

            assertEquals(3, repo.importParsed(update, ImportSource.CUIMS_AUTO))
            val updated = db.dao().subjectById(previous.id)!!
            assertEquals("CS-101", updated.code)
            assertEquals(7, updated.baseAttended)
            assertTrue(db.dao().slotsOnce().any { it.subjectId == previous.id })
            assertEquals(listOf("L", "P"), repo.officialAttendanceRecords.first().map { it.status })
            assertTrue(repo.officialAttendanceRecords.first().all { it.subjectId == previous.id })
        }
    }

    @Test fun differentOfficialCodesWithTheSameNameStaySeparateAndAmbiguousSlotIsRejected() = runBlocking {
        withDatabase { db, repo ->
            val payload = ParseResult(attendance = listOf(
                totals("Databases", "CS-101", attended = 7),
                totals("Databases", "CS-102", attended = 9)
            ))
            assertEquals(2, repo.importParsed(payload, ImportSource.CUIMS_AUTO))
            assertEquals(mapOf("CS-101" to 7, "CS-102" to 9),
                db.dao().subjectsOnce().associate { it.code to it.baseAttended })
            val before = repo.lastSync.first()

            assertEquals(0, repo.importParsed(
                ParseResult(slots = listOf(slot("Databases", 540))), ImportSource.CUIMS_AUTO))
            assertTrue(db.dao().slotsOnce().isEmpty())
            assertEquals(before, repo.lastSync.first())
        }
    }

    @Test fun competingAttendanceCodesCannotPromoteAnExistingPlaceholderInEitherOrder() = runBlocking {
        val coded = listOf(totals("Databases", "CS-101"), totals("DATABASES ", "CS-102", attended = 9))
        for (rows in listOf(coded, coded.reversed())) {
            withDatabase { db, repo ->
                val unboundId = seedUnboundSubject(db, repo)
                assertEquals(2, repo.importParsed(ParseResult(attendance = rows), ImportSource.CUIMS_AUTO))
                assertUnboundChildrenPreserved(db, repo, unboundId)
            }
        }
    }

    @Test fun attendanceAndMarksConflictsCannotPromoteAnExistingPlaceholder() = runBlocking {
        withDatabase { db, repo ->
            val unboundId = seedUnboundSubject(db, repo)
            val payload = ParseResult(
                attendance = listOf(totals("Databases", "CS-101")),
                marks = listOf(ParsedMark(" DATABASES ", "CS-102", "Midterm", 8.0, 10.0))
            )
            assertEquals(2, repo.importParsed(payload, ImportSource.CUIMS_AUTO))
            assertUnboundChildrenPreserved(db, repo, unboundId)
            val assessment = db.dao().assessmentsOnce().single()
            assertEquals("CS-102", db.dao().subjectById(assessment.subjectId)?.code)
        }
    }

    @Test fun repeatedEvidenceForTheSameNormalizedCodeCanPromote() = runBlocking {
        withDatabase { db, repo ->
            val unboundId = seedUnboundSubject(db, repo)
            assertEquals(2, repo.importParsed(ParseResult(
                attendance = listOf(totals("Databases", " CS-101 ")),
                marks = listOf(ParsedMark("databases", "cs-101", "Midterm", 8.0, 10.0))
            ), ImportSource.CUIMS_AUTO))
            assertEquals("CS-101", db.dao().subjectById(unboundId)!!.code)
            assertEquals(unboundId, db.dao().assessmentsOnce().single().subjectId)
            assertEquals(1, db.dao().subjectsOnce().size)
        }
    }

    @Test fun unverifiedMarksBackupAndLocalEditDoNotGiveCachedTimetableAnOfficialCode() = runBlocking {
        withDatabase { db, repo ->
            val unboundId = seedUnboundSubject(db, repo)
            val existing = db.dao().subjectById(unboundId)!!
            assertFalse(repo.upsertLocalSubject(existing.copy(code = "LOCAL-900")))
            assertEquals(1, repo.importParsed(ParseResult(
                marks = listOf(ParsedMark("Databases", "PASTE-901", "Midterm", 8.0, 10.0))
            ), ImportSource.PASTED_TEXT))
            assertEquals(1, repo.importJson("""{"subjects":[{"name":"Databases","code":"BACKUP-902","credits":7}]}"""))
            assertTrue(db.dao().subjectById(unboundId)!!.code.isBlank())
            assertEquals(unboundId, db.dao().slotsOnce().single().subjectId)
            assertEquals(unboundId, repo.officialAttendanceRecords.first().single().subjectId)
        }
    }

    @Test fun backupRoundTripPreservesDistinctCodeLessSubjectsCreditsAndChildren() = runBlocking {
        withDatabase { sourceDb, sourceRepo ->
            sourceRepo.importParsed(ParseResult(slots = listOf(slot("Databases", 540), slot("Calculus", 600))),
                ImportSource.CUIMS_AUTO)
            val credits = mapOf("Databases" to 4, "Calculus" to 6)
            for (subject in sourceDb.dao().subjectsOnce()) {
                assertEquals(1, sourceDb.dao().updateSubject(subject.copy(credits = credits.getValue(subject.name))))
                sourceDb.dao().upsertAssessment(Assessment(subjectId = subject.id,
                    name = "${subject.name} practice", marks = 8.0, maxMarks = 10.0))
            }
            val backup = sourceRepo.exportJson()
            withDatabase { destDb, destRepo ->
                assertEquals(6, destRepo.importJson(backup))
                val originalSubjects = destDb.dao().subjectsOnce()
                val originalSlots = destDb.dao().slotsOnce()
                val originalMarks = destDb.dao().assessmentsOnce()
                val originalLog = destRepo.lastSync.first()
                assertEquals(BackupMergeReceipt(0, 6, 0), destRepo.mergeJsonBackup(backup))
                assertEquals(originalSubjects, destDb.dao().subjectsOnce())
                assertEquals(originalSlots, destDb.dao().slotsOnce())
                assertEquals(originalMarks, destDb.dao().assessmentsOnce())
                assertEquals(originalLog, destRepo.lastSync.first())
                val restored = destDb.dao().subjectsOnce()
                assertTrue(restored.all { it.code.isBlank() })
                assertEquals(credits, restored.associate { it.name to it.credits })
                val names = restored.associate { it.id to it.name }
                assertEquals(mapOf("Databases" to 540, "Calculus" to 600),
                    destDb.dao().slotsOnce().associate { names.getValue(it.subjectId) to it.startMin })
                assertEquals(mapOf("Databases" to "Databases practice", "Calculus" to "Calculus practice"),
                    destDb.dao().assessmentsOnce().associate { names.getValue(it.subjectId) to it.name })
            }
        }
    }

    @Test fun backupRetainsLinksToDifferentCodesEvenWhenSubjectNamesMatch() = runBlocking {
        withDatabase { sourceDb, sourceRepo ->
            sourceRepo.importParsed(ParseResult(attendance = listOf(totals("Databases", "CS-101"),
                totals("Databases", "CS-102"))), ImportSource.CUIMS_AUTO)
            sourceDb.dao().subjectsOnce().forEachIndexed { index, subject ->
                sourceDb.dao().upsertSlot(Slot(subjectId = subject.id, dayOfWeek = 1, startMin = 540 + index * 60,
                    endMin = 590 + index * 60))
            }
            val sourceCodes = sourceDb.dao().subjectsOnce().associate { it.id to it.code }
            val observed = sourceDb.dao().slotsOnce().associate { sourceCodes.getValue(it.subjectId) to it.startMin }
            val backup = sourceRepo.exportJson()
            withDatabase { destDb, destRepo ->
                assertEquals(4, destRepo.importJson(backup))
                val codes = destDb.dao().subjectsOnce().associate { it.id to it.code }
                assertEquals(observed, destDb.dao().slotsOnce().associate { codes.getValue(it.subjectId) to it.startMin })
            }
        }
    }

    private suspend fun seedUnboundSubject(db: PortalDb, repo: Repo): Long {
        repo.importParsed(ParseResult(slots = listOf(slot("Databases", 540))), ImportSource.CUIMS_AUTO)
        repo.importParsed(ParseResult(attendanceHistory = listOf(
            ParsedAttendanceEvent("", "Databases", "2026-12-19", "time:09:00", "P")
        )), ImportSource.CUIMS_AUTO)
        return db.dao().subjectsOnce().single().id
    }

    private suspend fun assertUnboundChildrenPreserved(db: PortalDb, repo: Repo, originalId: Long) {
        val subjects = db.dao().subjectsOnce()
        assertEquals(setOf("", "CS-101", "CS-102"), subjects.map { it.code }.toSet())
        assertEquals(originalId, subjects.first { it.code.isBlank() }.id)
        assertEquals(originalId, db.dao().slotsOnce().single().subjectId)
        assertEquals(originalId, repo.officialAttendanceRecords.first().single().subjectId)
    }

    @Test fun unboundDatedEventsAndEmptyBackupDoNotAdvanceLastSync() = runBlocking {
        withDatabase { _, repo ->
            val missing = ParseResult(attendanceHistory = listOf(
                ParsedAttendanceEvent("CS-999", "Unmatched course", "2026-12-19", "time:09:00", "A")
            ))
            assertEquals(0, repo.importParsed(missing, ImportSource.CUIMS_AUTO))
            assertTrue(repo.officialAttendanceRecords.first().isEmpty())
            assertNull(repo.lastSync.first())
            assertEquals(0, repo.importJson("{}"))
            assertNull(repo.lastSync.first())
        }
    }

    @Test fun upgradePreservesTheOldSubjectAndItsSlotAndGuardsNonblankCodes() = runBlocking {
        val name = "portal-import-upgrade-${UUID.randomUUID()}.db"
        val schema = JSONObject(File("schemas/com.aryan.custudentportal.data.PortalDb/2.json").readText())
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
                    VALUES(1,'Databases','CS-101',3,'',0,7,10,'cuims-attendance',1)""".trimIndent())
                // v2's case/space-sensitive unique index admitted this second
                // spelling. Retain both rows rather than silently merging them.
                legacy.execSQL("""INSERT INTO subjects(id,name,code,credits,teacher,leaves,baseAttended,baseTotal,source,updatedAt)
                    VALUES(2,'Other Databases','cs-101 ',3,'',0,8,10,'cuims-attendance',1)""".trimIndent())
                legacy.execSQL("""INSERT INTO slots(id,subjectId,dayOfWeek,startMin,endMin,room,teacher,teacherCode,groupName,type,source,updatedAt)
                    VALUES(1,1,1,540,590,'B-15','','','','Lecture','cuims-timetable',1)""".trimIndent())
                legacy.version = 2
            }
            val db = Room.databaseBuilder(context, PortalDb::class.java, name)
                .addMigrations(PortalDb.SUBJECT_CODE_MIGRATION)
                .addCallback(PortalDb.DATABASE_CALLBACK).build()
            try {
                val dao = db.dao()
                assertEquals("CS-101", dao.subjectById(1)!!.code)
                assertEquals("cs-101 ", dao.subjectById(2)!!.code)
                assertEquals(1L, dao.slotsOnce().single().subjectId)
                assertEquals(0, Repo(db).importParsed(
                    ParseResult(attendance = listOf(totals("Databases", "CS-101", attended = 10))),
                    ImportSource.CUIMS_AUTO))
                assertEquals(7, dao.subjectById(1)!!.baseAttended)
                assertEquals(8, dao.subjectById(2)!!.baseAttended)
                assertEquals(-1L, dao.upsertSubject(Subject(name = "Duplicate", code = " CS-101 ")))
                assertEquals(1L, dao.slotsOnce().single().subjectId)
                assertEquals(2, Repo(db).importParsed(
                    ParseResult(slots = listOf(slot("Physics", 610), slot("Calculus", 670))),
                    ImportSource.CUIMS_AUTO))
                assertEquals(2, dao.subjectsOnce().count { it.code.isBlank() })
                val blank = dao.subjectsOnce().first { it.code.isBlank() }
                assertEquals(0, dao.updateSubject(blank.copy(code = "cs-101")))
                assertTrue(dao.subjectById(blank.id)!!.code.isBlank())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
