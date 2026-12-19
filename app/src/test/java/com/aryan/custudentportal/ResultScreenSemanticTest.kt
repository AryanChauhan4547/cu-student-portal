package com.aryan.custudentportal

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Prefs
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedResultRow
import com.aryan.custudentportal.ui.AppViewModel
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.ResultScreen
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs the real parser-result import through Room, the ViewModel and ResultScreen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp", application = Application::class)
class ResultScreenSemanticTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var previousLocale: Locale

    @Before fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        runBlocking {
            PortalDb.get(app).dao().clearResults()
            Prefs(app).clearOfficialCgpa()
        }
    }

    @After fun tearDown() {
        runBlocking {
            PortalDb.get(app).dao().clearResults()
            Prefs(app).clearOfficialCgpa()
        }
        Locale.setDefault(previousLocale)
    }

    private fun center(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center

    private fun showScreen(): AppViewModel {
        val vm = AppViewModel(app)
        compose.setContent { CuTheme(dark = true) { ResultScreen(vm) {} } }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(timeoutMillis = 15_000) {
            // DataStore/Room completions return via the paused Robolectric main looper.
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun import(vm: AppViewModel, data: ParseResult, source: ImportSource) {
        val completed = AtomicBoolean(false)
        compose.runOnIdle { vm.importParsed(data, source) { completed.set(true) } }
        waitFor { completed.get() }
    }

    @Test fun newestSemesterShowsBothDistinctCourseGradesAndOfficialCgpa() {
        val vm = showScreen()
        val rows = listOf(
            // Equal to the newer SGPA intentionally: a chart can show the same
            // number as the header without association to the SGPA label.
            ParsedResultRow(2, "Earlier Semester", "OLD-01", "B+", 7.5, 3),
            ParsedResultRow(4, "Discrete Mathematics", "DM-101", "A", 9.0, 3),
            ParsedResultRow(4, "Discrete Mathematics", "DM-102", "B", 6.0, 3)
        )
        import(vm, ParseResult(results = rows, reportedCgpa = 8.47), ImportSource.CUIMS_AUTO)
        waitFor {
            vm.results.value.size == 3 && vm.officialCgpa.value == 8.47
        }
        compose.waitForIdle()
        assertEquals(mapOf("DM-101" to "A", "DM-102" to "B"),
            vm.results.value.filter { it.semester == 4 }.associate { it.code to it.grade })
        compose.onNodeWithText("Sem 4").assertIsDisplayed()
        compose.onNodeWithText("SGPA").assertIsDisplayed()
        compose.onNodeWithText("CGPA").assertIsDisplayed()
        compose.onNodeWithText("8.47").assertIsDisplayed()
        compose.onNodeWithText("Calculated cumulative averages").assertIsDisplayed()
        // Match the header metric row even when the trend repeats the same number.
        val cgpaValue = center("8.47")
        val sgpaValue = compose.onNode(hasText("7.50") and SemanticsMatcher("on the header metric row") {
            abs(it.boundsInRoot.center.y - cgpaValue.y) < 1f
        }).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val sgpaX = center("SGPA").x
        val cgpaX = center("CGPA").x
        assertTrue("Semester average is not under SGPA", abs(sgpaValue.x - sgpaX) < abs(sgpaValue.x - cgpaX))
        assertTrue("Official value is not under CGPA", abs(cgpaValue.x - cgpaX) < abs(cgpaValue.x - sgpaX))
        compose.onNodeWithText("Earlier Semester").assertDoesNotExist()
        val visibleResults = vm.results.value.filter { it.semester == 4 }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(2 + visibleResults.indexOfFirst { it.code == "DM-101" })
        compose.onNodeWithText("DM-101 · 3 Credits").assertIsDisplayed()
        compose.onNodeWithText("A").assertIsDisplayed()
        compose.onNodeWithText("DM-102 · 3 Credits").assertIsDisplayed()
        compose.onNodeWithText("B").assertIsDisplayed()
        // Both rows are in one viewport, so compare coordinates without scrolling
        // between measurements. Presence alone cannot detect swapped grades.
        val firstY = center("DM-101 · 3 Credits").y
        val secondY = center("DM-102 · 3 Credits").y
        assertTrue("A is not paired with DM-101", abs(center("A").y - firstY) < abs(center("A").y - secondY))
        assertTrue("B is not paired with DM-102", abs(center("B").y - secondY) < abs(center("B").y - firstY))
    }

    @Test fun rowsWithoutReportedCgpaDisplayUnavailableInsteadOfCalculatingCgpa() {
        val vm = showScreen()
        import(vm, ParseResult(results = listOf(
            ParsedResultRow(3, "Systems", "SYS-301", "A", 9.0, 3)
        )), ImportSource.CUIMS_AUTO)
        waitFor { vm.results.value.size == 1 }
        compose.waitForIdle()
        compose.onNodeWithText("Sem 3").assertIsDisplayed()
        compose.onNodeWithText("SGPA").assertIsDisplayed()
        compose.onNodeWithText("9.00").assertIsDisplayed()
        compose.onNodeWithText("CGPA").assertIsDisplayed()
        compose.onNodeWithText("—").assertIsDisplayed()
        assertTrue("Unavailable value is not under CGPA",
            abs(center("—").x - center("CGPA").x) < abs(center("—").x - center("SGPA").x))
        assertEquals(null, vm.officialCgpa.value)
    }

    @Test fun officialZeroCgpaWithNoRowsIsShownWithAnHonestEmptyState() {
        val vm = showScreen()
        import(vm, ParseResult(reportedCgpa = 0.0), ImportSource.CUIMS_AUTO)
        waitFor { vm.officialCgpa.value == 0.0 }
        compose.waitForIdle()
        assertEquals(emptyList<Any>(), vm.results.value)
        compose.onNodeWithText("CUIMS reported CGPA").assertIsDisplayed()
        compose.onNodeWithText("0.00").assertIsDisplayed()
        compose.onNodeWithText("No Semester Results Yet").assertIsDisplayed()
    }

    @Test fun pastedCgpaDoesNotOverrideTheOfficialPortalValue() {
        val vm = showScreen()
        import(vm, ParseResult(reportedCgpa = 8.25), ImportSource.CUIMS_AUTO)
        waitFor { vm.officialCgpa.value == 8.25 }
        import(vm, ParseResult(reportedCgpa = 9.99), ImportSource.PASTED_TEXT)
        compose.waitForIdle()
        assertEquals(8.25, vm.officialCgpa.value!!, 0.0)
        compose.onNodeWithText("8.25").assertIsDisplayed()
        compose.onNodeWithText("9.99").assertDoesNotExist()
    }
}
