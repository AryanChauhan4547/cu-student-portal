package com.aryan.custudentportal

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Repo
import com.aryan.custudentportal.data.SemesterResult
import com.aryan.custudentportal.domain.AutoSync
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedResultRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PortalResultIdentityTest {
    private suspend fun withDatabase(check: suspend (PortalDb, Repo) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Application>(), PortalDb::class.java
        ).addCallback(PortalDb.DATABASE_CALLBACK).build()
        try {
            check(db, Repo(db))
        } finally {
            db.close()
        }
    }

    private fun row(
        code: String, grade: String = "A", semester: Int = 2, name: String = "Discrete Mathematics"
    ) = ParsedResultRow(semester, name, code, grade, if (grade == "A") 9.0 else 6.0, 4)

    private fun batch(vararg rows: ParsedResultRow) = ParseResult(results = rows.toList())

    @Test fun sameNameDifferentCodesNeverReplaceEachOtherInEitherOrder() = runBlocking {
        val reported = listOf(row("CS-101"), row("CS-102", grade = "B"))
        for (order in listOf(reported, reported.reversed())) {
            withDatabase { db, repo ->
                val sync = AutoSync.merge(order.map { batch(it) }, emptyList())
                assertEquals(2, repo.importParsed(sync, ImportSource.CUIMS_AUTO))
                val first = db.dao().resultsOnce()
                assertEquals(2, first.size)
                assertEquals(mapOf("CS-101" to "A", "CS-102" to "B"), first.associate { it.code to it.grade })

                assertEquals(2, repo.importParsed(batch(*order.reversed().toTypedArray()), ImportSource.CUIMS_AUTO))
                val refreshed = db.dao().resultsOnce()
                assertEquals(2, refreshed.size)
                assertEquals(first.associate { it.code to it.id }, refreshed.associate { it.code to it.id })
            }
        }
    }

    @Test fun sameNormalizedCodeRefreshesTheExistingResultBySemesterNotName() = runBlocking {
        withDatabase { db, repo ->
            repo.importParsed(batch(row(" CS-101 "), row("CS-102"), row("CS-101", semester = 3)),
                ImportSource.CUIMS_AUTO)
            val before = db.dao().resultsOnce().associateBy { it.semester to it.code }
            assertEquals(3, before.size)

            assertEquals(1, repo.importParsed(
                batch(row("\tcs-101 ", grade = "B", name = "Discrete Mathematics II")),
                ImportSource.CUIMS_AUTO
            ))
            val after = db.dao().resultsOnce().associateBy { it.semester to it.code }
            assertEquals(before.keys, after.keys)
            val updated = after.getValue(2 to "CS-101")
            assertEquals(before.getValue(2 to "CS-101").id, updated.id)
            assertEquals("Discrete Mathematics II", updated.subjectName)
            assertEquals("B", updated.grade)
            assertEquals(before.getValue(2 to "CS-102"), after.getValue(2 to "CS-102"))
            assertEquals(before.getValue(3 to "CS-101"), after.getValue(3 to "CS-101"))
        }
    }

    @Test fun oneVerifiedCodePromotesTheUnambiguousBlankInItsOwnSemester() = runBlocking {
        withDatabase { db, repo ->
            repo.importParsed(batch(row(""), row("", semester = 3)), ImportSource.CUIMS_AUTO)
            val before = db.dao().resultsOnce().associateBy { it.semester }

            assertEquals(2, repo.importParsed(batch(
                row("CS-101", grade = "B", name = " discrete   mathematics "),
                row("CS-102", semester = 3)
            ), ImportSource.CUIMS_REVIEWED))
            val after = db.dao().resultsOnce()
            assertEquals(2, after.size)
            val bySemester = after.associateBy { it.semester }
            assertEquals(before.getValue(2).id, bySemester.getValue(2).id)
            assertEquals(before.getValue(3).id, bySemester.getValue(3).id)
            assertEquals("CS-101", bySemester.getValue(2).code)
            assertEquals("B", bySemester.getValue(2).grade)
            assertEquals("CS-102", bySemester.getValue(3).code)
        }
    }

    @Test fun competingCodesLeaveAnExistingBlankUntouchedInEitherOrder() = runBlocking {
        val coded = listOf(row("CS-101"), row("CS-102", grade = "B", name = " DISCRETE MATHEMATICS "))
        for (order in listOf(coded, coded.reversed())) {
            withDatabase { db, repo ->
                repo.importParsed(batch(row("", grade = "B")), ImportSource.CUIMS_AUTO)
                val before = db.dao().resultsOnce().single()
                assertEquals(2, repo.importParsed(batch(*order.toTypedArray()), ImportSource.CUIMS_AUTO))
                val after = db.dao().resultsOnce()
                assertEquals(3, after.size)
                assertEquals(before, after.single { it.code.isBlank() })
                assertEquals(mapOf("CS-101" to "A", "CS-102" to "B"),
                    after.filter { it.code.isNotBlank() }.associate { it.code to it.grade })
            }
        }
    }

    @Test fun pasteCannotPromoteAndMissingCodesCannotReplaceCodedResults() = runBlocking {
        withDatabase { db, repo ->
            repo.importParsed(batch(row("")), ImportSource.CUIMS_AUTO)
            val blank = db.dao().resultsOnce().single()
            assertEquals(1, repo.importParsed(batch(row("CS-101", grade = "B")), ImportSource.PASTED_TEXT))
            val pasted = db.dao().resultsOnce()
            assertEquals(2, pasted.size)
            assertEquals(blank, pasted.single { it.code.isBlank() })

            // A later verified batch with only one new code still cannot resolve the
            // older blank, since a same-name result with a different code is stored.
            assertEquals(1, repo.importParsed(batch(row("CS-102")), ImportSource.CUIMS_AUTO))
            val seen = db.dao().resultsOnce().sortedBy { it.id }
            assertEquals(3, seen.size)
            assertEquals(blank, seen.single { it.code.isBlank() })
            val previousSync = repo.lastSync.first()
            assertEquals(0, repo.importParsed(batch(row("", grade = "B")), ImportSource.CUIMS_AUTO))
            assertEquals(seen, db.dao().resultsOnce().sortedBy { it.id })
            assertEquals(previousSync, repo.lastSync.first())
        }
    }

    @Test fun nameOnlyDuplicateInSameBatchDoesNotMakeRefreshOrderDependent() = runBlocking {
        val duplicates = listOf(row("", grade = "B"), row("CS-101"))
        for (order in listOf(duplicates, duplicates.reversed())) {
            withDatabase { db, repo ->
                assertEquals(1, repo.importParsed(batch(*order.toTypedArray()), ImportSource.CUIMS_AUTO))
                val stored = db.dao().resultsOnce().single()
                assertEquals("CS-101", stored.code)
                assertEquals("A", stored.grade)
            }
        }
    }

    @Test fun refreshingAKnownCodeUnderANewNameCannotResolveAnOlderBlank() = runBlocking {
        val renamed = listOf(row("CS-101", name = "Combinatorics"), row("CS-102"))
        for (order in listOf(renamed, renamed.reversed())) {
            withDatabase { db, repo ->
                repo.importParsed(batch(row("")), ImportSource.CUIMS_AUTO)
                repo.importParsed(batch(row("CS-101", grade = "B")), ImportSource.PASTED_TEXT)
                val initial = db.dao().resultsOnce()
                val blank = initial.single { it.code.isBlank() }
                val known = initial.single { it.code == "CS-101" }

                assertEquals(2, repo.importParsed(batch(*order.toTypedArray()), ImportSource.CUIMS_AUTO))
                val after = db.dao().resultsOnce()
                assertEquals(3, after.size)
                assertEquals(blank, after.single { it.code.isBlank() })
                assertEquals(known.id, after.single { it.code == "CS-101" }.id)
                assertEquals("Combinatorics", after.single { it.code == "CS-101" }.subjectName)
            }
        }
    }

    @Test fun legacyNormalizedCodeDuplicatesAreNotOverwrittenArbitrarily() = runBlocking {
        withDatabase { db, repo ->
            db.dao().upsertResult(SemesterResult(semester = 2, subjectName = "Discrete Mathematics",
                code = "CS-101", grade = "A"))
            db.dao().upsertResult(SemesterResult(semester = 2, subjectName = "Different legacy name",
                code = "cs-101 ", grade = "B"))
            val before = db.dao().resultsOnce().sortedBy { it.id }

            assertEquals(0, repo.importParsed(batch(row("CS-101", grade = "B")), ImportSource.CUIMS_AUTO))
            assertEquals(before, db.dao().resultsOnce().sortedBy { it.id })
            assertNull(repo.lastSync.first())
        }
    }
}
