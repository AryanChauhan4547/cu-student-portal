package com.aryan.custudentportal

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.PortalSyncReceipt
import com.aryan.custudentportal.data.Prefs
import com.aryan.custudentportal.domain.AutoSync
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.ui.AppViewModel
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.ResultScreen
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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

/** Invented extractor payloads only; no portal navigation, credentials or network. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp", application = Application::class)
class ResultMetadataScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val dao get() = PortalDb.get(app).dao()
    private lateinit var previousLocale: Locale
    private val gradeHeader = listOf("Course code", "Subject name", "Grade")
    private val weightedHeader = listOf("Course code", "Subject name", "Credits", "Grade", "Grade Point")

    @Before fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        clearSavedResults()
    }

    @After fun tearDown() {
        try { clearSavedResults() } finally { Locale.setDefault(previousLocale) }
    }

    private fun clearSavedResults() = runBlocking {
        dao.clearResults()
        Prefs(app).clearOfficialCgpa()
    }

    private fun parseResults(
        heading: String?, columns: List<String>, rows: List<List<String>>, cgpa: Double? = null
    ): ParseResult {
        val table = JSONArray()
        heading?.let { table.put(JSONArray().put(it)) }
        table.put(JSONArray(columns))
        rows.forEach { table.put(JSONArray(it)) }
        val body = buildList {
            heading?.let(::add)
            add(columns.joinToString("  "))
            addAll(rows.map { it.joinToString("  ") })
            cgpa?.let { add("Overall CGPA: $it") }
        }.joinToString("\n")
        return CuimsParser.parseExtractorJson(JSONObject()
            .put("page_title", "Results")
            .put("url", "https://students.cuchd.in/synthetic-results")
            .put("headings", JSONArray().also { headings -> heading?.let(headings::put) })
            .put("tables", JSONArray().put(table))
            .put("text", body).toString())
    }

    private fun showScreen(): AppViewModel {
        val vm = AppViewModel(app)
        compose.setContent { CuTheme(dark = true) { ResultScreen(vm) {} } }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(timeoutMillis = 15_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun import(vm: AppViewModel, data: ParseResult): PortalSyncReceipt {
        val receipt = AtomicReference<PortalSyncReceipt>()
        compose.runOnIdle { vm.importParsed(data, ImportSource.CUIMS_AUTO) { receipt.set(it) } }
        waitFor { receipt.get() != null }
        return requireNotNull(receipt.get())
    }

    private fun assertMetricValue(label: String, value: String, otherLabel: String) {
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText(value).assertIsDisplayed()
        fun x(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center.x
        assertTrue("$value is not displayed under $label", abs(x(value) - x(label)) < abs(x(value) - x(otherLabel)))
    }

    @Test fun knownSemesterKeepsRawGradeButMissingWeightsCannotCreateAnSgpa() {
        val vm = showScreen()
        val parsed = parseResults("Semester 4", gradeHeader, listOf(listOf("CS-901", "Synthetic Systems", "A")), 8.35)
        val row = parsed.results.single()
        assertEquals(4, row.semester)
        assertEquals("A", row.grade)
        assertTrue("Credits must remain unknown", row.credits < 0)
        assertTrue("Grade points must remain unknown", row.gradePoint < 0.0)
        assertEquals(1, import(vm, parsed).rows.results)
        waitFor { vm.results.value.size == 1 && vm.officialCgpa.value == 8.35 }
        compose.waitForIdle()
        compose.onNodeWithText("Sem 4").assertIsDisplayed()
        compose.onNodeWithText("Synthetic Systems").assertIsDisplayed()
        compose.onNodeWithText("A").assertIsDisplayed()
        compose.onNodeWithText("Credits not reported", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Points not reported", substring = true).assertIsDisplayed()
        assertMetricValue("SGPA", "Unavailable", "CGPA")
        assertMetricValue("CGPA", "8.35", "SGPA")
        compose.onNodeWithText("3 Credits", substring = true).assertDoesNotExist()
        compose.onNodeWithText("8.0 pts").assertDoesNotExist()
    }

    @Test fun gradeWithoutAnObservedSemesterReportsIncompleteAndKeepsTheCachedCourse() {
        val vm = showScreen()
        val stored = parseResults("Semester 4", weightedHeader,
            listOf(listOf("CS-901", "Synthetic Systems", "4", "C", "4.0")), 8.35)
        import(vm, stored)
        waitFor { vm.results.value.size == 1 && vm.officialCgpa.value == 8.35 }
        val before = runBlocking { dao.resultsOnce() }
        val unplaced = parseResults(null, gradeHeader, listOf(listOf("CS-901", "Synthetic Systems", "A")))
        assertTrue(unplaced.results.isEmpty())
        // No rows can be saved, but the observation still explains why.
        assertTrue(unplaced.resultGaps.any { it.contains("semester not reported", ignoreCase = true) })
        val observed = AutoSync.merge(listOf(unplaced), emptyList())
        assertEquals(unplaced.resultGaps, observed.resultGaps)
        val receipt = import(vm, observed)
        assertEquals(0, receipt.rows.results)
        val resultStep = AutoSync.steps.single { it.label == "Result" }
        assertTrue(receipt.incompleteParts(resultStep, observed).any { it.contains("semester not reported", ignoreCase = true) })
        assertEquals(before, runBlocking { dao.resultsOnce() })
        compose.onNodeWithText("Sem 4").assertIsDisplayed()
        compose.onNodeWithText("C").assertIsDisplayed()
        compose.onNodeWithText("Sem 1").assertDoesNotExist()
        compose.onNodeWithText("A").assertDoesNotExist()
    }

    @Test fun explicitZeroAndEqualNumericColumnsAreRealReportedValues() {
        val vm = showScreen()
        val parsed = parseResults("Semester 4", weightedHeader, listOf(
            listOf("CS-901", "Weighted Systems", "4", "C", "4.0"),
            listOf("CS-902", "Unweighted Workshop", "0", "P", "9.0"),
            listOf("CS-903", "Failed Module", "2", "F", "0.0")
        ), 8.35)
        assertEquals(mapOf("CS-901" to (4 to 4.0), "CS-902" to (0 to 9.0), "CS-903" to (2 to 0.0)),
            parsed.results.associate { it.code to (it.credits to it.gradePoint) })
        assertEquals(3, import(vm, parsed).rows.results)
        waitFor { vm.results.value.size == 3 && vm.officialCgpa.value == 8.35 }
        compose.waitForIdle()
        assertMetricValue("SGPA", "2.67", "CGPA")
        assertMetricValue("CGPA", "8.35", "SGPA")
        compose.onNodeWithText("CS-902 · 0 Credits").assertIsDisplayed()
        compose.onNodeWithText("0.0 pts").assertIsDisplayed()
        compose.onNodeWithText("Credits not reported", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Points not reported", substring = true).assertDoesNotExist()
    }
}
