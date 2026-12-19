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
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.ui.*
import com.aryan.custudentportal.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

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
    private fun seedFixture(v: AppViewModel) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dao = PortalDb.get(app).dao()
        runBlocking {
            val subjects = listOf(
                Triple("Data Structures", "CSE-201", 34 to 42), Triple("Operating Systems", "CSE-301", 28 to 36),
                Triple("Database Systems Lab", "CSE-302", 19 to 24), Triple("Computer Networks", "CSE-401", 31 to 40),
                Triple("Soft Skills", "DCPD-101", 27 to 30), Triple("Machine Learning", "CSE-501", 22 to 30))
            val ids = subjects.map { (n, c, t) ->
                dao.upsertSubject(Subject(name = n, code = c, credits = 3, baseAttended = t.first, baseTotal = t.second, source = OFFICIAL_ATTENDANCE_SOURCE))
            }
            val slotData = listOf(Triple(0, 1, 540), Triple(1, 1, 600), Triple(2, 2, 660),
                Triple(3, 3, 540), Triple(4, 4, 720), Triple(5, 5, 840), Triple(0, 5, 600))
            for ((idx, day, start) in slotData) dao.upsertSlot(Slot(subjectId = ids[idx], dayOfWeek = day,
                startMin = start, endMin = start + 50, room = "Block-A-10$idx", teacher = "Sample Faculty",
                teacherCode = "E100$idx", groupName = "GP-A", type = if (idx == 2) "Practical" else "Lecture", source = "cuims-timetable"))
            val today = java.time.LocalDate.now()
            dao.saveOfficialAttendanceHistory(listOf("P", "A", "L", "C", "Q").mapIndexed { i, status ->
                OfficialAttendanceEvent(ids[3], today.minusDays(i.toLong()).toString(), "time:10:00", status)
            })
            dao.upsertModuleItem(ModuleItem(kind = "syllabus", title = "CSE-201 · Unit 1: Arrays",
                body = "Arrays and operations", source = "cuims-course-plan"))
            ids.forEachIndexed { i, id ->
                dao.upsertAssessment(Assessment(subjectId = id, name = "MST-1", marks = 14.0 + i, maxMarks = 20.0, date = "2026-09-10", source = "sample"))
                dao.upsertAssessment(Assessment(subjectId = id, name = "Quiz 1", marks = 7.0 + (i % 3), maxMarks = 10.0, date = "2026-09-20", source = "sample"))
            }
            dao.insertSyncLog(SyncLog(source = "sample", detail = "Sample data", count = subjects.size))
        }
        v.saveProfile(Profile(name = "Student", course = "B.Tech (Sample)", section = "Sample Section", loggedIn = true))
        Thread.sleep(1500)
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
