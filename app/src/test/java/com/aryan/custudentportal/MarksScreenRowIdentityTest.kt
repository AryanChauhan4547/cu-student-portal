package com.aryan.custudentportal

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.Assessment
import com.aryan.custudentportal.data.ModuleItem
import com.aryan.custudentportal.data.OFFICIAL_ATTENDANCE_SOURCE
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Subject
import com.aryan.custudentportal.ui.AppViewModel
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.MarksScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp", application = Application::class)
class MarksScreenRowIdentityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun rendersSyllabusAndMarksWhenTheyShareTheSameDatabaseId() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = PortalDb.get(app)
        val dao = db.dao()
        val id = 91_104L
        val subject = Subject(id = id, name = "Systems Analysis", code = "FIX-901",
            source = OFFICIAL_ATTENDANCE_SOURCE)
        val syllabus = ModuleItem(id = id, kind = "syllabus", title = "Systems Analysis · Lab plan",
            body = "Requirements and verification", source = "cuims-course-plan")
        runBlocking {
            db.withTransaction {
                check(dao.modulesOnce().none { it.id == id })
                assertEquals(id, dao.insertSubjectIfMissing(subject))
                assertEquals(id, dao.upsertModuleItem(syllabus))
                dao.upsertAssessment(Assessment(subjectId = subject.id, name = "Quiz", marks = 8.0, maxMarks = 10.0))
            }
        }
        try {
            val viewModel = AppViewModel(app)
            compose.setContent { CuTheme(dark = true) { MarksScreen(viewModel) {} } }
            compose.waitUntil(timeoutMillis = 10_000) {
                viewModel.marksSummaries.value.any { it.subjectId == id && it.exams > 0 } &&
                    viewModel.modules.value.any { it.id == id && it.kind == "syllabus" }
            }

            val list = compose.onNode(hasScrollToKeyAction())
            list.performScrollToKey("syllabus-" + id)
            compose.onNodeWithText(syllabus.title).assertIsDisplayed()
            list.performScrollToKey("marks-" + id)
            compose.onNodeWithText(subject.name + " (" + subject.code + ")").assertIsDisplayed()
        } finally {
            runBlocking {
                db.withTransaction {
                    dao.deleteModuleItem(syllabus)
                    dao.deleteSubject(subject)
                }
            }
        }
    }
}
