package com.aryan.custudentportal

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.ui.*
import com.aryan.custudentportal.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Compose preview renders (Robolectric, no emulator/KVM in CI sandbox).
 * These render the real screen composables with generic sample fixture data (test-only; app has no demo mode).
 * Output: docs/screenshots PNG files relative to the project root.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun vm(): AppViewModel =
        AppViewModel(ApplicationProvider.getApplicationContext<Application>())

    @Test fun resultsButtonsRequestFocusedSync() {
        val viewModel = vm()
        val routes = mutableListOf<String>()
        compose.setContent { CuTheme(dark = true) { ResultScreen(viewModel) { routes += it } } }
        compose.onNodeWithContentDescription("Sync").performClick()
        compose.onNodeWithText("Sync from CUIMS").performClick()
        compose.runOnIdle { assertEquals(listOf("resultsync", "resultsync"), routes) }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CuTheme(dark = true) {
                androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(2500)
        Thread.sleep(600)
        compose.mainClock.advanceTimeBy(1000)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        compose.mainClock.autoAdvance = true
        val view = compose.activity.window.decorView
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val dir = File(System.getProperty("cu.portal.screenshotDir") ?: "../docs/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT $name ${bmp.width}x${bmp.height}")
    }


    /** Test-only sample fixture for screenshots. Not part of the app. */
    private suspend fun seedFixtureRows(db: PortalDb, today: LocalDate): List<Long> =
        db.withTransaction {
            val dao = db.dao()
            val subjects = listOf(
                Triple("Data Structures", "CSE-201", 34 to 42), Triple("Operating Systems", "CSE-301", 28 to 36),
                Triple("Database Systems Lab", "CSE-302", 19 to 24), Triple("Computer Networks", "CSE-401", 31 to 40),
                Triple("Soft Skills", "DCPD-101", 27 to 30), Triple("Machine Learning", "CSE-501", 22 to 30))
            var addedSubject = false
            val ids = subjects.map { (n, c, t) ->
                val matches = dao.attendanceSubjectCandidatesByCode(c)
                check(matches.size <= 1) { "Ambiguous screenshot fixture course $c" }
                val current = matches.singleOrNull()
                val row = Subject(id = current?.id ?: 0, name = n, code = c, credits = 3,
                    baseAttended = t.first, baseTotal = t.second, source = OFFICIAL_ATTENDANCE_SOURCE)
                if (current == null) {
                    val id = dao.insertSubjectIfMissing(row)
                    check(id > 0) { "Cannot seed screenshot fixture course $c" }
                    addedSubject = true
                    id
                } else {
                    // Repeated Room fixtures must keep the existing parent ID.
                    // A rejected duplicate insert returns -1, not that ID.
                    check(dao.updateSubject(row) == 1) { "Cannot update screenshot fixture course $c" }
                    current.id
                }
            }
            val slotData = listOf(Triple(0, 1, 540), Triple(1, 1, 600), Triple(2, 2, 660),
                Triple(3, 3, 540), Triple(4, 4, 720), Triple(5, 5, 840), Triple(0, 5, 600))
            for ((idx, day, start) in slotData) dao.upsertSlot(Slot(subjectId = ids[idx], dayOfWeek = day,
                startMin = start, endMin = start + 50, room = "Block-A-10$idx", teacher = "Sample Faculty",
                teacherCode = "E100$idx", groupName = "GP-A", type = if (idx == 2) "Practical" else "Lecture", source = "cuims-timetable"))
            dao.saveOfficialAttendanceHistory(listOf("P", "A", "L", "C", "Q").mapIndexed { i, status ->
                OfficialAttendanceEvent(ids[3], today.minusDays(i.toLong()).toString(), "time:10:00", status)
            })
            val plan = "CSE-201 · Unit 1: Arrays"
            val planId = dao.moduleByKindTitleDate("syllabus", plan, "")?.id ?: 0
            dao.upsertModuleItem(ModuleItem(id = planId, kind = "syllabus", title = plan,
                body = "Arrays and operations", source = "cuims-course-plan"))
            ids.forEachIndexed { i, id ->
                dao.upsertAssessment(Assessment(subjectId = id, name = "MST-1", marks = 14.0 + i, maxMarks = 20.0, date = "2026-09-10", source = "sample"))
                dao.upsertAssessment(Assessment(subjectId = id, name = "Quiz 1", marks = 7.0 + (i % 3), maxMarks = 10.0, date = "2026-09-20", source = "sample"))
            }
            if (addedSubject) dao.insertSyncLog(SyncLog(source = "sample", detail = "Sample data", count = subjects.size))
            ids
        }

    private fun seedFixture(v: AppViewModel) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { seedFixtureRows(PortalDb.get(app), LocalDate.now()) }
        v.saveProfile(Profile(name = "Student", course = "B.Tech (Sample)", section = "Sample Section", loggedIn = true))
        Thread.sleep(1500)
    }

    @Test fun repeatingScreenshotFixtureKeepsValidCourseLinks() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, PortalDb::class.java)
            .addCallback(PortalDb.DATABASE_CALLBACK).build()
        try {
            val today = LocalDate.of(2026, 12, 19)
            val ids = seedFixtureRows(db, today)
            assertEquals(6, ids.toSet().size)
            assertTrue(ids.all { it > 0 })
            assertEquals(ids, seedFixtureRows(db, today))

            val dao = db.dao()
            assertEquals(ids.toSet(), dao.subjectsOnce().map { it.id }.toSet())
            val slots = dao.slotsOnce()
            assertEquals(7, slots.size)
            assertEquals(ids.toSet(), slots.map { it.subjectId }.toSet())
            val marks = dao.assessmentsOnce()
            assertEquals(12, marks.size)
            assertEquals(ids.toSet(), marks.map { it.subjectId }.toSet())
            val history = dao.officialAttendanceHistory().first()
            assertEquals(5, history.size)
            assertTrue(history.all { it.subjectId == ids[3] })
            assertEquals(1, dao.modulesOnce().size)
        } finally {
            db.close()
        }
    }

    @Test fun login() { val v = vm(); shot("login") { LoginScreen(v) {} } }

    @Test fun home() {
        val v = vm(); seedFixture(v)
        shot("home") { HomeScreen(v) {} }
    }

    @Test fun subject() {
        val v = vm(); seedFixture(v)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val id = runBlocking { PortalDb.get(app).dao().subjectByCode("CSE-201")!!.id }
        shot("subject") { SubjectDetailScreen(v, id) {} }
    }

    @Test fun timetable() {
        val v = vm(); seedFixture(v)
        shot("timetable") { TimetableScreen(v) {} }
    }

    @Test fun marks() {
        val v = vm(); seedFixture(v)
        shot("marks") { MarksScreen(v) {} }
    }

    @Test fun lock() {
        shot("lock") { LockScreen(pinLength = 4, failedAttempts = 0, error = null,
            biometricAvailable = false, onBiometric = {}) {} }
    }

    @Test fun result() {
        val v = vm(); seedFixture(v)
        shot("result") { ResultScreen(v) {} }
    }
}
